package com.stradaos.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One trip of the hybrid, from the moment the car is switched on until it is switched off. Fed with the readings in
 * {@link Hybrid}. No Android here, so it can be tested on a PC.
 */
final class Trip {
    /** Shorter trips (moving the car in the garage) are not kept. */
    static final double MIN_KM = 0.05;
    /** Without data for this long the trip is over, even if the scanner was unplugged before the car was off. */
    static final long LOST_MS = 10 * 60000L;

    long start, end;
    double km, evKm, outWh, inWh, brakeWh, engineS, moveS;
    /** Battery energy with the engine off (net), climate energy, and times the engine started. */
    double evWh, acWh, starts;
    double maxOut, maxIn, maxKmh, soc0, soc1, maxTemp = Double.NaN, maxCoolant = Double.NaN;

    /** The trip under way, or null with the car off. */
    static volatile Trip cur;
    /** The last finished trip. */
    static volatile Trip last;
    private long tick;
    private float lastRpm;
    /** Energy and distance of about the last kilometre without the engine (older metres weigh less). */
    static volatile double nowWh, nowKm;
    /** Learned EV consumption: energy and distance of the last trips, starting from the official figure (10.6 kWh, 71 km). */
    static volatile double ecoWh = 750, ecoKm = 5;

    /** EV consumption in Wh/km, with this trip included. */
    static double wattHoursPerKm() {
        Trip t = cur;
        double w = ecoWh + (t == null ? 0 : t.evWh), k = ecoKm + (t == null ? 0 : t.evKm);
        return Math.max(80, Math.min(400, w / k));
    }

    /** Adds a finished trip to the learned consumption; about the last 50 km count. */
    static void learn(Trip t) {
        ecoWh += t.evWh; ecoKm += t.evKm;
        if (ecoKm > 50) { ecoWh *= 50 / ecoKm; ecoKm = 50; }
        if (ecoWh < 0) ecoWh = 0;
    }

    /** A new battery reading. «mono» = elapsedRealtime, «wall» = clock time, coolant NaN if unknown. */
    static void step(long mono, long wall, double coolant) {
        Trip t = cur;
        if (t == null) { t = new Trip(); t.start = wall; t.soc0 = Hybrid.soc; cur = t; nowWh = nowKm = 0; }
        double dt = t.tick > 0 ? (mono - t.tick) / 1000.0 : 0;
        t.tick = mono;
        t.end = wall;
        if (dt > 0 && dt * 1000 <= Hybrid.GAP_MS) {
            double wh = Hybrid.kw * dt / 3.6, d = Hybrid.kmh * dt / 3600;
            if (wh > 0) t.outWh += wh; else t.inWh -= wh;
            if (Hybrid.flow() == Hybrid.FROM_BRAKES) t.brakeWh -= wh;
            t.km += d;
            if (Hybrid.engineRpm > 0) t.engineS += dt;
            else {
                t.evKm += d;
                t.evWh += wh;
                double fade = Math.exp(-d);
                nowWh = nowWh * fade + wh;
                nowKm = nowKm * fade + d;
            }
            if (Hybrid.acKw > 0) t.acWh += Hybrid.acKw * dt / 3.6;
            if (Hybrid.kmh > 0) t.moveS += dt;
        }
        if (Hybrid.engineRpm > 0 && t.lastRpm == 0) t.starts++;
        t.lastRpm = Hybrid.engineRpm;
        t.maxOut = Math.max(t.maxOut, Hybrid.kw);
        t.maxIn = Math.max(t.maxIn, -Hybrid.kw);
        t.maxKmh = Math.max(t.maxKmh, Hybrid.kmh);
        if (Double.isNaN(t.soc0)) t.soc0 = Hybrid.soc;
        if (!Float.isNaN(Hybrid.soc)) t.soc1 = Hybrid.soc;
        if (!Float.isNaN(Hybrid.tempMax)) t.maxTemp = Double.isNaN(t.maxTemp) ? Hybrid.tempMax : Math.max(t.maxTemp, Hybrid.tempMax);
        if (!Double.isNaN(coolant)) t.maxCoolant = Double.isNaN(t.maxCoolant) ? coolant : Math.max(t.maxCoolant, coolant);
    }

    /** Ends the trip under way; returns it, or null if it was too short to keep. */
    static Trip finish() {
        Trip t = cur;
        cur = null;
        if (t == null || t.km < MIN_KM) return null;
        last = t;
        return t;
    }

    long seconds() { return Math.max(0, (end - start) / 1000); }

    static final String HEADER = "start_ms,end_ms,km,ev_km,out_wh,in_wh,brake_wh,engine_s,moving_s,max_out_kw,max_in_kw,max_kmh,soc_start,soc_end,max_batt_c,max_coolant_c,ev_wh,climate_wh,engine_starts";

    String line() {
        StringBuilder b = new StringBuilder().append(start).append(',').append(end);
        for (double v : new double[]{km, evKm, outWh, inWh, brakeWh, engineS, moveS, maxOut, maxIn, maxKmh, soc0, soc1, maxTemp, maxCoolant, evWh, acWh, starts})
            b.append(',').append(Double.isNaN(v) ? "" : String.format(Locale.US, "%.3f", v));
        return b.toString();
    }

    /** A saved line, or null if it is not one. */
    static Trip parse(String l) {
        try {
            String[] c = l.split(",", -1);
            double[] v = new double[17];
            for (int i = 0; i < 17; i++) v[i] = i > 13 && c.length < 19 ? 0 : c[i + 2].length() == 0 ? Double.NaN : Double.parseDouble(c[i + 2]);
            Trip t = new Trip();
            t.start = Long.parseLong(c[0]); t.end = Long.parseLong(c[1]);
            t.km = v[0]; t.evKm = v[1]; t.outWh = v[2]; t.inWh = v[3]; t.brakeWh = v[4]; t.engineS = v[5]; t.moveS = v[6];
            t.maxOut = v[7]; t.maxIn = v[8]; t.maxKmh = v[9]; t.soc0 = v[10]; t.soc1 = v[11]; t.maxTemp = v[12]; t.maxCoolant = v[13];
            t.evWh = v[14]; t.acWh = v[15]; t.starts = v[16];
            return t;
        } catch (RuntimeException e) { return null; }
    }

    /** The saved trips, newest first. */
    static List<Trip> read(java.io.File f) {
        List<Trip> out = new ArrayList<Trip>();
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
            try {
                String l;
                while ((l = r.readLine()) != null) { Trip t = parse(l); if (t != null) out.add(0, t); }
            } finally { r.close(); }
        } catch (java.io.IOException ignored) { }
        return out;
    }

    static void save(java.io.File f, Trip t) throws java.io.IOException {
        boolean fresh = !f.exists();
        java.io.FileWriter w = new java.io.FileWriter(f, true);
        try { if (fresh) w.write(HEADER + "\n"); w.write(t.line() + "\n"); } finally { w.close(); }
    }
}
