package com.stradaos.launcher;

/**
 * Toyota hybrid data (checked on a Prius 5 PHEV) read from the hybrid computer: request to 7D2, reply from 7DA, service 22.
 *   1F9A  battery: byte 1 = mode, bytes 2-3 = volts x64, bytes 4-5 = signed amps x10 (+ out of the battery, - into it)
 *   10A1  drive motor (MG2): bytes 0-1 = rpm + 32768, bytes 6-7 = (Nm + 4096) x8
 *   1829 / 182A  warmest / coldest battery temperature + 50
 *   106C  charge of the fullest / emptiest cell x2 (bytes 1, 2) · 10B0 booster in / out x2 · 106E climate kW x20
 *   182E  (battery computer, 747) voltage of the 72 cells x65535/5
 *   1F5B  state of charge x255/100 · 1F0D km/h · 1F0C engine rpm x4
 * No Android here on purpose, so the decoding can be tested on a PC with logged replies.
 */
final class Hybrid {
    private Hybrid() { }

    static final int IDLE = 0, TO_MOTOR = 1, TO_CAR = 2, FROM_BRAKES = 3, FROM_ENGINE = 4, FROM_CHARGER = 5, FROM_MOTOR = 6;
    /** Below this the battery is resting (its current reading flickers around zero). */
    static final float REST_KW = 0.1f;
    /** Longest gap between two readings that still counts for the trip energy. */
    static final long GAP_MS = 2000;

    /** The connected car answers these requests. */
    static volatile boolean active;
    static volatile float volts, amps, kw, motorKw, soc = Float.NaN, engineRpm, kmh, tempMax = Float.NaN, tempMin = Float.NaN;
    /** Climate power (kW), booster input and output (V), charge of the fullest and emptiest cell (%). */
    static volatile float acKw = Float.NaN, boostIn = Float.NaN, boostOut = Float.NaN, socHi = Float.NaN, socLo = Float.NaN;
    /** Voltage of each cell, or null; read only while the battery desk, or a card of «My page» about them, is on screen. */
    static volatile float[] cells;
    static volatile long cellsAt;
    /** 0 = HV (keeps the charge), 1 = EV (uses the charge), 2 = charging the battery, 3 = unknown. */
    static volatile int mode = 3;
    /** Energy of this trip, in Wh. */
    static volatile double outWh, inWh;
    /** Time of the last battery reading (elapsedRealtime). */
    static volatile long at;

    /** New connection: forgets the readings, keeps the trip energy. */
    static void clear() {
        braking = false;
        speedN = 0;
        active = false;
        volts = amps = kw = motorKw = engineRpm = kmh = 0;
        soc = tempMax = tempMin = acKw = boostIn = boostOut = socHi = socLo = Float.NaN;
        cells = null;
        carAh = Float.NaN;
        mode = 3;
        at = 0;
    }

    static void resetTrip() { outWh = inWh = 0; }

    static boolean fresh(long now) { return active && at > 0 && now - at < 4000; }

    /**
     * Data bytes of an ELM327 reply without spaces or headers, after the echoed «62 id». Joins the frames of a long
     * reply («009», «0:621F9A…», «1:…»). Null if the car refused, a frame is missing or the reply is something else.
     */
    static byte[] join(String resp, String id) { return frames(resp, "62" + id); }

    /** The same for any reply that starts with «want». */
    static byte[] frames(String resp, String want) {
        StringBuilder frames = new StringBuilder();
        int total = -1, next = 0;
        for (String line : resp.split("[\r\n]+")) {
            String l = line.trim();
            if (l.length() > 2 && l.charAt(1) == ':') {
                if (Character.digit(l.charAt(0), 16) != (next++ & 0xF)) return null;
                frames.append(l.substring(2));
            } else if (l.matches("[0-9A-F]{3}")) {
                total = Integer.parseInt(l, 16);
            } else if (l.startsWith(want) && l.length() % 2 == 0) {
                return bytes(l.substring(want.length()));
            }
        }
        if (total * 2 < want.length() || frames.length() < total * 2 || !frames.toString().startsWith(want)) return null;
        return bytes(frames.substring(want.length(), total * 2));
    }

    private static byte[] bytes(String hex) {
        if (!hex.matches("[0-9A-F]+")) return null;
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    private static int u16(byte[] d, int i) { return (d[i] & 0xFF) << 8 | (d[i + 1] & 0xFF); }

    static boolean battery(byte[] d, long now) {
        if (d == null || d.length < 6) return false;
        float v = u16(d, 2) / 64f, a = (short) u16(d, 4) / 10f, p = v * a / 1000f;
        long dt = now - at;
        if (at > 0 && dt > 0 && dt <= GAP_MS) {
            double wh = (kw + p) / 2.0 * dt / 3600.0;       // kW x ms / 3600 = Wh
            if (wh > 0) outWh += wh; else inWh -= wh;
        }
        if (at > 0 && dt > 0 && dt < 10000) ah += (amps + a) / 2.0 * dt / 3600000.0; else resetCount();
        volts = v; amps = a; kw = p;
        mode = d[1] >> 1 & 3;
        at = now;
        return true;
    }

    /** Turns per minute and torque of the drive motor (torque - when it brakes). */
    static volatile float motorRpm, motorNm;

    static boolean motor(byte[] d) {
        if (d == null || d.length < 8) return false;
        motorRpm = u16(d, 0) - 32768;
        motorNm = u16(d, 6) / 8f - 4096;
        motorKw = motorRpm * motorNm / 9549f;
        braking();
        return true;
    }

    static boolean soc(byte[] d) {
        if (d == null || d.length < 1) return false;
        float v = (d[0] & 0xFF) * 100f / 255f;
        if (!Float.isNaN(soc) && v != soc && Math.abs(v - soc) < 2) count((v + soc) / 2);
        soc = v;
        return true;
    }
    static boolean tempMax(byte[] d) { if (d == null || d.length < 1) return false; tempMax = (d[0] & 0xFF) - 50; return true; }
    static boolean tempMin(byte[] d) { if (d == null || d.length < 1) return false; tempMin = (d[0] & 0xFF) - 50; return true; }
    static boolean speed(byte[] d) { if (d == null || d.length < 1) return false; kmh = d[0] & 0xFF; speedAt[speedN % 8] = at; speedV[speedN++ % 8] = kmh; return true; }

    /**
     * The driver is braking. The car does not tell (no known reading of the pedal), so it comes from how hard it slows
     * down: by the motor's regeneration or by the speed. In a logged drive lifting the foot gave up to 0.7 m/s2 and
     * braking 0.9 or more. Not seen: a very light touch, or the pedal held with the car stopped.
     */
    static volatile boolean braking;
    private static final long[] speedAt = new long[8];
    private static final float[] speedV = new float[8];
    private static int speedN;

    private static void braking() {
        float a = kmh >= 8 ? -motorKw * 1000 / (kmh / 3.6f * 1650) : 0;        // about 1650 kg with the driver
        for (int i = Math.max(0, speedN - 8); i < speedN - 1 && kmh > 0; i++) {
            long dt = speedAt[(speedN - 1) % 8] - speedAt[i % 8];
            if (dt > 1300 || at - speedAt[(speedN - 1) % 8] > 1500) continue;
            if (dt > 700) a = Math.max(a, (speedV[i % 8] - kmh) / 3.6f * 1000 / dt);
            break;
        }
        braking = a > (braking ? .65f : .9f);
    }
    static boolean engine(byte[] d) { if (d == null || d.length < 2) return false; engineRpm = u16(d, 0) / 4f; return true; }

    static boolean cellCharge(byte[] d) { if (d == null || d.length < 3) return false; socHi = (d[1] & 0xFF) / 2f; socLo = (d[2] & 0xFF) / 2f; return true; }
    static boolean boost(byte[] d) { if (d == null || d.length < 4) return false; boostIn = u16(d, 0) / 2f; boostOut = u16(d, 2) / 2f; return true; }
    static boolean climate(byte[] d) { if (d == null || d.length < 1) return false; acKw = (d[0] & 0xFF) / 20f; return true; }

    static boolean cells(byte[] d, long now) {
        if (d == null || d.length < 144) return false;
        float[] v = new float[72];
        for (int i = 0; i < 72; i++) {
            v[i] = u16(d, i * 2) * 5 / 65535f;
            if (v[i] < 1.5f || v[i] > 4.6f) return false;
        }
        cells = v;
        cellsAt = now;
        return true;
    }

    // ── the car's own gauge ──
    /**
     * Real charge -> what the dashboard shows. The gauge hides a reserve at both ends: an owner of this model logged 0 % at
     * 13.7 and 100 % at 91. The driver's own pairs (real, shown) go in between; the car does not give the shown value.
     */
    private static final float ZERO = 13.7f, FULL = 91f, KWH = 13.6f;
    static volatile float[][] gauge = {{ZERO, 0}, {FULL, 100}};

    /** «62.7:58,30.2:21» */
    static void loadGauge(String saved) {
        java.util.TreeMap<Float, Float> m = new java.util.TreeMap<Float, Float>();
        m.put(ZERO, 0f);
        m.put(FULL, 100f);
        for (String p : saved.split(",")) try {
            float r = Float.parseFloat(p.substring(0, p.indexOf(':'))), d = Float.parseFloat(p.substring(p.indexOf(':') + 1));
            for (java.util.Iterator<java.util.Map.Entry<Float, Float>> it = m.entrySet().iterator(); it.hasNext(); ) {
                java.util.Map.Entry<Float, Float> e = it.next();       // what contradicts the newer pair goes away
                float dr = e.getKey() - r, dd = e.getValue() - d;
                if (Math.abs(dr) < 3 || dr * dd <= 0) it.remove();
            }
            m.put(r, d);
        } catch (RuntimeException ignored) { }
        float[][] g = new float[m.size()][];
        int i = 0;
        for (java.util.Map.Entry<Float, Float> e : m.entrySet()) g[i++] = new float[]{e.getKey(), e.getValue()};
        gauge = g;
    }

    /** What the dashboard shows for the real charge of now, or NaN. */
    static float evPercent() { return evPercent(soc); }

    static float evPercent(float x) {
        float[][] g = gauge;
        if (Float.isNaN(x)) return x;
        if (g.length < 2) return Math.max(0, Math.min(100, g[0][1] + (x - g[0][0]) * 100 / (FULL - ZERO)));
        int i = 1;
        while (i < g.length - 1 && x > g[i][0]) i++;
        return Math.max(0, Math.min(100, g[i - 1][1] + (x - g[i - 1][0]) * (g[i][1] - g[i - 1][1]) / (g[i][0] - g[i - 1][0])));
    }

    /** Energy left for EV driving. */
    static float evKwh() {
        float[] a = gauge[0], b = gauge[gauge.length - 1];
        float zero = a[1] <= 0 || b[1] == a[1] ? a[0] : a[0] - a[1] * (b[0] - a[0]) / (b[1] - a[1]), h = health();
        return Float.isNaN(soc) ? Float.NaN : Math.max(0, soc - zero) / 100 * KWH * (Float.isNaN(h) ? 1 : h);
    }

    /** Hours until the dashboard would show 100 % at the present charging power, or NaN when not on the charger. */
    static float hoursToFull() {
        float e = evPercent(), h = health();
        if (flow() != FROM_CHARGER || Float.isNaN(e)) return Float.NaN;
        return (100 - e) / 100 * (FULL - ZERO) / 100 * KWH * (Float.isNaN(h) ? 1 : h) / -kw;
    }

    // ── health ──
    /** Capacity of each cell when new, Ah. */
    static final float NEW_AH = 51f;
    /** Full-charge capacity as the car reports it (747, 1D3E; known from the Toyota bZ4X), or NaN. */
    static volatile float carAh = Float.NaN;
    /** Capacity counted here (Ah that went through per % of charge) and how much charge it was counted over. */
    static volatile float countAh = Float.NaN, countSpan;
    /** An earlier count, kept between trips. */
    static volatile float oldAh = Float.NaN, oldSpan;
    static final float MIN_SPAN = 20;
    private static double ah, ahHi, ahLo;
    private static float socHiAt = Float.NaN, socLoAt = Float.NaN;

    static float bestAh() { return !Float.isNaN(carAh) ? carAh : countSpan >= MIN_SPAN ? countAh : oldAh; }

    /** Capacity against new, 0..1, or NaN if not known yet. */
    static float health() { float b = bestAh(); return Float.isNaN(b) ? b : Math.min(1.05f, b / NEW_AH); }

    static void resetCount() { ah = 0; socHiAt = socLoAt = Float.NaN; countAh = Float.NaN; countSpan = 0; }

    /** The charge changed one step: the moment when its value is exact. */
    private static void count(float edge) {
        if (Float.isNaN(socHiAt)) { socHiAt = socLoAt = edge; ahHi = ahLo = ah; return; }
        if (edge > socHiAt) { socHiAt = edge; ahHi = ah; }
        if (edge < socLoAt) { socLoAt = edge; ahLo = ah; }
        countSpan = socHiAt - socLoAt;
        if (countSpan > 0) countAh = (float) (Math.abs(ahLo - ahHi) / countSpan * 100);
    }

    /** Full-charge capacities: several 16-bit values, Ah x100. Only believable ones count. */
    static boolean capacity(byte[] d) {
        float sum = 0;
        int n = 0;
        for (int i = 0; d != null && i + 1 < d.length; i += 2) {
            float v = u16(d, i) / 100f;
            if (v >= NEW_AH * .4f && v <= NEW_AH * 1.15f) { sum += v; n++; }
        }
        if (n == 0) return false;
        carAh = sum / n;
        return true;
    }

    /** Cells under load: how each cell's distance from the average moves with the current. Its slope is extra resistance. */
    private static int ln;
    private static double sI, sII;
    private static final double[] sD = new double[72], sID = new double[72];
    static volatile float loadMin, loadMax;
    static final int MIN_LOADS = 6;
    static final float MIN_SWING = 50;

    static synchronized void load(float[] v, float current) {
        double avg = 0;
        for (float x : v) avg += x / v.length;
        ln++; sI += current; sII += current * current;
        for (int i = 0; i < v.length; i++) { double d = (v[i] - avg) * 1000; sD[i] += d; sID[i] += d * current; }
        loadMin = ln == 1 ? current : Math.min(loadMin, current);
        loadMax = ln == 1 ? current : Math.max(loadMax, current);
    }

    static int loads() { return ln; }

    /** Resistance of each cell above the average, in milliohms; null until there are enough readings at different currents. */
    static synchronized float[] extraOhms() {
        double q = ln * sII - sI * sI;
        if (ln < MIN_LOADS || loadMax - loadMin < MIN_SWING || q <= 0) return null;
        float[] o = new float[72];
        for (int i = 0; i < 72; i++) o[i] = (float) (-(ln * sID[i] - sI * sD[i]) / q);
        return o;
    }

    /** Where the battery power goes to or comes from. */
    static int flow() {
        if (kw > REST_KW) return motorKw > 0.5f ? TO_MOTOR : TO_CAR;
        if (kw >= -REST_KW) return IDLE;
        if (motorKw < -1) return FROM_BRAKES;
        if (engineRpm > 0) return FROM_ENGINE;
        return kmh == 0 && motorKw > -0.1f ? FROM_CHARGER : FROM_MOTOR;
    }
}
