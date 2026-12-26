package com.stradaos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The cards of «My page»: everything that can be shown there, and the ones the driver chose. */
final class MyCards {
    static final int MAX = 12;
    static final String DEFAULT = "range,allrange,fuel,evavg,evpart,regen,trip,avg,tmax,water,v12,low";
    static final String[] GROUPS = {"Conducción", "Energía", "Batería híbrida", "Batería de 12 V", "Motor y combustible", "Temperaturas", "Neumáticos", "Estado del auto", "Otros datos del auto"};

    /** id, group, name. */
    static final String[][] ALL = {
        {"speed", "0", "Velocidad"}, {"avg", "0", "Velocidad media"}, {"max", "0", "Velocidad máxima"}, {"trip", "0", "Distancia del viaje"}, {"time", "0", "Tiempo del viaje"},
        {"odo", "0", "Odómetro"}, {"mode", "0", "Modo EV / HV"}, {"pedal", "0", "Pedal acelerador"}, {"evkm", "0", "Kilómetros eléctricos"}, {"hvkm", "0", "Kilómetros con motor"}, {"stop", "0", "Tiempo detenido"},
        {"kw", "1", "Potencia de la batería"}, {"motor", "1", "Potencia del motor eléctrico"}, {"out", "1", "Energía usada"}, {"in", "1", "Energía recuperada"}, {"regen", "1", "Recuperada al frenar"},
        {"evnow", "1", "Consumo EV, último km"}, {"evavg", "1", "Consumo EV del viaje"}, {"evpart", "1", "Con el motor apagado"}, {"ac", "1", "Climatizador"},
        {"net", "1", "Energía neta del viaje"}, {"used", "1", "Batería usada en el viaje"}, {"acwh", "1", "Climatizador en el viaje"}, {"maxout", "1", "Potencia máxima"}, {"maxin", "1", "Regeneración máxima"},
        {"mrpm", "1", "Giro del motor eléctrico"}, {"mnm", "1", "Par del motor eléctrico"}, {"boost", "1", "Elevador de voltaje"},
        {"ev", "2", "Batería EV (tablero)"}, {"soc", "2", "Carga real"}, {"range", "2", "Autonomía EV"}, {"kwh", "2", "Energía EV restante"}, {"full", "2", "Carga completa en"},
        {"volts", "2", "Voltaje"}, {"amps", "2", "Corriente"}, {"tmax", "2", "Temperatura máxima"}, {"tmin", "2", "Temperatura mínima"}, {"health", "2", "Salud de la batería"},
        {"ah", "2", "Capacidad de la batería"}, {"cdiff", "2", "Diferencia entre celdas"}, {"cmin", "2", "Celda más baja"}, {"cmax", "2", "Celda más alta"}, {"plug", "2", "Carga según el computador de carga"},
        {"v12", "3", "Batería de 12 V"}, {"a12", "3", "Corriente de la batería de 12 V"}, {"w12", "3", "Potencia de carga de 12 V"}, {"dcdc", "3", "Cargador de 12 V (DC-DC)"}, {"t12", "3", "Temperatura de la batería de 12 V"},
        {"rpm", "4", "RPM"}, {"fuel", "4", "Combustible"}, {"allrange", "4", "Autonomía total"}, {"fuelrange", "4", "Autonomía con gasolina"}, {"tank", "4", "Último tanque"}, {"sincekm", "4", "Distancia desde la recarga"}, {"sincel", "4", "Gastado desde la recarga"}, {"sinceavg", "4", "Consumo desde la recarga"}, {"fill", "4", "Última recarga"}, {"engine", "4", "Motor encendido"}, {"starts", "4", "Arranques"},
        {"water", "5", "Refrigerante"}, {"outside", "5", "Temperatura exterior"}, {"cabin", "5", "Temperatura de la cabina"}, {"inv", "5", "Inversor del motor eléctrico"}, {"gen", "5", "Inversor del generador"},
        {"icool", "5", "Refrigerante del inversor"}, {"conv", "5", "Convertidor de voltaje"},
        {"fl", "6", "Delantero izquierdo"}, {"fr", "6", "Delantero derecho"}, {"rl", "6", "Trasero izquierdo"}, {"rr", "6", "Trasero derecho"}, {"low", "6", "Neumático más bajo"}, {"tdiff", "6", "Diferencia de presión"}, {"thot", "6", "Neumático más caliente"},
        {"faults", "7", "Códigos de falla"}, {"lights", "7", "Luces"}, {"drops", "7", "Cortes del escáner"}, {"clock", "7", "Hora"}};
    /** Standard readings that are already above. */
    private static final List<Obd.Sensor> SAME = Arrays.asList(Obd.COOLANT, Obd.VOLT, Obd.RPM, Obd.SPEED, Obd.ODO, Obd.AMBIENT, Obd.HV_KW, Obd.HV_MOTOR, Obd.HV_SOC, Obd.CONSUMPTION, Obd.FUEL_H, Obd.AVG);

    /** What is on the page now. */
    static volatile List<String> mine = new ArrayList<String>();

    static void load(String s) {
        List<String> l = new ArrayList<String>();
        for (String k : s.split(",")) if (label(k) != null && l.size() < MAX && !l.contains(k)) l.add(k);
        mine = l;
    }

    static String save() {
        StringBuilder b = new StringBuilder();
        for (String k : mine) b.append(b.length() > 0 ? "," : "").append(k);
        return b.toString();
    }

    /** Puts a card in a place; one that is already on the page changes places with it. at = size adds it. */
    static void put(int at, String id) {
        List<String> l = new ArrayList<String>(mine);
        int old = l.indexOf(id);
        if (at >= l.size()) { if (old < 0 && l.size() < MAX) l.add(id); }
        else { if (old >= 0) l.set(old, l.get(at)); l.set(at, id); }
        mine = l;
    }

    static void remove(int at) {
        List<String> l = new ArrayList<String>(mine);
        if (at < l.size()) l.remove(at);
        mine = l;
    }

    private static Obd.Sensor sensor(String id) {
        if (id.startsWith("s:")) for (Obd.Sensor s : Obd.ALL) if (s.key.equals(id.substring(2))) return s;
        return null;
    }

    /** The name (a key for I18n), or null if there is no such card. */
    static String label(String id) {
        for (String[] a : ALL) if (a[0].equals(id)) return a[2];
        Obd.Sensor s = sensor(id);
        return s == null ? null : s.label;
    }

    /** The cards of a group. In the last one, only what this car has answered. */
    static List<String> group(int g) {
        List<String> l = new ArrayList<String>();
        for (String[] a : ALL) if (a[1].equals("" + g)) l.add(a[0]);
        if (g == GROUPS.length - 1) for (Obd.Sensor s : Obd.ALL) if (!SAME.contains(s) && (s.has() || mine.contains("s:" + s.key))) l.add("s:" + s.key);
        return l;
    }

    static boolean has(String... ids) { for (String i : ids) if (mine.contains(i)) return true; return false; }
    static boolean cells() { return has("cdiff", "cmin", "cmax", "ah", "health"); }
    static boolean tyres() { return has("fl", "fr", "rl", "rr", "low", "tdiff", "thot"); }

    /** What has to be asked to the hybrid computer for the cards on the page. */
    static List<Extras.Pid> pids() {
        List<Extras.Pid> l = new ArrayList<Extras.Pid>();
        boolean since = has("sincekm", "sinceavg");
        String[] k = {"water", "inv", "gen", "icool", "conv", "dcdc", "t12", "outside", "pedal", "odo"};
        Extras.Pid[] p = {Extras.COOL, Extras.MOTOR, Extras.GEN, Extras.ICOOL, Extras.CONV, Extras.DCDC, Extras.TEMP12, Extras.AIR, Extras.PEDAL, Extras.ODO};
        for (int i = 0; i < k.length; i++) if ((has(k[i]) || since && p[i] == Extras.ODO) && p[i].refused < 3) l.add(p[i]);
        return l;
    }

    /** The standard readings for the cards on the page. */
    static List<Obd.Sensor> sensors() {
        List<Obd.Sensor> l = new ArrayList<Obd.Sensor>();
        for (String k : mine) { Obd.Sensor s = sensor(k); if (s != null) l.add(s); }
        return l;
    }

    // ── values ──

    private static String f(String f, double v) { return String.format(I18n.num, f, v); }
    private static String[] deg(float c) { return Float.isNaN(c) ? null : new String[]{"" + Math.round(Units.to("°C", c)), Units.unit("°C")}; }
    private static String[] speed(double k) { return Double.isNaN(k) ? null : new String[]{"" + Math.round(Units.to("km/h", (float) k)), Units.unit("km/h")}; }
    private static String[] km(double k, String f) { return new String[]{f(f, Units.to("km", (float) k)), Units.unit("km")}; }
    private static String[] wh(double w) { return Math.abs(w) < 1000 ? new String[]{"" + Math.round(w), "Wh"} : new String[]{f("%.2f", w / 1000), "kWh"}; }
    private static String[] pid(Extras.Pid p, String f) { return !p.has() ? null : "°C".equals(p.unit) ? deg(p.value) : new String[]{f(f, p.value), p.unit}; }

    private static boolean recent(Obd.Sensor s, long now) { return s.has() && now - s.at < 60000; }

    private static String[] tyre(int i) {
        float q = Extras.psi[i], c = Extras.tyreC[i];
        return Float.isNaN(q) ? null : new String[]{"" + Math.round(q), "psi" + (Float.isNaN(c) ? "" : "  ·  " + Math.round(Units.to("°C", c)) + Units.unit("°C"))};
    }

    /** Of the 72 cells: 0 lowest voltage, 1 highest, 2 the difference, 3 and 4 which ones they are. NaN = not read lately. */
    static float cell(int what) {
        float[] v = Hybrid.cells;
        if (v == null || android.os.SystemClock.elapsedRealtime() - Hybrid.cellsAt > 90000) return Float.NaN;
        int lo = 0, hi = 0;
        for (int i = 1; i < v.length; i++) { if (v[i] < v[lo]) lo = i; if (v[i] > v[hi]) hi = i; }
        return what == 0 ? v[lo] : what == 1 ? v[hi] : what == 2 ? v[hi] - v[lo] : what == 3 ? lo : hi;
    }

    static int lowest() {
        int n = -1;
        for (int i = 0; i < 4; i++) if (!Float.isNaN(Extras.psi[i]) && (n < 0 || Extras.psi[i] < Extras.psi[n])) n = i;
        return n;
    }

    /** Value and unit as they are shown, or null without a reading. */
    static String[] value(String id, boolean live, long now) {
        Trip t = Trip.cur;
        // from the trip or kept from before: also when the car is quiet
        if (id.equals("clock")) return new String[]{MonitorView.clock(System.currentTimeMillis()), ""};
        if (t != null) {
            if (id.equals("trip")) return km(t.km, "%.1f");
            if (id.equals("time")) return new String[]{MonitorView.time(t.seconds()), ""};
            if (id.equals("avg")) return t.seconds() < 20 ? null : speed(t.km / t.seconds() * 3600);
            if (id.equals("max")) return speed(t.maxKmh);
            if (id.equals("out")) return wh(t.outWh);
            if (id.equals("in")) return wh(t.inWh);
            if (id.equals("regen")) return t.outWh <= 20 ? null : new String[]{Math.round(t.brakeWh / t.outWh * 100) + "%", FlowView.energy(t.brakeWh)};
            if (id.equals("evavg")) return t.evKm <= .3 ? null : Units.ev(t.evWh / t.evKm);
            if (id.equals("evkm")) return km(t.evKm, "%.1f");
            if (id.equals("hvkm")) return km(Math.max(0, t.km - t.evKm), "%.1f");
            if (id.equals("stop")) return new String[]{MonitorView.time(Math.max(0, t.seconds() - t.moveS)), ""};
            if (id.equals("net")) return wh(t.outWh - t.inWh);
            if (id.equals("used")) return Double.isNaN(t.soc0) || Double.isNaN(t.soc1) ? null : new String[]{"" + Math.round(Hybrid.evPercent((float) t.soc0) - Hybrid.evPercent((float) t.soc1)), "%"};
            if (id.equals("acwh")) return wh(t.acWh);
            if (id.equals("maxout")) return new String[]{f("%.1f", t.maxOut), "kW"};
            if (id.equals("maxin")) return new String[]{f("%.1f", t.maxIn), "kW"};
            if (id.equals("evpart")) return t.km < .05 ? null : new String[]{"" + Math.round(t.evKm / t.km * 100), "%"};
            if (id.equals("engine")) return new String[]{MonitorView.time(t.engineS), ""};
            if (id.equals("starts")) return new String[]{"" + Math.round(t.starts), ""};
        }
        if (id.equals("odo")) return !Extras.ODO.has() ? null : new String[]{I18n.integer(Math.round(Units.to("km", Extras.ODO.value))), Units.unit("km")};
        if (id.equals("tank")) { float[] a = Extras.lastTank(); return a == null ? null : Units.fuel(a[0]); }
        if (id.equals("health")) { float h = Hybrid.health(); return Float.isNaN(h) ? null : new String[]{"≈ " + Math.round(h * 100), "%"}; }
        if (id.equals("ah")) return Float.isNaN(Hybrid.bestAh()) ? null : new String[]{"≈ " + f("%.1f", Hybrid.bestAh()), "/ " + Math.round(Hybrid.NEW_AH) + " Ah"};
        if (id.equals("faults")) return Obd.dtcOkAt == 0 && MonitorView.faults() == 0 ? null : new String[]{"" + MonitorView.faults(), I18n.t(MonitorView.faults() == 0 ? "Sin códigos" : "Ver Diagnóstico")};
        if (id.equals("drops")) return new String[]{"" + Obd.drops, Obd.drops > 0 ? MonitorView.clock(Obd.lastDrop) : ""};
        float[][] r = Extras.refuels;
        if (id.equals("fill")) return r == null ? null : new String[]{f("%.1f", r[0][1] - r[0][0]), "L  ·  " + I18n.integer(Math.round(Units.to("km", r[0][2]))) + " " + Units.unit("km")};
        if (r != null && Extras.ODO.has()) {
            float d = Extras.ODO.value - r[0][2], l = r[0][1] - Extras.fuel;
            if (id.equals("sincekm")) return d < 0 ? null : km(d, "%.0f");
            if (id.equals("sinceavg")) return d < 50 || !(l > .5f) ? null : Units.fuel(l / d * 100);
        }
        // from the car: only while it answers
        if (!live) return null;
        boolean soc = !Float.isNaN(Hybrid.soc);
        if (id.equals("speed")) return speed(Hybrid.kmh);
        if (id.equals("mode")) return Hybrid.mode > 2 ? null : new String[]{Hybrid.mode == 1 ? "EV" : Hybrid.mode == 0 ? "HV" : "CHG", I18n.t(Hybrid.engineRpm > 0 ? "Motor encendido" : "Motor apagado")};
        if (id.equals("rpm")) return new String[]{"" + Math.round(Hybrid.engineRpm), "rpm"};
        if (id.equals("kw")) return new String[]{f("%+.1f", zero(Hybrid.kw)), "kW"};
        if (id.equals("motor")) return new String[]{f("%+.1f", zero(Hybrid.motorKw)), "kW"};
        if (id.equals("volts")) return new String[]{"" + Math.round(Hybrid.volts), "V"};
        if (id.equals("amps")) return new String[]{f("%+.0f", zero(Hybrid.amps)), "A"};
        if (id.equals("tmax")) return deg(Hybrid.tempMax);
        if (id.equals("tmin")) return deg(Hybrid.tempMin);
        if (id.equals("ac")) return Float.isNaN(Hybrid.acKw) ? null : new String[]{f("%.1f", Hybrid.acKw), "kW"};
        if (id.equals("ev")) return soc ? new String[]{"" + Math.round(Hybrid.evPercent()), "%"} : null;
        if (id.equals("soc")) return soc ? new String[]{f("%.1f", Hybrid.soc), "%"} : null;
        if (id.equals("kwh")) return soc ? new String[]{"≈ " + f("%.1f", Hybrid.evKwh()), "kWh"} : null;
        if (id.equals("range")) return soc ? new String[]{"≈ " + Math.round(Units.to("km", (float) (Hybrid.evKwh() * 1000 / Trip.wattHoursPerKm()))), Units.unit("km")} : null;
        if (id.equals("full")) { float h = Hybrid.hoursToFull(); return Float.isNaN(h) ? null : new String[]{"≈ " + MonitorView.hours(h), I18n.t("Cargando")}; }
        if (id.equals("evnow")) return Hybrid.engineRpm > 0 || Trip.nowKm <= .25 ? null : Units.ev(Trip.nowWh / Trip.nowKm);
        if (id.equals("v12")) return recent(Obd.VOLT, now) ? new String[]{f("%.1f", Obd.VOLT.value), "V"} : null;
        float a12 = Extras.amp12(now);
        if (id.equals("a12")) return Float.isNaN(a12) ? null : new String[]{f("%+.1f", zero(a12)), "A"};
        if (id.equals("w12")) return Float.isNaN(a12) || !recent(Obd.VOLT, now) ? null : new String[]{f("%+.0f", zero(a12 * Obd.VOLT.value)), "W"};
        if (id.equals("fuel")) return Float.isNaN(Extras.fuel) ? null : new String[]{f("%.1f", Extras.fuel), "L"};
        if (id.equals("sincel")) return r == null || Float.isNaN(Extras.fuel) ? null : new String[]{f("%.1f", Math.max(0, r[0][1] - Extras.fuel)), "L"};
        if (id.equals("fuelrange") || id.equals("allrange")) {
            float[] a = Extras.lastTank();
            if (a == null || Float.isNaN(Extras.fuel) || !soc) return null;
            double k = Extras.fuel / a[0] * 100 + (id.equals("allrange") ? Hybrid.evKwh() * 1000 / Trip.wattHoursPerKm() : 0);
            return new String[]{"≈ " + Math.round(Units.to("km", (float) k)), Units.unit("km")};
        }
        if (id.equals("mrpm")) return new String[]{I18n.integer(Math.round(Hybrid.motorRpm)), "rpm"};
        if (id.equals("mnm")) return new String[]{f("%+.0f", zero(Hybrid.motorNm)), "Nm"};
        if (id.equals("boost")) return Float.isNaN(Hybrid.boostOut) ? null : new String[]{"" + Math.round(Hybrid.boostOut), "V"};
        if (id.equals("plug")) return Float.isNaN(Extras.plugSoc) ? null : new String[]{"" + Math.round(Extras.plugSoc), "%"};
        if (id.equals("cmin") || id.equals("cmax")) { float x = cell(id.equals("cmin") ? 0 : 1); return Float.isNaN(x) ? null : new String[]{f("%.3f", x), "V  ·  #" + ((int) cell(id.equals("cmin") ? 3 : 4) + 1)}; }
        if (id.equals("cdiff")) { float x = cell(2); return Float.isNaN(x) ? null : new String[]{"" + Math.round(x * 1000), "mV"}; }
        if (id.equals("tdiff")) { float lo = 999, hi = 0; for (float q : Extras.psi) { if (Float.isNaN(q)) return null; lo = Math.min(lo, q); hi = Math.max(hi, q); } return new String[]{f("%.1f", hi - lo), "psi"}; }
        if (id.equals("thot")) { int n = -1; for (int i = 0; i < 4; i++) if (!Float.isNaN(Extras.tyreC[i]) && (n < 0 || Extras.tyreC[i] > Extras.tyreC[n])) n = i; return n < 0 ? null : new String[]{deg(Extras.tyreC[n])[0], Units.unit("°C") + "  ·  " + I18n.t(label(new String[]{"fl", "fr", "rl", "rr"}[n]))}; }
        if (id.equals("water")) return recent(Obd.COOLANT, now) ? deg(Obd.COOLANT.value) : null;
        if (id.equals("cabin")) return deg(Extras.cabin);
        if (id.equals("lights")) { int l = Extras.lights(now); return l == Extras.UNKNOWN ? null : new String[]{I18n.t(l == Extras.HEAD ? "Faros" : l == Extras.SMALL ? "Posición" : "Apagadas"), ""}; }
        if (id.equals("dcdc")) return pid(Extras.DCDC, "%.0f");
        if (id.equals("t12")) return pid(Extras.TEMP12, "");
        if (id.equals("outside")) return pid(Extras.AIR, "");
        if (id.equals("inv")) return pid(Extras.MOTOR, "");
        if (id.equals("gen")) return pid(Extras.GEN, "");
        if (id.equals("icool")) return pid(Extras.ICOOL, "");
        if (id.equals("conv")) return pid(Extras.CONV, "");
        if (id.equals("pedal")) return pid(Extras.PEDAL, "%.0f");
        if (id.equals("fl")) return tyre(0);
        if (id.equals("fr")) return tyre(1);
        if (id.equals("rl")) return tyre(2);
        if (id.equals("rr")) return tyre(3);
        if (id.equals("low")) { int i = lowest(); return i < 0 ? null : new String[]{"" + Math.round(Extras.psi[i]), "psi  ·  " + I18n.t(label(new String[]{"fl", "fr", "rl", "rr"}[i]))}; }
        Obd.Sensor s = sensor(id);
        return s == null || !s.has() ? null : new String[]{s.text(), s.dunit()};
    }

    /** No «-0.0». */
    private static double zero(double v) { return Math.abs(v) < .05 ? 0 : v; }
}
