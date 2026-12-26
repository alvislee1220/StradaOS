package com.stradaos.launcher;

/**
 * More readings of the car beyond the battery: fuel, last refuels, tyres, 12 V battery current and the temperatures of the
 * electric drive. No Android here, so the decoding can be tested on a PC.
 *   7C0 1022  fuel, L x100 · 7C0 10A2  last three refuels (level before, after, odometer), checked on the owner's Prius
 *   750/40 1073  light switch at headlights (stays 0 in AUTO, even with the low beam on);
 *   750/41 1013 byte 1  any light on, also in AUTO: both found and checked on the owner's Prius
 *   745 1738  charge as the charging computer sees it, %; 7C4 1001  cabin temperature x100 (known from the bZ4X)
 *   750/2A 1004, 1005, 2021  tyre temperature, pressure and position; 7D2 list below: answered by 2023-2025 cars (OBDb)
 */
final class Extras {
    private Extras() { }

    /** A value of the hybrid computer: request, first byte, bytes, factor, offset. */
    static final class Pid {
        final String id, label, unit;
        final int at, len;
        final float mul, add;
        volatile float value = Float.NaN;
        int refused;
        /** When it was last read (elapsedRealtime). */
        volatile long time;
        Pid(String id, int at, int len, double mul, double add, String label, String unit) { this.id = id; this.at = at; this.len = len; this.mul = (float) mul; this.add = (float) add; this.label = label; this.unit = unit; }
        boolean has() { return !Float.isNaN(value); }
    }

    static final Pid AMP12 = new Pid("15F7", 0, 2, .0038147, -125, "Corriente de la batería de 12 V", "A"),
        COOL = new Pid("1F05", 0, 1, 1, -40, "Refrigerante", "°C"),
        MOTOR = new Pid("10A5", 0, 1, 1, -40, "Inversor del motor eléctrico", "°C"),
        GEN = new Pid("10A8", 0, 1, 1, -40, "Inversor del generador", "°C"),
        ICOOL = new Pid("10B2", 0, 1, 1, -40, "Refrigerante del inversor", "°C"),
        CONV = new Pid("10A7", 0, 1, 1, -40, "Convertidor de voltaje", "°C"),
        DCDC = new Pid("111C", 0, 1, .78125, 0, "Cargador de 12 V (DC-DC)", "A"),
        TEMP12 = new Pid("15F8", 0, 2, .1, -40, "Temperatura de la batería de 12 V", "°C"),
        AIR = new Pid("1F46", 0, 1, 1, -40, "Temperatura exterior", "°C"),
        PEDAL = new Pid("1F49", 0, 1, 100 / 255.0, 0, "Pedal acelerador", "%"),
        ODO = new Pid("0103", 1, 3, 1, 0, "Odómetro", "km");
    static final Pid[] ALL = {AMP12, COOL, MOTOR, GEN, ICOOL, CONV, DCDC, TEMP12, AIR, PEDAL, ODO};

    /** Current of the 12 V battery, + = charging; NaN if the car does not give it or it is old. */
    static float amp12(long now) { return AMP12.has() && now - AMP12.time < 60000 ? AMP12.value : Float.NaN; }

    static boolean read(Pid p, byte[] d) {
        if (d == null || d.length < p.at + p.len) { p.refused++; return false; }
        p.refused = 0;
        long v = 0;
        for (int i = 0; i < p.len; i++) v = v << 8 | (d[p.at + i] & 0xFF);
        p.value = v * p.mul + p.add;
        return true;
    }

    // ── fuel ──
    static volatile float fuel = Float.NaN;
    /** Newest first: level before, level after, odometer. */
    static volatile float[][] refuels;

    static boolean fuel(byte[] d) {
        if (d == null || d.length < 2) return false;
        int v = u16(d, 0);
        if (v == 0xFFFF || v > 8000) return false;
        fuel = v / 100f;
        return true;
    }

    static boolean refuels(byte[] d) {
        if (d == null || d.length < 24) return false;
        java.util.List<float[]> l = new java.util.ArrayList<float[]>();
        for (int i = 16; i >= 0; i -= 8) {
            float a = u16(d, i + 1) / 100f, b = u16(d, i + 3) / 100f;
            int o = (d[i + 5] & 0xFF) << 16 | u16(d, i + 6);
            if (b > a && b < 80 && o > 0 && o < 2000000) l.add(new float[]{a, b, o});
        }
        if (l.isEmpty()) return false;
        refuels = l.toArray(new float[0][]);
        return true;
    }

    /** Fuel per 100 km between the last two refuels, electric kilometres included, and the distance; null if unknown. */
    static float[] lastTank() {
        float[][] r = refuels;
        if (r == null || r.length < 2) return null;
        float km = r[0][2] - r[1][2], l = r[1][1] - r[0][0];
        return km < 50 || l <= 0 ? null : new float[]{l / km * 100, km};
    }

    // ── lights ──
    static final int UNKNOWN = -1, OFF = 0, SMALL = 1, HEAD = 2;
    private static volatile int lights = UNKNOWN;
    private static volatile long lightsAt;
    private static boolean small;

    /**
     * The driver leaves the switch in AUTO: then any light on means the headlights are on, because AUTO turns them on
     * together. No reading tells the lamps themselves. False = by the switch, which can tell the small lights apart.
     */
    static volatile boolean auto = true;

    static boolean lights(byte[] low, byte[] any, long now) {
        if (auto) {
            if (any == null || any.length < 2) return false;
            lights = (any[1] & 1) != 0 ? HEAD : OFF;
            lightsAt = now;
            return true;
        }
        if (low == null || low.length < 1) return false;
        if ((low[0] & 1) != 0) { lights = HEAD; small = false; }
        else {
            if (any != null && any.length > 1) small = (any[1] & 1) != 0;      // null = not asked this time: as before
            lights = small ? SMALL : OFF;
        }
        lightsAt = now;
        return true;
    }

    /** The lights now, or UNKNOWN if they have not been read for a while. */
    static int lights(long now) { return now - lightsAt > 40000 ? UNKNOWN : lights; }

    /** Charge according to the charging computer, % (to compare with the dashboard), and cabin temperature. */
    static volatile float plugSoc = Float.NaN, cabin = Float.NaN;

    static boolean plugSoc(byte[] d) { if (d == null || d.length < 1 || (d[0] & 0xFF) > 100) return false; plugSoc = d[0] & 0xFF; return true; }
    static boolean cabin(byte[] d) { if (d == null || d.length < 2) return false; float v = u16(d, 0) / 100f; if (v > 90) return false; cabin = v; return true; }

    // ── tyres: front left, front right, rear left, rear right ──
    static final float[] psi = {Float.NaN, Float.NaN, Float.NaN, Float.NaN}, tyreC = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
    static volatile long tyresAt;
    /** Below this a tyre is shown in yellow / red; the right pressure is on the car's door label. */
    static final float LOW = 30, FLAT = 26;

    static boolean tyres(byte[] pos, byte[] press, byte[] temp, long now) {
        if (pos == null || press == null || pos.length < 4 || press.length < 8) return false;
        boolean any = false;
        for (int i = 0; i < 4; i++) {
            int k = pos[i] - 1, p = press[i * 2 + 1] & 0xFF;
            if (k < 0 || k > 3 || p == 0) continue;           // a wheel reports only after it has turned for a while
            psi[k] = p / 4.125f - 5.697f;
            tyreC[k] = temp != null && temp.length > i && temp[i] != 0 ? (temp[i] & 0xFF) - 40 : Float.NaN;
            any = true;
        }
        if (any) tyresAt = now;
        return any;
    }

    static float lowest() { float m = Float.NaN; for (float p : psi) if (!Float.isNaN(p) && !(p >= m)) m = p; return m; }

    /** Joins hand-made frames («2A10086210040000», «2A21…»): reply after «62 id», or null. */
    static byte[] ext(String first, String rest, String ext, String id) {
        StringBuilder b = new StringBuilder();
        int size = -1, seq = 1;
        for (String l : (first + "\r" + rest).split("[\r\n]+")) {
            if (!l.matches("[0-9A-F]{6,16}") || !l.startsWith(ext)) continue;
            String f = l.substring(2);
            if (size < 0 && f.charAt(0) == '0') { int n = f.charAt(1) - '0'; if (n < 1 || f.length() < 2 + n * 2) return null; size = n; b.append(f.substring(2, 2 + n * 2)); break; }
            if (size < 0 && f.charAt(0) == '1') { size = Integer.parseInt(f.substring(1, 4), 16); b.append(f.substring(4)); }
            else if (size > 0 && f.charAt(0) == '2') { if (Character.digit(f.charAt(1), 16) != (seq++ & 15)) return null; b.append(f.substring(2)); }
        }
        if (size < 0 || b.length() < size * 2 || !b.toString().startsWith("62" + id)) return null;
        byte[] o = new byte[size - 3];
        for (int i = 0; i < o.length; i++) o[i] = (byte) Integer.parseInt(b.substring(6 + i * 2, 8 + i * 2), 16);
        return o;
    }

    private static int u16(byte[] d, int i) { return (d[i] & 0xFF) << 8 | (d[i + 1] & 0xFF); }

    static void clear() {
        for (Pid p : ALL) { p.value = Float.NaN; p.refused = 0; }
        fuel = plugSoc = cabin = Float.NaN;
        lights = UNKNOWN;
        refuels = null;
        for (int i = 0; i < 4; i++) psi[i] = tyreC[i] = Float.NaN;
        tyresAt = 0;
    }
}
