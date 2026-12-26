package com.stradaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Monitor OBD-II en vivo: lee los sensores del auto a través de {@link Elm}, decide cuándo algo está fuera de lo
 * normal y avisa con un tono y por voz, en el idioma de StradaOS. Corre en su propio hilo dentro de
 * {@link ObdService}, así que sigue avisando aunque esté abierta otra app (Waze, música…).
 *
 * Una alerta solo salta si el valor se mantiene fuera de rango un rato (hold), para no gritar por un pico de un
 * segundo. Los umbrales sirven para la mayoría de los motores bencineros; los que dependen del motor caliente
 * o en marcha (mezcla, voltaje de carga) solo se miran en esas condiciones.
 */
public class Obd {

    public interface Listener { void onObd(); }

    static final int OFF = 0, CONNECTING = 1, LIVE = 2, WAITING = 3, ERROR = 4;
    static final int OK = 0, WARN = 1, CRIT = 2;

    /** Un dato del auto: cómo se pide, cómo se lee y cuándo avisar. */
    static class Sensor {
        final String key, label, unit;
        final int pid;            // PID del modo 01; -1 = voltaje leído por el propio escáner (ATRV)
        final boolean fast;       // se lee en cada vuelta (si no, cada 4)
        final float min, max;     // escala de la barra y el gráfico
        float hi1 = Float.NaN, hi2 = Float.NaN, lo1 = Float.NaN, lo2 = Float.NaN, abs1 = Float.NaN, abs2 = Float.NaN;
        int holdS = 3;
        /** El usuario puede apagar la alerta de este dato o cambiar sus umbrales (Ajustes → Alertas a vigilar). */
        boolean enabled = true;
        /** Muestra un decimal aunque la unidad no sea «V» (avance, lambda, correcciones de mezcla). */
        boolean oneDecimal;
        float[] def;
        float value = Float.NaN;
        int level = OK;
        long badSince;
        /** Cuántas lecturas van: la pantalla redibuja la tarjeta solo cuando cambia. */
        volatile long pushes;
        /** Hora (SystemClock.elapsedRealtime) de la última lectura: para no mostrar un dato viejo si el escáner se calla. */
        volatile long at;
        /**
         * Historial largo con la hora de cada lectura, para los gráficos grandes: guarda como mucho una cada 0,6 s
         * (~30 min) aunque el escáner lea más rápido.
         */
        static final int LONG = 3000;
        private final float[] lv = new float[LONG];
        private final long[] lt = new long[LONG];
        private int lHead, lN;
        private long lLast;
        /** Historial corto con todas las lecturas (~4 min con la lectura agrupada), para los gráficos de 15 s y 1 min. */
        static final int SHORT = 1200;
        private final float[] sv = new float[SHORT];
        private final long[] st = new long[SHORT];
        private int sHead, sN;

        Sensor(String key, String label, String unit, int pid, boolean fast, float min, float max) {
            this.key = key; this.label = label; this.unit = unit; this.pid = pid; this.fast = fast; this.min = min; this.max = max;
        }
        Sensor high(float warn, float crit) { hi1 = warn; hi2 = crit; return this; }
        Sensor low(float warn, float crit) { lo1 = warn; lo2 = crit; return this; }
        Sensor abs(float warn, float crit) { abs1 = warn; abs2 = crit; return this; }
        Sensor hold(int s) { holdS = s; return this; }
        Sensor dec() { oneDecimal = true; return this; }

        boolean has() { return !Float.isNaN(value); }

        /** true si este dato puede dar alertas. */
        boolean alerts() { return !Float.isNaN(hi1) || !Float.isNaN(lo1) || !Float.isNaN(abs1); }

        /** Umbrales guardados por el usuario (o los de fábrica). */
        void load(SharedPreferences p) {
            if (def == null) def = new float[]{hi1, hi2, lo1, lo2, abs1, abs2};
            enabled = p.getBoolean("obd_alert_" + key, true);
            hi1 = p.getFloat("obd_thr_" + key + "_hi1", def[0]); hi2 = p.getFloat("obd_thr_" + key + "_hi2", def[1]);
            lo1 = p.getFloat("obd_thr_" + key + "_lo1", def[2]); lo2 = p.getFloat("obd_thr_" + key + "_lo2", def[3]);
            abs1 = p.getFloat("obd_thr_" + key + "_abs1", def[4]); abs2 = p.getFloat("obd_thr_" + key + "_abs2", def[5]);
        }

        void push(float v) {
            value = v;
            at = android.os.SystemClock.elapsedRealtime();
            pushes++;
            long now = System.currentTimeMillis();
            synchronized (this) {
                sv[sHead] = v;
                st[sHead] = now;
                sHead = (sHead + 1) % SHORT;
                if (sN < SHORT) sN++;
                if (now - lLast < 600) return;
                lLast = now;
                lv[lHead] = v;
                lt[lHead] = now;
                lHead = (lHead + 1) % LONG;
                if (lN < LONG) lN++;
            }
        }

        /**
         * Copia las lecturas desde «since» (de la más antigua a la más nueva). Devuelve cuántas copió. Si el historial
         * corto alcanza a cubrir todo el período usa ese (todas las lecturas); si no, el largo.
         */
        synchronized int since(long since, float[] vo, long[] to) {
            // el corto sirve si todavía no se llenó (tiene todo desde la conexión) o si su lectura más vieja ya alcanza
            boolean shortOk = sN > 0 && (sN < SHORT || st[sHead] <= since);
            float[] v = shortOk ? sv : lv;
            long[] t = shortOk ? st : lt;
            int size = shortOk ? SHORT : LONG, head = shortOk ? sHead : lHead, count = shortOk ? sN : lN;
            int n = 0;
            for (int i = 0; i < count; i++) {
                int at = (head - count + i + size) % size;
                if (t[at] < since) continue;
                vo[n] = v[at];
                to[n] = t[at];
                n++;
            }
            return n;
        }

        /** Valor de hace unos «ms» (la primera lectura del historial largo desde ese momento); NaN si no hay. */
        synchronized float ago(long ms, long[] when) {
            long from = System.currentTimeMillis() - ms;
            for (int i = 0; i < lN; i++) {
                int at = (lHead - lN + i + LONG) % LONG;
                if (lt[at] < from) continue;
                when[0] = lt[at];
                return lv[at];
            }
            return Float.NaN;
        }

        synchronized void clearHistory() { lN = 0; lHead = 0; lLast = 0; sN = 0; sHead = 0; }

        /** Nivel del valor actual según los umbrales, sin esperar el hold. */
        int rawLevel() {
            float v = value;
            if (Float.isNaN(v)) return OK;
            if (!Float.isNaN(abs2) && Math.abs(v) >= abs2) return CRIT;
            if (!Float.isNaN(hi2) && v >= hi2) return CRIT;
            if (!Float.isNaN(lo2) && v <= lo2) return CRIT;
            if (!Float.isNaN(abs1) && Math.abs(v) >= abs1) return WARN;
            if (!Float.isNaN(hi1) && v >= hi1) return WARN;
            if (!Float.isNaN(lo1) && v <= lo1) return WARN;
            return OK;
        }

        /** true si es un dato calculado por StradaOS (consumo, consumo por hora, consumo promedio): no se le pide al auto. */
        boolean calc() { return pid <= -2; }

        /** 2.52 (#115): la unidad que se ve (°F, mph, psi, mpg… según Ajustes); el valor se guarda siempre en métricas. */
        String dunit() { return Units.unit(unit); }

        /** Un valor de este dato (en métricas) pasado a la unidad que se ve. */
        float disp(float v) { return Units.to(unit, v); }

        /** Con un decimal (voltaje, consumo, psi, avance…). */
        boolean decimals() { return oneDecimal || "V".equals(unit) || calc() || Units.oneDecimal(unit); }

        String text() { return has() ? fmt(value) : "—"; }

        /** Un valor (en métricas) como se ve, sin la unidad. */
        String fmt(float v) {
            float d = disp(v);
            if (decimals()) return String.format(I18n.num, "%.1f", d);
            if (!Float.isNaN(abs1)) return String.format(I18n.num, "%+.0f", d);
            return I18n.integer(Math.round(d));
        }

        /** «88 °C», «14,1 V», «mph»… o «—» sin dato. */
        String full() { return has() ? text() + (dunit().length() > 0 ? " " + dunit() : "") : "—"; }
    }

    static final Sensor COOLANT = new Sensor("coolant", "Refrigerante", "°C", 0x05, true, 0, 130).high(100, 106).hold(3);
    static final Sensor VOLT = new Sensor("volt", "Batería", "V", -1, true, 10, 16).low(12.6f, 11.8f).high(15.2f, 15.8f).hold(15);
    static final Sensor RPM = new Sensor("rpm", "RPM", "rpm", 0x0C, true, 0, 7000).high(5200, 6000).hold(2);
    static final Sensor SPEED = new Sensor("speed", "Velocidad", "km/h", 0x0D, true, 0, 200);
    static final Sensor LOAD = new Sensor("load", "Carga del motor", "%", 0x04, true, 0, 100).high(92, 101).hold(20);
    static final Sensor THROTTLE = new Sensor("throttle", "Acelerador", "%", 0x11, true, 0, 100);
    static final Sensor INTAKE = new Sensor("intake", "Aire de admisión", "°C", 0x0F, false, -20, 90).high(60, 75).hold(20);
    static final Sensor FUEL = new Sensor("fuel", "Combustible", "%", 0x2F, false, 0, 100).low(15, 8).hold(30);
    static final Sensor STFT = new Sensor("stft", "Mezcla corta", "%", 0x06, false, -30, 30).abs(15, 25).hold(30);
    static final Sensor LTFT = new Sensor("ltft", "Mezcla larga", "%", 0x07, false, -30, 30).abs(10, 20).hold(60);
    static final Sensor MAF = new Sensor("maf", "Flujo de aire", "g/s", 0x10, false, 0, 150);
    /** Presión absoluta del múltiple: la usan los motores sin MAF, como muchos Kia/Hyundai 2.4. */
    static final Sensor MAP = new Sensor("map", "Presión del múltiple", "kPa", 0x0B, true, 0, 255);
    /** Consumo que entrega el propio auto (PID 5E), si lo tiene. */
    static final Sensor FUEL_RATE = new Sensor("fuel_rate", "Consumo del motor", "L/h", 0x5E, false, 0, 40);
    static final Sensor OILT = new Sensor("oilt", "Aceite del motor", "°C", 0x5C, false, 0, 150).high(125, 135).hold(10);
    static final Sensor AMBIENT = new Sensor("ambient", "Temperatura exterior", "°C", 0x46, false, -20, 50);
    // Los demás datos estándar que entrega el Sorento 2010 (y muchos otros autos). No son tan urgentes como los de
    // arriba, así que se leen cada 4 vueltas: sirven para «Todos los datos», el panel y los gráficos.
    static final Sensor TIMING = new Sensor("timing", "Avance del encendido", "°", 0x0E, false, -20, 60).dec();
    static final Sensor O2_1 = new Sensor("o2_1", "Sonda O2 banco 1", "V", 0x14, false, 0, 1.2f);
    static final Sensor O2_2 = new Sensor("o2_2", "Sonda O2 banco 1 sensor 2", "V", 0x15, false, 0, 1.2f);
    static final Sensor RUN_TIME = new Sensor("run_time", "Tiempo de marcha", "s", 0x1F, false, 0, 86400);
    static final Sensor MIL_DIST = new Sensor("mil_dist", "Distancia con la luz del motor", "km", 0x21, false, 0, 100000);
    static final Sensor EGR = new Sensor("egr", "EGR comandada", "%", 0x2E, false, 0, 100);
    static final Sensor WARMUPS = new Sensor("warmups", "Arranques desde borrar códigos", "", 0x30, false, 0, 255);
    static final Sensor CLEAR_DIST = new Sensor("clear_dist", "Distancia desde borrar códigos", "km", 0x31, false, 0, 100000);
    static final Sensor BARO = new Sensor("baro", "Presión barométrica", "kPa", 0x33, false, 0, 120);
    static final Sensor CAT1 = new Sensor("cat1", "Catalizador banco 1", "°C", 0x3C, false, -40, 1000);
    static final Sensor CAT2 = new Sensor("cat2", "Catalizador banco 1 sensor 2", "°C", 0x3E, false, -40, 1000);
    static final Sensor ABS_LOAD = new Sensor("abs_load", "Carga absoluta", "%", 0x43, false, 0, 100);
    static final Sensor LAMBDA = new Sensor("lambda", "Mezcla comandada", "λ", 0x44, false, 0.5f, 1.5f).dec();
    static final Sensor THROTTLE_REL = new Sensor("throttle_rel", "Acelerador relativo", "%", 0x45, false, 0, 100);
    static final Sensor THROTTLE_B = new Sensor("throttle_b", "Acelerador B", "%", 0x47, false, 0, 100);
    static final Sensor PEDAL_D = new Sensor("pedal_d", "Pedal D", "%", 0x49, false, 0, 100);
    static final Sensor PEDAL_E = new Sensor("pedal_e", "Pedal E", "%", 0x4A, false, 0, 100);
    static final Sensor THROTTLE_CMD = new Sensor("throttle_cmd", "Acelerador comandado", "%", 0x4C, false, 0, 100);
    static final Sensor MIL_TIME = new Sensor("mil_time", "Tiempo con la luz del motor", "min", 0x4D, false, 0, 100000);
    static final Sensor CLEAR_TIME = new Sensor("clear_time", "Tiempo desde borrar códigos", "min", 0x4E, false, 0, 100000);
    static final Sensor O2_TRIM_1 = new Sensor("o2_trim_1", "Mezcla O2 banco 1", "%", 0x55, false, -100, 100).dec();
    static final Sensor O2_TRIM_2 = new Sensor("o2_trim_2", "Mezcla O2 banco 1 sensor 2", "%", 0x56, false, -100, 100).dec();
    /** Calculado con el MAF, el PID 5E o el MAP y la velocidad (bencina, mezcla 14,7:1): no lo entrega el auto. */
    static final Sensor CONSUMPTION = new Sensor("consumption", "Consumo", "L/100 km", -2, true, 0, 30);
    /** Calculado en litros por hora; también se usa para el combustible del viaje. */
    static final Sensor FUEL_H = new Sensor("fuel_h", "Consumo por hora", "L/h", -3, true, 0, 40);
    /**
     * Odómetro del auto (PID A6, #52). Pocos autos lo entregan (sobre todo desde 2019); si lo hace, StradaOS usa ese
     * kilometraje exacto para los mantenimientos. Cambia despacio: se lee cada ~15 s.
     */
    static final Sensor ODO = new Sensor("odo", "Odómetro", "km", 0xA6, false, 0, 2000000);
    /**
     * 2.52 (#105): consumo promedio del viaje, calculado con el consumo por hora y la distancia del escáner. El viaje
     * empieza de nuevo si el auto estuvo apagado (sin datos) más de {@link #TRIP_GAP_MS}, o a mano desde Ajustes.
     */
    static final Sensor AVG = new Sensor("avg_cons", "Consumo promedio", "L/100 km", -4, true, 0, 30);
    /** Toyota hybrid (see {@link Hybrid}): battery power (+ out, - in), drive motor power (- when braking) and charge. */
    static final Sensor HV_KW = new Sensor("hv_kw", "Potencia de la batería híbrida", "kW", -5, true, -60, 60);
    static final Sensor HV_MOTOR = new Sensor("hv_motor", "Potencia del motor eléctrico", "kW", -5, true, -60, 60);
    static final Sensor HV_SOC = new Sensor("hv_soc", "Carga de la batería híbrida", "%", -5, true, 0, 100);
    static final Sensor[] ALL = {COOLANT, VOLT, RPM, SPEED, LOAD, THROTTLE, INTAKE, FUEL, STFT, LTFT, MAF, MAP, CONSUMPTION, FUEL_H, AVG, OILT, AMBIENT, FUEL_RATE,
        TIMING, O2_1, O2_2, RUN_TIME, MIL_DIST, EGR, WARMUPS, CLEAR_DIST, BARO, CAT1, CAT2, ABS_LOAD, LAMBDA, THROTTLE_REL, THROTTLE_B, PEDAL_D, PEDAL_E,
        THROTTLE_CMD, MIL_TIME, CLEAR_TIME, O2_TRIM_1, O2_TRIM_2, ODO, HV_KW, HV_MOTOR, HV_SOC};

    /** Todos los demás datos estándar que el auto entrega (PID → bytes), leídos de a poco para no frenar las alertas. */
    static final java.util.TreeMap<Integer, byte[]> extra = new java.util.TreeMap<Integer, byte[]>();
    /** Respuesta del PID 01 (luz del motor y monitores de emisiones). */
    static volatile byte[] status01;
    /** Datos guardados por el computador en el momento en que se registró el código (modo 02, «freeze frame»). */
    static volatile java.util.LinkedHashMap<Integer, byte[]> freeze;
    static volatile String freezeCode;
    static volatile boolean freezeDone;
    private static volatile boolean freezeRequested;

    /** Lee los umbrales y alertas que eligió el usuario. */
    static void reloadPrefs(Context c) {
        SharedPreferences p = prefs(c);
        for (Sensor s : ALL) s.load(p);
        Units.load(p);
        Hybrid.loadGauge(p.getString("hv_gauge", ""));
        Extras.auto = p.getBoolean("hv_auto_lights", true);
        MyCards.load(p.getString("my_cards", MyCards.DEFAULT));
    }

    /** Alerta activa o reciente, para la lista de la pantalla. */
    /**
     * Una alerta. Se guarda en español y se traduce al mostrarla: si el usuario cambia de idioma, las alertas que
     * ya estaban salen en el idioma nuevo (antes quedaban en el idioma en que se crearon).
     */
    static class Alert {
        String key, titleEs, adviceEs;
        String label;                 // nombre del sensor cuando el título es «nombre: valor» (límites a medida)
        String code;                  // códigos de falla: el texto sale de la tabla, en el idioma de ahora
        boolean pending;
        int level;
        long at;

        String title() {
            if (code != null) return I18n.t((pending ? "Código pendiente " : "Código de falla ") + code);
            if (label != null && titleEs.startsWith(label + ": ")) return I18n.t(label) + titleEs.substring(label.length());
            return I18n.t(titleEs);
        }

        String advice() {
            if (code != null && app != null) {
                DtcInfo.Entry e = DtcInfo.get(app, code);
                return e.es != null ? e.es + " " + e.advice : e.en != null ? e.en : "";
            }
            return I18n.t(adviceEs);
        }
    }

    // ── estado (lo lee la pantalla) ──
    static volatile int status = OFF;
    static volatile String statusMsg = "";
    static volatile String adapterInfo = "", vin;
    static volatile boolean mil;
    static volatile List<String> dtcs = new ArrayList<String>(), pending = new ArrayList<String>();
    static final List<Alert> alerts = new ArrayList<Alert>();
    static volatile long lastDtcCheck;
    static final List<String> LOG = new ArrayList<String>();

    private static final List<Listener> listeners = new ArrayList<Listener>();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile Thread thread;
    private static volatile boolean running, clearRequested, scanRequested;
    /** Último informe de «Escanear todo» y dónde se guardó. */
    static volatile String report, reportPath;
    static volatile boolean scanning;
    private static Elm elm;
    private static TextToSpeech tts;
    private static boolean ttsReady;
    private static java.util.Locale ttsLoc;
    private static ToneGenerator tone;
    private static final HashMap<String, Long> lastSaid = new HashMap<String, Long>();
    private static Context app;
    /** Contexto de la app para Elm (cable USB, 2.31). */
    static Context ctx() { return app; }

    static void addListener(Listener l) { synchronized (listeners) { if (!listeners.contains(l)) listeners.add(l); } }
    static void removeListener(Listener l) { synchronized (listeners) { listeners.remove(l); } }

    /** Hay un aviso a la pantalla esperando: con la lectura agrupada (~5 vueltas por segundo) no se encolan de más. */
    private static final java.util.concurrent.atomic.AtomicBoolean posted = new java.util.concurrent.atomic.AtomicBoolean();

    private static void changed() {
        if (!posted.compareAndSet(false, true)) return;     // ya va uno en camino: leerá los valores más nuevos
        ui.post(new Runnable() { public void run() {
            posted.set(false);
            List<Listener> copy;
            synchronized (listeners) { copy = new ArrayList<Listener>(listeners); }
            for (Listener l : copy) try { l.onObd(); } catch (Throwable ignored) { }
        }});
    }

    static void log(String m) {
        try { android.util.Log.i("StradaOBD", m); } catch (Throwable ignored) { }
        synchronized (LOG) {
            LOG.add(new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date()) + " " + m);
            while (LOG.size() > 40) LOG.remove(0);
            // kept on disk too: a cut during a drive can be read later (Settings → Connection log)
            if (app != null && !isDemo(prefs(app).getString("obd_addr", "demo"))) try {
                java.io.File f = logFile(app);
                if (f.length() > 200000) f.renameTo(new java.io.File(f.getPath() + ".old"));
                java.io.FileWriter w = new java.io.FileWriter(f, true);
                try { w.write(new java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new java.util.Date()) + " " + m.replace('\n', ' ') + "\n"); } finally { w.close(); }
            } catch (Throwable ignored) { }
        }
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("launcher", Context.MODE_PRIVATE); }

    static boolean running() { return running; }

    static java.io.File logFile(Context c) {
        java.io.File dir = c.getExternalFilesDir("obd");
        return new java.io.File(dir != null ? dir : c.getFilesDir(), "connection.log");
    }

    /** Simulated cars: «demo» and «demo-prius». */
    static boolean isDemo(String addr) { return addr.startsWith("demo"); }

    // ── 2.54: reconectar solo ──
    // Antes el monitor se encendía una sola vez, al abrir StradaOS. Si la pantalla dormía y despertaba, si la radio
    // cerraba el servicio o si la conexión Bluetooth se quedaba colgada, había que entrar al menú y tocar «Reconectar».
    // Main llama a nudge() al volver, al encenderse la pantalla, al encenderse el Bluetooth y cada minuto.

    /** Número del ciclo actual: cada arranque usa uno nuevo y el ciclo anterior se apaga solo al ver que ya no es el suyo. */
    private static volatile int gen;
    /** Última señal de vida del ciclo (elapsedRealtime): cada consulta, cada vuelta y cada intento de conexión. */
    private static volatile long beat;
    /** La misma señal en uptimeMillis, que no corre con la pantalla en reposo: un reposo largo no parece un ciclo colgado. */
    private static volatile long beatUp;
    /** Sin señales de vida por este tiempo, el ciclo está colgado. Ningún paso normal pasa de 30 s sin darlas. */
    static final long STUCK_MS = 45000;
    /** Límite de un intento de conexión Bluetooth: BluetoothSocket.connect() no trae uno y a veces no vuelve nunca. */
    static final long BT_LIMIT_MS = 20000;
    private static final Object WAIT = new Object();
    private static boolean waiting, woken;
    private static long waitFrom, wokenAt;
    /** Ciclos vivos, contando los colgados: con más de {@link #MAX_LOOPS} no se abren más (no se llena la memoria de hilos). */
    private static final java.util.concurrent.atomic.AtomicInteger loops = new java.util.concurrent.atomic.AtomicInteger();
    private static final int MAX_LOOPS = 4;
    private static Handler aux;

    private static boolean alive(int g) { return running && g == gen; }

    /** El ciclo actual sigue trabajando (los colgados de antes no cuentan). */
    static void beat() { if (Thread.currentThread() == thread) beatNow(); }

    private static void beatNow() {
        beat = android.os.SystemClock.elapsedRealtime();
        beatUp = android.os.SystemClock.uptimeMillis();
    }

    /** Reloj de los límites de tiempo. Lo que pueda tardar va en {@link #aside}. */
    static synchronized Handler aux() {
        if (aux == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("StradaOBDAux");
            t.setDaemon(true);
            t.start();
            aux = new Handler(t.getLooper());
        }
        return aux;
    }

    /** Algo que puede tardar o no volver nunca (cerrar un Bluetooth colgado), en su propio hilo. */
    static void aside(Runnable r) {
        Thread t = new Thread(null, r, "StradaOBDCierre", 256 * 1024);
        t.setDaemon(true);
        t.start();
    }

    /** Se cumple cuando la conexión anterior terminó de cerrarse: el ciclo nuevo la espera antes de conectar otra vez. */
    private static volatile java.util.concurrent.CountDownLatch closing;

    /** Cierra la conexión sin hacer esperar a la pantalla (cerrar un Bluetooth colgado la trababa). */
    private static void closeLater(final Elm e) {
        if (e == null) return;
        final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        closing = l;
        aside(new Runnable() { public void run() { try { e.close(); } finally { l.countDown(); } } });
    }

    /**
     * Revisa que el monitor encendido siga vivo: si está colgado lo reinicia y, con «wake», si estaba esperando para
     * volver a intentar, lo intenta ya. No hace nada si está leyendo bien o en medio de una conexión.
     */
    static synchronized void nudge(String why, boolean wake) {
        if (!running) return;
        long now = android.os.SystemClock.elapsedRealtime();
        // con «wake» también cuenta el reposo: al despertar después de un rato la conexión vieja ya no sirve, y así no hay
        // que esperar a que falle
        if (android.os.SystemClock.uptimeMillis() - beatUp > STUCK_MS || (wake && now - beat > STUCK_MS)) {
            if (loops.get() >= MAX_LOOPS) { log("conexión colgada (" + why + "): ya hay " + loops.get() + " intentos sin cerrar"); beatNow(); return; }
            log("sin señales del escáner hace " + (now - beat) / 1000 + " s: se reinicia (" + why + ")");
            Thread old = thread;
            gen++;                   // primero deja de ser el ciclo actual: que no anuncie «se perdió la conexión» al cerrarlo
            closeLater(elm);
            launch();
            if (old != null) old.interrupt();
            return;
        }
        if (!wake) return;
        synchronized (WAIT) {
            // como mucho una vez cada 10 s: conectar con el escáner también produce el aviso «Bluetooth conectado»
            if (!waiting || now - waitFrom < 1500 || (wokenAt > 0 && now - wokenAt < 10000)) return;
            wokenAt = now;
            woken = true;
            WAIT.notifyAll();
        }
        log("se intenta ya (" + why + ")");
    }

    /**
     * Se cuida solo mientras está encendido, aunque solo quede vivo el servicio (StradaOS cerrada): antes de esto una
     * conexión colgada esperaba a la revisión de cada minuto de Main (hasta 105 s en total).
     */
    private static final Runnable watch = new Runnable() { public void run() {
        if (!running) return;
        nudge("vigilancia", false);
        ui.postDelayed(this, 15000);
    } };

    /** Espera antes del siguiente intento; true si la cortó nudge(). */
    private static boolean pause(long ms) {
        synchronized (WAIT) {
            waiting = true;
            woken = false;
            waitFrom = android.os.SystemClock.elapsedRealtime();
            try {
                long left;
                while (!woken && (left = ms - (android.os.SystemClock.elapsedRealtime() - waitFrom)) > 0) WAIT.wait(left);
            } catch (InterruptedException ignored) { }
            waiting = false;
            return woken;
        }
    }

    /** Pone a andar un ciclo nuevo. Se llama con el candado de la clase. */
    private static void launch() {
        final int g = ++gen;
        beatNow();
        // 2.41: pila propia de 512 KB. En Android 4.x los hilos nacen con una pila muy chica y la regresión en 4.2 vio
        // una vez «double-overflow of stack» en este hilo al volver a la demo (cierre de la app); no cambia nada más.
        thread = new Thread(null, new Runnable() { public void run() {
            loops.incrementAndGet();
            try { loop(g); } finally { loops.decrementAndGet(); }
        } }, "StradaOBD", 512 * 1024);
        thread.start();
    }

    // Solo para la regresión (StradaOS Prueba): el próximo intento de conexión se queda colgado, como un Bluetooth trabado.
    static volatile boolean testHang;
    static void testBeat(long ms) { beatNow(); beat -= ms; beatUp -= ms; }

    static synchronized void start(Context c) {
        if (running) return;
        app = c.getApplicationContext();
        running = true;
        for (Sensor s : ALL) { s.value = Float.NaN; s.level = OK; s.clearHistory(); s.badSince = 0; }
        synchronized (alerts) { alerts.clear(); }
        dtcs = new ArrayList<String>(); pending = new ArrayList<String>(); mil = false; vin = null; dtcOkAt = 0; Ecus.clear(); ecusRequested = false; Ecus.scanning = false;
        synchronized (extra) { extra.clear(); }
        status01 = null; freeze = null; freezeCode = null; freezeDone = false;
        Hybrid.clear();
        reloadPrefs(app);
        tripLoad();
        initVoice();
        wasLive = false;
        lostAt = 0;
        drops = 0;
        launch();
        ui.removeCallbacks(watch);
        ui.postDelayed(watch, 15000);
    }

    static synchronized void stop() {
        running = false;
        ui.removeCallbacks(watch);
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (Throwable ignored) { }
        wakeAt = 0;
        if (android.os.Build.VERSION.SDK_INT >= 21 && app != null) try { WifiNet.release(app); } catch (Throwable ignored) { }
        if (thread != null) thread.interrupt();
        thread = null;
        closeLater(elm);
        status = OFF;
        statusMsg = "";
        changed();
    }

    /** Pide el «freeze frame» (datos al momento del código); llega en la siguiente vuelta. */
    static void requestFreeze() { freezeDone = false; freezeRequested = true; }

    private static void readFreeze() throws java.io.IOException {
        java.util.LinkedHashMap<Integer, byte[]> f = new java.util.LinkedHashMap<Integer, byte[]>();
        String code = null;
        byte[] d = elm.freeze(0x02);
        if (d != null && d.length >= 2 && (d[0] != 0 || d[1] != 0)) {
            int v = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
            code = "PCBU".charAt(v >> 14) + String.format(Locale.US, "%04X", v & 0x3FFF);
            for (int pid : new int[]{0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x1F, 0x2F, 0x42, 0x46}) {
                byte[] b = elm.freeze(pid);
                if (b != null && b.length > 0) f.put(pid, b);
            }
        }
        freezeCode = code;
        freeze = f;
        freezeDone = true;
        log(code != null ? "freeze frame de " + code + ": " + f.size() + " datos" : "el auto no guardó freeze frame");
    }

    /** Escanear todo lo que entrega el auto: lo hace el hilo en la siguiente vuelta (pausa las alertas mientras tanto). */
    static void requestScan() { scanRequested = true; }

    private static void doScan() {
        scanning = true;
        String before = statusMsg;
        try {
            report = Scan.run(elm, new Scan.Progress() { public void on(String step) {
                statusMsg = "Escaneando: " + step;          // se traduce al mostrarlo (patrón «Escaneando: {}»)
                changed();
            }});
            reportPath = saveReport(report);
            log("escaneo terminado" + (reportPath != null ? ": " + reportPath : ""));
            say("scan", OK, I18n.t("Escaneo terminado."));
        } catch (Throwable t) {
            report = I18n.t("El escaneo se cortó") + ": " + t.getMessage();
            reportPath = null;
            log("escaneo cortado: " + t);
        } finally {
            scanning = false;
            statusMsg = before;
            changed();
        }
    }

    /** Guarda el informe en Android/data/…/files/obd (se puede sacar por USB o adb). */
    private static String saveReport(String text) {
        try {
            java.io.File dir = app.getExternalFilesDir("obd");
            if (dir == null) dir = new java.io.File(app.getFilesDir(), "obd");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "informe-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new java.util.Date()) + ".txt");
            java.io.OutputStream o = new java.io.FileOutputStream(f);
            o.write(text.getBytes("UTF-8"));
            o.close();
            return f.getAbsolutePath();
        } catch (Throwable t) { return null; }
    }

    /** Borrar los códigos guardados: lo hace el hilo en la siguiente vuelta. */
    static void requestClear() { clearRequested = true; }

    /** Ya se avisó «Escáner conectado» (queda fuera del ciclo: un reinicio por conexión colgada no repite el aviso). */
    private static volatile boolean wasLive;
    private static long lostAt;
    /** Times the connection was cut since the monitor started, and when the last one was. */
    static volatile int drops;
    static volatile long lastDrop;

    /** The scanner is connected but the car does not answer (see {@link Elm}); «n» = tries. */
    static void waitingCar(int n) {
        if (Thread.currentThread() != thread) return;
        if (status != WAITING) { status = WAITING; statusMsg = "Esperando al auto (¿contacto apagado?)"; }
        if (n == 5 && Hybrid.kmh == 0) endTrip();
        changed();
    }

    private static android.os.PowerManager.WakeLock wake;
    private static long wakeAt;

    /** With the car on, the processor does not sleep when the screen goes off: it would cut a reply in half. Ends by itself 3 min after the last reading. */
    private static void keepAwake() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - wakeAt < 60000 && wakeAt > 0) return;
        wakeAt = now;
        try {
            if (wake == null) {
                wake = ((android.os.PowerManager) app.getSystemService(Context.POWER_SERVICE)).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "strada:obd");
                wake.setReferenceCounted(false);
            }
            wake.acquire(180000);
        } catch (Throwable ignored) { }
    }

    /**
     * 2.56 (#158): el motivo del corte en palabras. Los mensajes nuestros ya vienen en español (se traducen al mostrarlos);
     * los de Android y Java vienen en inglés y largos («Attempt to invoke virtual method…», «read failed, socket might
     * closed…») y salían cortados en la pantalla. El original queda en el registro del escáner.
     */
    static String friendly(Throwable t, String addr) {
        String m = t.getMessage();
        boolean io = t instanceof java.io.IOException;
        if (io && m != null && ours(m)) return m;
        if (addr != null && addr.startsWith("usb:")) return "Se cortó la conexión con el cable USB";
        if (addr != null && addr.startsWith("bt:")) return "El escáner no contesta: revisa que esté encendido y cerca";
        if (addr != null && addr.startsWith("tcp:")) return "No se pudo conectar con el escáner: revisa que la pantalla esté en su red Wi-Fi";
        return "Se cortó la conexión con el escáner";
    }

    /** ¿Es un mensaje de StradaOS? (los del sistema no llevan estas palabras en español) */
    private static boolean ours(String m) {
        for (String k : new String[]{"escáner", "cable USB", "Bluetooth está", "Este equipo", "Sin conexión", "No se pudo", "Dirección no válida", "Interrumpido"})
            if (m.contains(k)) return true;
        return false;
    }

    private static void loop(int g) {
        String addr = prefs(app).getString("obd_addr", "demo");
        int fails = 0, resetFails = 0, quickDrops = 0;
        java.util.concurrent.CountDownLatch before = closing;
        if (before != null) try { before.await(3, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        long liveAt = 0;
        // 2.52 (#137): con un escáner Wi-Fi se le pide a Android que no suelte su red (no tiene internet)
        if (addr.startsWith("tcp:") && android.os.Build.VERSION.SDK_INT >= 21) try { WifiNet.hold(app); } catch (Throwable ignored) { }
        while (alive(g)) {
            beat();
            status = CONNECTING;
            statusMsg = "Conectando con el escáner…";
            changed();
            final Elm elm = new Elm();      // el de este ciclo: uno viejo no debe cerrar el del nuevo
            Obd.elm = elm;
            elm.protocol(prefs(app).getString("obd_protocol", "auto"));
            elm.hybridCar = addr.equals(prefs(app).getString("hv_car", ""));
            elm.noReset = addr.equals(prefs(app).getString("obd_noreset", ""));
            try {
                elm.open(addr);
                if (!alive(g)) break;       // se conectó tarde: ya hay otro ciclo
                adapterInfo = elm.version + " · " + elm.protocol;
                log("conectado: " + adapterInfo);
                addrNow = addr;
                Hybrid.clear();
                Hybrid.active = elm.hybrid;
                if (!isDemo(addr) && elm.hybrid != elm.hybridCar) prefs(app).edit().putString("hv_car", elm.hybrid ? addr : "").apply();
                if (elm.hybrid) log("híbrido Toyota: datos de la batería disponibles");
                groupFails = 0;
                groupTimeouts = 0;
                // lectura agrupada: apagada a mano (Avanzado) o recordada como no entendida por este escáner (#77)
                if (elm.multi && !prefs(app).getBoolean("obd_multi", true)) {
                    elm.multi = false;
                    log("lectura de a un dato (elegida en Avanzado)");
                } else if (elm.multi && addr.equals(prefs(app).getString("obd_multi_bad", ""))) {
                    elm.multi = false;
                    log("lectura de a un dato: este escáner no entiende varios datos por consulta");
                }
                status = LIVE;
                statusMsg = "Conectado";
                fails = 0;
                resetFails = 0;
                lostAt = 0;
                if (!wasLive) say("obd", OK, I18n.t("Escáner conectado. Vigilando el motor."));
                wasLive = true;
                liveAt = android.os.SystemClock.elapsedRealtime();
                changed();
                try { vin = elm.vin(); } catch (Throwable ignored) { }
                poll(g);
            } catch (Throwable t) {
                if (!alive(g)) break;
                log("error: " + t.getMessage() + (elm.step.length() > 0 ? " (paso: " + elm.step + ")" : ""));
                fails++;
                // 2.52 (#137): escáneres que se cortan siempre en el mismo punto. Se recuerda para este escáner y la
                // próxima conexión lo evita (antes se conectaba y se desconectaba sin parar):
                // 1) se cortó en una consulta de varios datos antes de 90 s de conectado → de ahí en adelante, de a un dato
                // 2) se cortó dos veces en menos de 90 s de lectura agrupada → lo mismo
                // 3) se cortó dos veces seguidas en el reinicio ATZ → se conecta sin reiniciarlo (ATD)
                // (un corte después de un buen rato, como al desenchufar el escáner, no cuenta)
                boolean quick = liveAt > 0 && android.os.SystemClock.elapsedRealtime() - liveAt < 90000;
                if (elm.multi && quick && !isDemo(addr) && (elm.groupDied || ++quickDrops >= 2)) {
                    prefs(app).edit().putString("obd_multi_bad", addr).apply();
                    log("el escáner se corta con varios datos por consulta: se leerán de a uno (queda recordado)");
                    quickDrops = 0;
                }
                if (!wasLive && "ATZ".equals(elm.step) && !elm.noReset && ++resetFails >= 2) {
                    prefs(app).edit().putString("obd_noreset", addr).apply();
                    log("el escáner se corta al reiniciarlo (ATZ): se conectará sin reiniciarlo (queda recordado)");
                }
                liveAt = 0;
                status = wasLive ? ERROR : fails > 1 ? ERROR : CONNECTING;
                statusMsg = friendly(t, addr);
                long gone = android.os.SystemClock.elapsedRealtime();
                if (wasLive && lostAt == 0) {
                    lostAt = gone;
                    if (!isDemo(addr)) { drops++; lastDrop = System.currentTimeMillis(); }
                }
                // a short cut is not announced: it usually comes back at the first try
                if (wasLive && gone - lostAt > 20000) {
                    say("lost", WARN, I18n.t("Se perdió la conexión con el escáner."));
                    wasLive = false;
                }
                changed();
            } finally {
                elm.close();
            }
            if (!alive(g)) break;
            beat();
            if (pause(fails > 6 ? 15000 : fails <= 1 ? 1500 : 5000)) fails = Math.min(fails, 1);   // avisaron que algo cambió: otra vez cada 5 s
        }
    }

    private static void poll(int g) throws java.io.IOException {
        int round = 0, empty = 0;
        lastDtcCheck = 0;
        stopEcus();
        while (alive(g)) {
            beat();
            long t0 = System.currentTimeMillis();
            if (scanRequested) { scanRequested = false; doScan(); }
            if (freezeRequested) { freezeRequested = false; readFreeze(); }
            int got = 0;
            boolean grouped = elm.multi;
            if (elm.hybrid) got = readHybrid(round);
            else if (grouped) got = readGrouped(round);
            else for (Sensor s : ALL) {
                if (!s.fast && round % 4 != 0) continue;
                if (s == ODO && round % 20 != 0) continue;
                Float v = read(s);
                if (v != null) { s.push(v); got++; }
            }
            // consumo: el dato del auto (PID 5E), el MAF o, en los Kia/Hyundai sin MAF, la presión del múltiple
            // (en un híbrido el MAF se lee cada varios segundos y el motor se apaga solo: el cálculo saldría mal)
            float lph = elm.hybrid ? Float.NaN : fuelRateLph();
            if (!Float.isNaN(lph)) {
                FUEL_H.push(lph);
                if (SPEED.has() && SPEED.value > 3)
                    CONSUMPTION.push(Math.min(99, lph / SPEED.value * 100f));
                tripFuel(lph);
            }
            // de a dos por vuelta, el resto de los datos que el auto entrega (para «Todos los datos»); con la lectura
            // agrupada, de a seis una de cada cuatro vueltas
            if (elm.hybrid) { }
            else if (!grouped) readExtra(round);
            else if (round % 4 == 0) readExtraGrouped();
            trackDistance();
            tripUpdate();
            round++;
            if (got <= 1) {                       // solo responde el voltaje: contacto apagado
                if (++empty == 3) { stopEcus(); status = WAITING; statusMsg = "Esperando al auto (¿contacto apagado?)"; changed(); }
                // off = no answer for a while and it was standing still (otherwise it is only the scanner)
                if (elm.hybrid && empty == 5 && Hybrid.kmh == 0) { endTrip(); changed(); }
                // with the car off for over a minute it is asked less often, to let it sleep
                sleep(elm.hybrid && empty > 30 ? 10000 : 2000);
                continue;
            }
            if (empty >= 3) { status = LIVE; statusMsg = "Conectado"; }
            empty = 0;
            keepAwake();
            evaluate();
            if (clearRequested) {
                clearRequested = false;
                boolean ok = elm.clear();
                log(ok ? "códigos borrados" : "no se pudieron borrar los códigos");
                say("clear", OK, I18n.t(ok ? "Códigos borrados." : "El auto no aceptó borrar los códigos."));
                lastDtcCheck = 0;
            }
            if (System.currentTimeMillis() - lastDtcCheck > (elm.hybrid ? 300000 : 30000)) checkDtcs();
            if (elm.hybrid) stepEcus();
            changed();
            sleep(Math.max(grouped ? 20 : 50, (grouped ? GROUPED_ROUND_MS : 700) - (System.currentTimeMillis() - t0)));
        }
    }

    // ── distancia recorrida con la velocidad del escáner (#52) ──
    private static long distAt;
    private static float distV;
    private static double distPending;
    private static final Object DIST = new Object();

    /**
     * 2.47.2 (#120): hasta cuántos ms entre dos lecturas de velocidad se siguen sumando con el escáner. Antes eran 3 s y
     * con escáneres lentos (lectura de a un dato, la vuelta larga cada 4, la revisión de códigos cada 30 s) se perdían
     * tramos enteros: el kilometraje quedaba corto. Main.obdDistOn() usa el mismo plazo, así que pasado este tiempo
     * sin velocidad la distancia la vuelve a poner el GPS (sin contar dos veces).
     */
    static final long DIST_GAP_MS = 15000;

    /**
     * Suma lo recorrido entre dos lecturas de velocidad (promedio de las dos por el tiempo). Si pasó más de
     * {@link #DIST_GAP_MS} (escáner callado, reconexión) solo se cuentan esos primeros segundos a la última velocidad:
     * desde ahí el tramo lo suma el GPS. La pantalla se lo lleva con {@link #takeDistance()}.
     */
    private static void trackDistance() {
        long at = SPEED.at;
        if (at == 0 || at == distAt) return;
        float v = SPEED.value;
        if (distAt != 0) {
            float dt = (at - distAt) / 1000f, max = DIST_GAP_MS / 1000f;
            if (dt > 0 && v >= 0 && v < 300 && distV >= 0 && distV < 300) synchronized (DIST) {
                double m = dt <= max ? (distV + v) / 2f * dt / 3.6f : distV * max / 3.6f;
                distPending += m;
                synchronized (TRIP) { tripTouch(); tripKm += m / 1000.0; }
            }
        }
        distAt = at;
        distV = v;
    }

    // ── 2.52 (#105): consumo promedio del viaje ──
    /** Sin datos del auto más de este tiempo (auto apagado), el viaje siguiente empieza de cero. */
    static final long TRIP_GAP_MS = 30 * 60000L;
    private static final Object TRIP = new Object();
    private static double tripL, tripKm;
    private static long tripFuelAt, tripLast, tripSaved;

    /** El viaje que iba (si el auto se apagó hace menos de {@link #TRIP_GAP_MS}, sigue; si no, empieza de cero). */
    private static void tripLoad() {
        synchronized (TRIP) {
            SharedPreferences p = prefs(app);
            long t = p.getLong("obd_trip_t", 0), now = System.currentTimeMillis();
            boolean keep = t > 0 && now - t >= 0 && now - t < TRIP_GAP_MS;
            tripL = keep ? p.getFloat("obd_trip_l", 0) : 0;
            tripKm = keep ? p.getFloat("obd_trip_km", 0) : 0;
            tripLast = keep ? t : 0;
            Hybrid.outWh = keep ? p.getFloat("obd_trip_hvout", 0) : 0;
            Hybrid.inWh = keep ? p.getFloat("obd_trip_hvin", 0) : 0;
            Hybrid.oldAh = p.getFloat("hv_cap_ah", Float.NaN); Hybrid.oldSpan = p.getFloat("hv_cap_span", 0);
            capAsked = fuelAsked = tyresAsked = refuelsAsked = lightsAsked = plugAsked = 0;
            tyreFails = lightFails = 0;
            Extras.clear();
            Trip.ecoWh = p.getFloat("hv_eco_wh", 750); Trip.ecoKm = p.getFloat("hv_eco_km", 5);
            Trip open = Trip.cur != null || isDemo(p.getString("obd_addr", "")) ? null : Trip.parse(p.getString("hv_trip", ""));
            if (open != null && now - open.end < Trip.LOST_MS) Trip.cur = open;
            else if (open != null && open.km >= Trip.MIN_KM) {
                try { Trip.save(tripsFile(app), open); } catch (java.io.IOException ignored) { }
                p.edit().remove("hv_trip").apply();
            }
            tripFuelAt = 0;
            tripSaved = android.os.SystemClock.elapsedRealtime();
        }
    }

    /** Llegó un dato del viaje: si el auto estuvo apagado mucho rato, el viaje empieza de nuevo. Dentro de TRIP. */
    private static void tripTouch() {
        long now = System.currentTimeMillis();
        if (tripLast > 0 && (now - tripLast > TRIP_GAP_MS || now < tripLast)) {
            tripL = 0; tripKm = 0; tripFuelAt = 0;
            Hybrid.resetTrip();
            AVG.value = Float.NaN;
            AVG.clearHistory();
            log("viaje nuevo: el consumo promedio empieza de cero");
        }
        tripLast = now;
    }

    /** Suma lo que gastó el motor desde la vuelta anterior (litros por hora × tiempo; huecos de más de 5 s no cuentan). */
    private static void tripFuel(float lph) {
        if (lph < 0 || lph > 100) return;
        long now = android.os.SystemClock.elapsedRealtime();
        synchronized (TRIP) {
            tripTouch();
            if (tripFuelAt > 0) {
                float dt = (now - tripFuelAt) / 1000f;
                if (dt > 0 && dt <= 5) tripL += lph * dt / 3600f;
            }
            tripFuelAt = now;
        }
    }

    /** Pone el promedio al día (desde 300 m recorridos) y lo guarda cada 20 s por si la pantalla se apaga. */
    private static void tripUpdate() {
        synchronized (TRIP) {
            if (tripKm >= 0.3 && tripL > 0) AVG.push((float) Math.min(99, tripL / tripKm * 100.0));
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - tripSaved > 20000 && tripLast > 0 && app != null) {
                tripSaved = now;
                prefs(app).edit().putFloat("obd_trip_l", (float) tripL).putFloat("obd_trip_km", (float) tripKm)
                    .putFloat("obd_trip_hvout", (float) Hybrid.outWh).putFloat("obd_trip_hvin", (float) Hybrid.inWh)
                    .putLong("obd_trip_t", tripLast).apply();
            }
        }
    }

    /** Kilómetros del viaje (para Ajustes). */
    static double tripKm() { synchronized (TRIP) { return tripKm; } }

    /** «Reiniciar el promedio» (Ajustes). */
    static void tripReset(Context c) {
        synchronized (TRIP) {
            tripL = 0; tripKm = 0; tripFuelAt = 0; tripLast = 0;
            Hybrid.resetTrip();
            Trip.cur = null;
            AVG.value = Float.NaN;
            AVG.clearHistory();
            AVG.pushes++;
            prefs(c).edit().remove("obd_trip_l").remove("obd_trip_km").remove("obd_trip_t")
                .remove("obd_trip_hvout").remove("obd_trip_hvin").apply();
        }
        changed();
    }

    /** Metros recorridos según el escáner desde la última vez que se pidieron. */
    static double takeDistance() {
        synchronized (DIST) { double d = distPending; distPending = 0; return d; }
    }

    /** Vuelta mínima con la lectura agrupada: el escáner da ~5 vueltas por segundo; esto solo evita saturar uno muy rápido. */
    static final int GROUPED_ROUND_MS = 100;
    /**
     * Con la lectura agrupada también van en cada vuelta: la mezcla corta, la sonda O2 delantera y el pedal. Son los que
     * cambian en menos de un segundo y los que distinguen una falta de combustible de una desaceleración.
     */
    private static final Sensor[] QUICK = {STFT, O2_1, PEDAL_D};
    private static int slowAt, groupFails, groupTimeouts;
    /** Dirección del escáner de la conexión actual (para recordar si no entiende la lectura agrupada). */
    private static String addrNow = "";

    private static boolean quick(Sensor s) {
        if (s.fast) return true;
        for (Sensor q : QUICK) if (q == s) return true;
        return false;
    }

    /** PID que se le pide al auto para este dato (el voltaje, el del computador si lo entrega); -1 si no se pide agrupado. */
    private static int groupPid(Sensor s) {
        int pid = s.pid == -1 && elm.supports(0x42) ? 0x42 : s.pid;
        return pid > 0 && elm.supports(pid) && Elm.groupable(pid) ? pid : -1;
    }

    /**
     * Una vuelta con la lectura agrupada: los datos rápidos (y los de {@link #QUICK}) en consultas de 6 PIDs y, de los
     * lentos, el siguiente grupo de 6 (cada uno se lee cada ~4 vueltas, casi 1 s). Si una consulta no trae nada, ese
     * grupo se lee de a un PID; si fallan 5 seguidas, el escáner no entiende la consulta agrupada y se vuelve a la de
     * siempre.
     */
    private static int readGrouped(int round) throws java.io.IOException {
        List<Sensor> fast = new ArrayList<Sensor>(), slow = new ArrayList<Sensor>();
        int got = 0;
        for (Sensor s : ALL) {
            if (s.calc()) continue;
            if (s == ODO) {                       // no se agrupa (PID A6) y cambia despacio: cada ~40 vueltas
                if (round % 40 == 0) { Float v = read(s); if (v != null) { s.push(v); got++; } }
                continue;
            }
            if (groupPid(s) < 0) {
                // los que no se pueden agrupar (el voltaje del escáner, PIDs sin largo conocido) van sueltos
                if (quick(s) || round % 4 == 0) { Float v = read(s); if (v != null) { s.push(v); got++; } }
            } else (quick(s) ? fast : slow).add(s);
        }
        for (int i = 0; i < fast.size(); i += 6) got += readGroup(fast.subList(i, Math.min(fast.size(), i + 6)));
        if (!slow.isEmpty()) {
            List<Sensor> next = new ArrayList<Sensor>();
            for (int k = 0; k < Math.min(6, slow.size()); k++) next.add(slow.get((slowAt + k) % slow.size()));
            slowAt = (slowAt + next.size()) % slow.size();
            got += readGroup(next);
        }
        return got;
    }

    /**
     * One round with a Toyota hybrid: battery and motor always, speed and engine rpm in turns, charge every 20 rounds.
     * Every 30 rounds (~8 s) coolant, voltage and four more standard sensors from the engine computer.
     */
    private static int readHybrid(int round) throws java.io.IOException {
        byte[] b = elm.did("1F9A", 2);
        if (b == null) b = elm.did("1F9A", 2);                // one lost reply is not a car that was switched off
        if (!Hybrid.battery(b, android.os.SystemClock.elapsedRealtime())) return 0;
        HV_KW.push(Hybrid.kw);
        if (Hybrid.motor(elm.did("10A1", 2))) HV_MOTOR.push(Hybrid.motorKw);
        if (round % 2 == 0) { if (Hybrid.speed(elm.did("1F0D", 1))) SPEED.push(Hybrid.kmh); }
        else if (Hybrid.engine(elm.did("1F0C", 1))) RPM.push(Hybrid.engineRpm);
        if (round % 60 == 2) Hybrid.tempMax(elm.did("1829", 1));
        if (round % 60 == 32) Hybrid.tempMin(elm.did("182A", 1));
        if ((round % 20 == 0 || Float.isNaN(Hybrid.soc)) && Hybrid.soc(elm.did("1F5B", 1))) HV_SOC.push(Hybrid.soc);
        if (round % 60 == 12) Hybrid.climate(elm.did("106E", 1));
        if (round % 60 == 22) Hybrid.cellCharge(elm.did("106C", 1));
        if ((desk == DESK_DATA || desk == DESK_MINE && MyCards.has("boost")) && round % 8 == 4) Hybrid.boost(elm.did("10B0", 1));
        if (desk == DESK_BATTERY || desk == DESK_MINE && MyCards.cells()) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - cellsAsked > (desk == DESK_BATTERY ? 8000 : 20000)) {
                cellsAsked = now;
                float before = Hybrid.amps;
                if (Hybrid.cells(Hybrid.join(elm.ask("747", "22182E"), "182E"), now)) {
                    // the current of that moment: only if it was about the same before and after
                    if (Hybrid.battery(elm.did("1F9A", 2), android.os.SystemClock.elapsedRealtime()) && Math.abs(Hybrid.amps - before) < 6 + Math.abs(before) * .12f)
                        Hybrid.load(Hybrid.cells, (Hybrid.amps + before) / 2);
                }
            } else if (now - capAsked > 600000 || capAsked == 0) {
                capAsked = now;
                String r = elm.ask("747", "221D3E");
                boolean ok = Hybrid.capacity(Hybrid.join(r, "1D3E"));
                log("capacidad 747/1D3E: " + r.trim().replace('\r', ' ') + (ok ? " = " + Hybrid.carAh + " Ah" : " (sin dato)"));
            }
        }
        readExtras(round);
        if (desk == DESK_DATA && round % 12 == 7) readExtraGrouped();
        List<Sensor> own = desk == DESK_MINE ? MyCards.sensors() : new ArrayList<Sensor>();
        if (round % (desk == DESK_DATA ? 6 : own.isEmpty() ? 30 : 10) == 1) {
            List<Sensor> group = new ArrayList<Sensor>(), rest = new ArrayList<Sensor>();
            for (Sensor s : ALL) {
                if (s == SPEED || s == RPM || s.calc() || groupPid(s) < 0) continue;
                (s == COOLANT || s == VOLT ? group : rest).add(s);
            }
            if (groupPid(VOLT) < 0) { Float v = read(VOLT); if (v != null) VOLT.push(v); }
            own.retainAll(rest);
            if (!own.isEmpty()) rest = own;                  // first what is on «My page»
            for (int k = 0; k < Math.min(4, rest.size()); k++) group.add(rest.get((slowAt + k) % rest.size()));
            slowAt += 4;
            if (elm.multi && !group.isEmpty()) readGroup(group);
            else for (Sensor s : group) { Float v = read(s); if (v != null) s.push(v); }
        }
        tripStep();
        return 2;
    }

    private static long fuelAsked, tyresAsked, refuelsAsked;
    private static int mineTurn, extraTurn, tyreFails, lightFails, lightTurn;
    private static long lightsAsked, plugAsked;

    /** Fuel, tyres and the rest of the electric drive: one small question at a time, the slow ones only now and then. */
    private static void readExtras(int round) throws java.io.IOException {
        boolean busy = desk == DESK_DATA || desk == DESK_HEALTH;
        // «My page»: every third round one of its cards, and in between the usual turn
        if (round % (busy || desk == DESK_MINE ? 3 : 12) == 2) for (int i = 0; i < Extras.ALL.length; i++) {
            // the 12 V current is on the first screen: every 10 s; the others take turns
            List<Extras.Pid> want = desk == DESK_MINE && round % 12 != 2 ? MyCards.pids() : null;
            if (want != null && want.isEmpty()) break;
            boolean amp = i == 0 && Extras.AMP12.refused < 3 && android.os.SystemClock.elapsedRealtime() - Extras.AMP12.time > 10000;
            Extras.Pid p = amp ? Extras.AMP12 : want != null ? want.get(mineTurn++ % want.size()) : Extras.ALL[extraTurn++ % Extras.ALL.length];
            if (p.refused >= 3 || (p == Extras.ODO && p.has() && extraTurn % 5 != 0)) continue;
            if (Extras.read(p, elm.did(p.id, p.at + p.len > 4 ? 2 : 1))) {
                p.time = android.os.SystemClock.elapsedRealtime();
                if (p == Extras.COOL) COOLANT.push(p.value);
                else if (p == Extras.ODO) ODO.push(p.value);
                else if (p == Extras.AIR) AMBIENT.push(p.value);
            }
            break;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        boolean stopped = Hybrid.kmh == 0;
        if (round >= 6 && lightFails < 3 && (desk == DESK_FLOW || desk == DESK_DATA || desk == DESK_MINE && MyCards.has("lights")) && now - lightsAsked > (desk == DESK_FLOW ? 1300 : 15000)) {
            lightsAsked = now;
            // in AUTO one question is enough. By the switch: the headlights every time; the small lights (a second question) only when they matter, every other time
            boolean both = !Extras.auto && (desk != DESK_FLOW || (Extras.lights(now) != Extras.HEAD && lightTurn++ % 2 == 0));
            byte[][] l = Extras.auto ? elm.peek("750", new String[]{"41"}, new String[]{"1013"}) : both ? elm.peek("750", new String[]{"40", "41"}, new String[]{"1073", "1013"}) : elm.peek("750", new String[]{"40"}, new String[]{"1073"});
            if (Extras.auto ? Extras.lights(null, l[0], now) : Extras.lights(l[0], both ? l[1] : null, now)) lightFails = 0;
            else if (++lightFails == 3) log("luces 750: no contesta");
            return;
        }
        if (round < 40) return;                                          // first the energy flow
        if (fuelAsked == 0 || now - fuelAsked > (stopped ? 60000 : 180000)) {
            boolean first = fuelAsked == 0;
            fuelAsked = now;
            String r = elm.ask("7C0", "221022");
            Extras.fuel(Hybrid.join(r, "1022"));
            if (first) log("combustible 7C0/1022: " + r.trim().replace('\r', ' ') + " = " + Extras.fuel + " L");
        } else if (refuelsAsked == 0 && stopped) {
            refuelsAsked = now;
            String r = elm.ask("7C0", "2210A2");
            Extras.refuels(Hybrid.join(r, "10A2"));
            log("recargas 7C0/10A2: " + r.trim().replace('\r', ' '));
        } else if (plugAsked == 0 || now - plugAsked > (desk == DESK_DATA || desk == DESK_MINE && MyCards.has("cabin", "plug") ? 30000 : 300000)) {
            boolean first = plugAsked == 0;
            plugAsked = now;
            boolean ok = Extras.plugSoc(Hybrid.join(elm.ask("745", "221738"), "1738"));
            if (first) log("carga: computador de carga " + (ok ? Extras.plugSoc : "—") + " %, real " + Hybrid.soc + " %");
            Extras.cabin(Hybrid.join(elm.ask("7C4", "221001"), "1001"));
        } else if (tyreFails < 3 && (tyresAsked == 0 || now - tyresAsked > (desk == DESK_HEALTH ? 30000 : desk == DESK_FLOW || desk == DESK_MINE && MyCards.tyres() ? 120000 : 300000))) {
            boolean first = tyresAsked == 0;
            tyresAsked = now;
            byte[][] t = elm.askExt("750", "2A", "2021", "1005", "1004");
            boolean ok = Extras.tyres(t[0], t[1], t[2], now);
            if (t[1] == null) tyreFails++; else tyreFails = 0;
            if (first || t[1] == null) log("neumáticos 750/2A: " + hex(t[0]) + " · " + hex(t[1]) + " · " + hex(t[2]) + (ok ? "" : " (sin presión todavía)"));
        }
    }

    private static String hex(byte[] b) {
        if (b == null) return "—";
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.US, "%02X", x & 0xFF));
        return s.toString();
    }

    /** The desk on screen: what is only shown there is only read there, so the energy flow keeps its pace. */
    static final int DESK_FLOW = 0, DESK_DRIVE = 1, DESK_BATTERY = 2, DESK_HEALTH = 3, DESK_DATA = 4, DESK_MINE = 6;
    static volatile int desk;
    private static long cellsAsked, capAsked;
    private static volatile boolean ecusRequested;
    /** Clock time of the last fault reading that a computer really answered; 0 = none yet. */
    static volatile long dtcOkAt;

    /** Reads the faults of every computer (only with the car stopped). */
    static void requestEcus() { ecusRequested = true; Ecus.scanning = true; lastDtcCheck = 0; }

    /** The next computer of the full check; -1 = no check under way. */
    private static int ecuNext = -1;

    /** One computer per round, so the energy flow goes on meanwhile. It waits while the car moves. */
    private static void stepEcus() throws java.io.IOException {
        if (ecusRequested) {
            ecusRequested = false;
            ecuNext = 0;
            Ecus.at = 0;                                     // cut halfway, it does not count as a full check
            for (Ecus.Ecu e : Ecus.ALL) { e.state = Ecus.WAIT; e.faults = new ArrayList<Ecus.Fault>(); }
        }
        if (ecuNext < 0 || Hybrid.kmh > 0) return;
        Ecus.Ecu e = Ecus.ALL[ecuNext++];
        String r = elm.ask(e.req, "19020D");
        Ecus.read(e, r);
        log("códigos " + e.req + ": " + r.trim().replace('\r', ' '));
        if (ecuNext < Ecus.ALL.length) return;
        stopEcus();
        Ecus.at = System.currentTimeMillis();
    }

    private static void stopEcus() { ecuNext = -1; ecusRequested = false; Ecus.scanning = false; }

    private static long hvSaved;

    private static synchronized void tripStep() {
        long mono = android.os.SystemClock.elapsedRealtime(), wall = System.currentTimeMillis();
        Trip t = Trip.cur;
        if (t != null && wall - t.end > Trip.LOST_MS) endTrip();
        if (Trip.cur == null) Hybrid.resetTrip();
        Trip.step(mono, wall, COOLANT.has() && mono - COOLANT.at < 60000 ? COOLANT.value : Double.NaN);
        if (mono - hvSaved > 20000 && app != null && !isDemo(addrNow)) {      // in case Android closes the app halfway
            hvSaved = mono;
            prefs(app).edit().putString("hv_trip", Trip.cur.line()).apply();
        }
    }

    /** The car was switched off: closes the trip and saves it. */
    private static synchronized void endTrip() {
        Trip t = Trip.finish();
        if (!isDemo(addrNow) && Hybrid.countSpan >= Hybrid.MIN_SPAN) {
            Hybrid.oldAh = Hybrid.countAh;
            Hybrid.oldSpan = Hybrid.countSpan;
            prefs(app).edit().putFloat("hv_cap_ah", Hybrid.oldAh).putFloat("hv_cap_span", Hybrid.oldSpan).apply();
            log("capacidad contada: " + Hybrid.oldAh + " Ah en " + Hybrid.oldSpan + " %");
        }
        Hybrid.resetCount();
        Hybrid.soc = Hybrid.tempMax = Hybrid.tempMin = Float.NaN;      // the next trip starts with its own values
        if (isDemo(addrNow)) return;
        prefs(app).edit().remove("hv_trip").apply();
        if (t == null) return;
        Trip.learn(t);
        prefs(app).edit().putFloat("hv_eco_wh", (float) Trip.ecoWh).putFloat("hv_eco_km", (float) Trip.ecoKm).apply();
        try { Trip.save(tripsFile(app), t); log("viaje guardado"); }
        catch (java.io.IOException e) { log("no se pudo guardar el viaje: " + e); }
    }

    /** The phone left the car (or the scanner was unplugged) with the car stopped: the trip ends without waiting for the scanner. */
    static synchronized void tripCheck() {
        Trip t = Trip.cur;
        if (t != null && app != null && Hybrid.kmh == 0 && System.currentTimeMillis() - t.end > 180000) endTrip();
    }

    static java.io.File tripsFile(Context c) {
        java.io.File dir = c.getExternalFilesDir("obd");
        return new java.io.File(dir != null ? dir : c.getFilesDir(), "trips.csv");
    }

    private static int readGroup(List<Sensor> group) throws java.io.IOException {
        int[] pids = new int[group.size()];
        for (int i = 0; i < pids.length; i++) pids[i] = groupPid(group.get(i));
        java.util.Map<Integer, byte[]> r = elm.pids(pids);
        if (r.isEmpty() && elm.lastSilent) return 0;      // contacto apagado: no es culpa de la consulta agrupada
        if (r.isEmpty()) {
            boolean timeout = elm.lastTimeout;
            int got = 0;
            for (Sensor s : group) { Float v = read(s); if (v != null) { s.push(v); got++; } }
            // #77: la consulta agrupada se quedó sin respuesta, pero los mismos datos de a uno sí llegan → es el escáner
            // el que no la entiende. A la segunda vez se deja (y se recuerda para este escáner). Si de a uno tampoco
            // llega nada, el auto está callado (contacto apagado) y no se cuenta
            if (timeout && got > 0 && ++groupTimeouts >= 2 && elm.multi) {
                elm.multi = false;
                prefs(app).edit().putString("obd_multi_bad", addrNow).apply();
                log("el escáner se queda callado con varios datos por consulta: se leen de a uno (queda recordado)");
            } else if (!timeout && ++groupFails >= 5 && elm.multi) {
                elm.multi = false;
                log("el escáner no entiende varios datos por consulta: se leen de a uno");
            }
            return got;
        }
        groupFails = 0;
        groupTimeouts = 0;
        // si el escáner cortó la respuesta (el número de tramas no le calzó), se deja de indicar
        if (r.size() < pids.length && elm.counted) {
            elm.counted = false;
            log("respuesta incompleta: se deja de indicar el número de tramas");
        }
        int got = 0;
        for (int i = 0; i < pids.length; i++) {
            byte[] b = r.get(pids[i]);
            Float v = b != null ? decode(pids[i], b) : null;
            if (v != null) { group.get(i).push(v); got++; }
        }
        return got;
    }

    /** Los demás datos estándar que el auto entrega (para «Todos los datos»), de a seis. */
    private static void readExtraGrouped() throws java.io.IOException {
        List<Integer> todo = new ArrayList<Integer>();
        for (int pid = 2; pid <= 0xE0; pid++) {
            if (pid % 0x20 == 0 || !elm.supports(pid)) continue;
            boolean known = false;
            for (Sensor s : ALL) if (s.pid == pid) known = true;
            if (!known) todo.add(pid);
        }
        if (todo.isEmpty()) return;
        List<Integer> group = new ArrayList<Integer>();
        for (int i = 0; i < todo.size() && group.size() < 6; i++) {
            int pid = todo.get(extraAt++ % todo.size());
            if (group.contains(pid)) break;
            if (Elm.groupable(pid)) group.add(pid);
            else { byte[] b = elm.pid(pid); if (b != null) synchronized (extra) { extra.put(pid, b); } }
        }
        if (group.isEmpty()) return;
        int[] pids = new int[group.size()];
        for (int i = 0; i < pids.length; i++) pids[i] = group.get(i);
        java.util.Map<Integer, byte[]> r = elm.pids(pids);
        if (r.isEmpty()) for (int pid : pids) { byte[] b = elm.pid(pid); if (b != null) r.put(pid, b); }
        synchronized (extra) { extra.putAll(r); }
    }

    private static int extraAt;

    private static void readExtra(int round) throws java.io.IOException {
        java.util.List<Integer> todo = new java.util.ArrayList<Integer>();
        for (int pid = 2; pid <= 0xE0; pid++) {
            if (pid % 0x20 == 0 || !elm.supports(pid)) continue;
            boolean known = false;
            for (Sensor s : ALL) if (s.pid == pid) known = true;
            if (!known) todo.add(pid);
        }
        if (todo.isEmpty()) return;
        for (int i = 0; i < 2; i++) {
            int pid = todo.get(extraAt++ % todo.size());
            byte[] b = elm.pid(pid);
            if (b != null) synchronized (extra) { extra.put(pid, b); }
        }
    }

    /**
     * Litros por hora. Primero el dato del auto (PID 5E); si no, el flujo de aire (MAF); si no, la presión del
     * múltiple (MAP) con la cilindrada. Los Kia/Hyundai 2.4 no siempre traen MAF: sin el MAP el consumo quedaría «—».
     */
    static float fuelRateLph() {
        if (FUEL_RATE.has() && FUEL_RATE.value > 0) return FUEL_RATE.value;
        if (MAF.has() && MAF.value > 0) return MAF.value * 3600f / (14.7f * 745f);
        if (MAP.has() && RPM.has() && RPM.value > 200 && MAP.value > 5) {
            float t = INTAKE.has() ? INTAKE.value : 25f;
            if (t < -30 || t > 120) t = 25f;
            SharedPreferences p = app != null ? prefs(app) : null;
            float disp = p != null ? p.getFloat("obd_displacement", 2.4f) : 2.4f;
            if (disp < 0.5f) disp = 2.4f;
            // caudal másico (g/s) por la densidad del aire: MAP·RPM·cilindrada·rendimiento volumétrico / (34,446·T)
            float gps = MAP.value * RPM.value * disp * 0.85f / (34.446f * (t + 273.15f));
            if (gps > 0) return gps * 3600f / (14.7f * 745f);
        }
        return Float.NaN;
    }

    private static Float read(Sensor s) throws java.io.IOException {
        if (s.calc()) return null;                            // calculados, no se le piden al auto
        if (s.pid < 0) {
            // voltaje: el que mide el computador del motor (PID 42) si lo entrega; el del escáner (ATRV) solo si no.
            // Los ELM327 clon suelen medir casi 1 V de menos (Kia Sorento: ATRV 11,3 V con el computador en 12,2 V).
            if (elm.supports(0x42)) {
                byte[] b = elm.pid(0x42);
                if (b != null && b.length >= 2) return ((b[0] & 0xFF) * 256 + (b[1] & 0xFF)) / 1000f;
            }
            String r = elm.cmd("ATRV", 1500).replace("V", "");
            try { return Float.parseFloat(r); } catch (Throwable e) { return null; }
        }
        if (!elm.supports(s.pid)) return null;
        return decode(s.pid, elm.pid(s.pid));
    }

    /** Valor de un PID del modo 01 a partir de sus bytes de datos (ver {@link Elm#value}). */
    static Float decode(int pid, byte[] b) { return Elm.value(pid, b); }

    /** Decide las alertas con los valores actuales. */
    private static void evaluate() {
        long now = System.currentTimeMillis();
        boolean engineOn = RPM.has() && RPM.value > 400;
        boolean warm = COOLANT.has() && COOLANT.value > 70;
        for (Sensor s : ALL) {
            int raw = s.rawLevel();
            // el voltaje bajo con el motor apagado es normal; la mezcla solo cuenta con el motor caliente
            if (s == VOLT && !engineOn && s.value > 11.8f) raw = OK;
            if ((s == STFT || s == LTFT) && !(engineOn && warm)) raw = OK;
            if (s == LOAD && !engineOn) raw = OK;
            if (!s.enabled) raw = OK;
            if (raw == OK) { s.badSince = 0; s.level = OK; continue; }
            if (s.badSince == 0) s.badSince = now;
            if (now - s.badSince < s.holdS * 1000L) continue;
            s.level = raw;
            Alert a = raise(s.key, raw, title(s, raw), advice(s, raw));
            if (a != null) synchronized (alerts) { a.label = s.label; }
        }
        // subida rápida del refrigerante: avisa antes de llegar al límite (cuestas largas, ventilador que no prende)
        long[] when = new long[1];
        float before = COOLANT.ago(60000, when);                  // ~1 minuto atrás, con su hora real
        if (!Float.isNaN(before) && now - when[0] > 45000) {
            float perMin = (COOLANT.value - before) * 60000f / (now - when[0]);
            // desde 99 °C: el Sorento sano, detenido, sube de 90 a 96 °C a ~5 °C/min hasta que entra el ventilador
            if (perMin >= 4 && COOLANT.value >= 99 && COOLANT.level == OK && prefs(app).getBoolean("obd_alert_coolant_rise", true))
                raise("coolant_rise", WARN, "El refrigerante sube rápido: " + COOLANT.full(),
                    "Baja la exigencia: usa una marcha más baja, apaga el aire acondicionado y vigila que el electroventilador encienda.");
        }
    }

    /** Título de la alerta, en español (se traduce al mostrarlo). */
    private static String title(Sensor s, int lvl) {
        String v = s.full();
        if (s == COOLANT) return (lvl == CRIT ? "Motor sobrecalentado: " : "Refrigerante alto: ") + v;
        if (s == VOLT) return (s.value >= s.hi1 ? "Voltaje alto: " : "Voltaje bajo: ") + v;
        if (s == RPM) return "RPM muy altas: " + I18n.integer(Math.round(s.value));
        if (s == LOAD) return "Motor muy exigido: " + v;
        if (s == INTAKE) return "Aire de admisión muy caliente: " + v;
        if (s == FUEL) return "Poco combustible: " + v;
        if (s == STFT || s == LTFT) return (s.value > 0 ? "Mezcla pobre" : "Mezcla rica") + " (" + s.label + "): " + v;
        if (s == OILT) return "Aceite del motor muy caliente: " + v;
        return s.label + ": " + v;
    }

    /** Qué hacer, en español (se traduce al mostrarlo). */
    private static String advice(Sensor s, int lvl) {
        if (s == COOLANT) return lvl == CRIT
            ? "Detente en un lugar seguro y apaga el motor. No abras la tapa del radiador en caliente. Espera que enfríe y revisa el nivel de refrigerante, el electroventilador y la correa."
            : "Baja la exigencia: usa una marcha más baja, apaga el aire acondicionado y, si sigue subiendo, pon la calefacción al máximo y busca dónde parar.";
        if (s == VOLT) return s.value > 14.9f
            ? "El alternador está cargando de más y puede dañar la batería. Revísalo pronto."
            : "El alternador no está cargando bien: apaga lo que no necesites (aire, luces extra) y ve a un taller antes de que se descargue la batería. Revisa la correa.";
        if (s == RPM) return "Baja la velocidad o usa una marcha más alta. En bajadas, frena con motor sin pasar la zona roja.";
        if (s == LOAD) return "El motor va al máximo hace rato. En cuestas largas usa una marcha más baja y deja descansar el motor y la caja.";
        if (s == INTAKE) return "El aire que entra al motor está muy caliente: pierde potencia. Si estás detenido, avanza para que circule aire.";
        if (s == FUEL) return "Carga combustible en la próxima estación. En la montaña puede no haber más adelante.";
        if (s == STFT || s == LTFT) return s.value > 0
            ? "El motor recibe menos combustible del que necesita: puede ser una fuga de vacío, el filtro de combustible o el sensor MAF. Puede perder fuerza en subidas."
            : "El motor recibe más combustible del necesario: revisa el filtro de aire, el sensor MAF o un inyector que gotee.";
        if (s == OILT) return "Baja la exigencia y revisa el nivel de aceite cuando puedas parar.";
        return "";
    }

    /** Anota o actualiza una alerta (textos en español) y la dice en voz alta en el idioma de ahora. */
    private static Alert raise(String key, int level, String titleEs, String adviceEs) {
        Alert a = null;
        synchronized (alerts) {
            for (Alert x : alerts) if (x.key.equals(key)) a = x;
            if (a == null) { a = new Alert(); a.key = key; alerts.add(0, a); while (alerts.size() > 30) alerts.remove(alerts.size() - 1); }
            a.level = level;                       // la gravedad de ahora (el título también es el de ahora)
            a.titleEs = titleEs;
            a.adviceEs = adviceEs;
            a.at = System.currentTimeMillis();
        }
        say(key, level, a.title() + ". " + firstSentence(a.advice()));
        return a;
    }

    private static void checkDtcs() throws java.io.IOException {
        lastDtcCheck = System.currentTimeMillis();
        List<String> now = elm.hybrid ? elm.dtcs(false) : null, pen = null;
        if (elm.hybrid && now != null) {
            Hybrid.battery(elm.did("1F9A", 2), android.os.SystemClock.elapsedRealtime());      // the reading takes seconds: keeps the flow alive
            pen = elm.dtcs(true);
        }
        if (elm.hybrid && (now == null || pen == null)) {      // nobody heard: that is not «no codes»
            log("ningún computador contestó la lectura de códigos");
            lastDtcCheck = System.currentTimeMillis() - 240000;       // again in one minute
            return;
        }
        // luz del motor: encendida si la pide cualquiera de los computadores (motor o caja)
        byte[] st = null;
        boolean anyMil = false;
        if (elm.supports(0x01)) {
            for (byte[] b : elm.pidAll(0x01)) if (b.length > 0 && (b[0] & 0x80) != 0) anyMil = true;
            st = elm.pid(0x01);
        }
        mil = anyMil;
        if (st != null) status01 = st;
        if (!elm.hybrid) { now = elm.dtcs(false); pen = elm.dtcs(true); }
        for (String c : now) if (!dtcs.contains(c)) newCode(c, false);
        for (String c : pen) if (!pending.contains(c) && !now.contains(c)) newCode(c, true);
        dtcs = now;
        pending = pen;
        dtcOkAt = System.currentTimeMillis();
    }

    private static void newCode(String code, boolean isPending) {
        DtcInfo.Entry e = DtcInfo.get(app, code);
        int lvl = isPending ? WARN : e.severity >= 3 ? CRIT : WARN;
        if (!prefs(app).getBoolean("obd_alert_dtc", true)) { log("código " + code + " (aviso apagado)"); DtcInfo.autoExplain(app, code); return; }
        Alert a = null;
        synchronized (alerts) {
            for (Alert x : alerts) if (x.key.equals("dtc_" + code)) a = x;
            if (a == null) { a = new Alert(); a.key = "dtc_" + code; alerts.add(0, a); while (alerts.size() > 30) alerts.remove(alerts.size() - 1); }
            a.code = code;
            a.pending = isPending;
            a.level = lvl;
            a.at = System.currentTimeMillis();
        }
        say(a.key, lvl, a.title() + ". " + firstSentence(e.es != null ? e.es : I18n.t("revisa el detalle en la pantalla")));
        log((isPending ? "pendiente " : "código ") + code);
        if (!isPending) requestFreeze();      // la «foto» del motor de cuando se guardó el código
        DtcInfo.autoExplain(app, code);
    }

    private static String firstSentence(String s) {
        if (s == null) return "";
        int i = s.indexOf(". ");
        return i > 0 ? s.substring(0, i + 1) : s;
    }

    // ── voz y tono ──

    private static void initVoice() {
        if (tts != null) return;
        try {
            tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
        } catch (Throwable ignored) { }
        try {
            tts = new TextToSpeech(app, new TextToSpeech.OnInitListener() { public void onInit(int st) {
                ttsReady = st == TextToSpeech.SUCCESS;
                if (ttsReady) try { ttsLoc = voice(); tts.setLanguage(ttsLoc); } catch (Throwable ignored) { }
            }});
        } catch (Throwable t) { log("sin voz: " + t); }
    }

    /** Mandarin of Taiwan when the texts are in Traditional Chinese. */
    private static Locale voice() { return "zh".equals(I18n.lang) && I18n.traditional() ? Locale.TAIWAN : I18n.loc; }

    /** Says a sample alert; false = this phone has no voice for the language. */
    static boolean testVoice() {
        try { if (tts == null || !ttsReady || tts.isLanguageAvailable(voice()) < TextToSpeech.LANG_AVAILABLE) return false; } catch (Throwable t) { return false; }
        lastSaid.remove("test");
        say("test", WARN, I18n.t("Refrigerante alto: 101 °C"));
        return true;
    }

    /** Avisa con tono y voz, sin repetir la misma alerta muy seguido (críticas cada 20 s, el resto cada 2 min). */
    static void say(String key, int level, String text) {
        long now = System.currentTimeMillis();
        Long last = lastSaid.get(key);
        long gap = level == CRIT ? 20000 : level == WARN ? 120000 : 5000;
        if (last != null && now - last < gap) return;
        lastSaid.put(key, now);
        log("aviso: " + text);
        if (app != null && ("obd".equals(key) || "lost".equals(key)) && !prefs(app).getBoolean("obd_voice_conn", true)) return;
        try {
            if (tone != null && level > OK && (app == null || prefs(app).getBoolean("obd_tone", true))) tone.startTone(level == CRIT ? ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK : ToneGenerator.TONE_PROP_BEEP2, level == CRIT ? 900 : 300);
        } catch (Throwable ignored) { }
        if (app == null || !prefs(app).getBoolean("obd_voice", true) || tts == null || !ttsReady) return;
        try {
            // la voz toma el idioma de StradaOS de ahora: si el usuario cambió de idioma, leía los números en el anterior
            if (!voice().equals(ttsLoc)) { ttsLoc = voice(); tts.setLanguage(ttsLoc); }
            HashMap<String, String> p = new HashMap<String, String>();
            p.put(TextToSpeech.Engine.KEY_PARAM_STREAM, String.valueOf(AudioManager.STREAM_MUSIC));
            sleepQuiet(level > OK ? 700 : 0);
            //noinspection deprecation (la versión con Bundle es API 21; StradaOS corre desde 4.1)
            tts.speak(text, level == CRIT ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, p);
        } catch (Throwable ignored) { }
    }

    private static void sleepQuiet(long ms) { if (ms > 0 && Looper.myLooper() != Looper.getMainLooper()) sleep(ms); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    /** Resumen de una línea para la notificación. */
    static String summary() {
        if (status != LIVE) return I18n.t(statusMsg);
        StringBuilder b = new StringBuilder();
        if (Hybrid.active && HV_KW.has()) b.append(HV_KW.full());
        for (Sensor s : new Sensor[]{COOLANT, VOLT, RPM}) if (s.has()) {
            if (b.length() > 0) b.append(" · ");
            b.append(s.text()).append(' ').append(s.unit);
        }
        if (!dtcs.isEmpty()) b.append(" · ").append(dtcs.size()).append(' ').append(I18n.t(dtcs.size() == 1 ? "código" : "códigos"));
        return b.toString();
    }
}
