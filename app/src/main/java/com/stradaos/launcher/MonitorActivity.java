package com.stradaos.launcher;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

import java.util.List;

/** The app's main screen: only the car monitor ({@link MonitorView}). The full StradaOS launcher is in the menu. */
public class MonitorActivity extends Activity implements Obd.Listener, MonitorView.Host {
    /** With the car off the screen may sleep after this time (the summary stays until then). */
    private static final long SLEEP_MS = 120000;

    private SharedPreferences prefs;
    private MonitorView v;
    private ObdDialogs dialogs;
    /** The last trip that was already shown or closed. */
    private Trip seen;
    private boolean awake, asked;
    private final Runnable sleep = new Runnable() { public void run() { awake(false); } };
    private final Runnable tick = new Runnable() { public void run() { Obd.tripCheck(); onObd(); v.postDelayed(this, 1000); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = Obd.prefs(this);
        I18n.init(this, prefs);
        Units.load(prefs);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        dialogs = new ObdDialogs(this, new Runnable() { public void run() { if (v != null) v.invalidate(); } });
        seen = Trip.last;
        v = new MonitorView(this);
        v.host = this;
        v.desk = prefs.getInt("monitor_desk", 0);
        MyCards.load(prefs.getString("my_cards", MyCards.DEFAULT));
        v.setOnTouchListener(new View.OnTouchListener() {
            private float x0, y0, y1;
            private boolean moved;
            public boolean onTouch(View x, MotionEvent e) {
                float slop = 14 * getResources().getDisplayMetrics().density, dx = e.getX() - x0, dy = e.getY() - y0;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: x0 = e.getX(); y0 = y1 = e.getY(); moved = false; break;
                    case MotionEvent.ACTION_MOVE:
                        if (!moved && Math.max(Math.abs(dx), Math.abs(dy)) > slop) { moved = true; y1 = e.getY(); }
                        if (moved && Math.abs(dy) > Math.abs(dx)) v.scrollBy(y1 - e.getY());
                        y1 = e.getY();
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!moved) v.tap(e.getX(), e.getY());
                        else if (v.summary == null && Math.abs(dx) > 5 * slop && Math.abs(dx) > 2 * Math.abs(dy)) swipe(dx < 0 ? 1 : -1);
                        break;
                    default: break;
                }
                return true;
            }
        });
        if (Build.VERSION.SDK_INT >= 28) v.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View x, WindowInsets in) {
                v.padL = in.getDisplayCutout() != null ? in.getDisplayCutout().getSafeInsetLeft() : 0;
                v.padR = in.getDisplayCutout() != null ? in.getDisplayCutout().getSafeInsetRight() : 0;
                v.padT = in.getDisplayCutout() != null ? in.getDisplayCutout().getSafeInsetTop() : 0;
                v.invalidate();
                return in;
            }
        });
        setContentView(v);
    }

    @Override protected void onResume() {
        super.onResume();
        if (prefs.getString("obd_addr", "").length() == 0) { if (!asked) dialogs.pickAdapter(); asked = true; }
        else {
            prefs.edit().putBoolean("obd_on", true).apply();
            if (Obd.running()) Obd.nudge("monitor", true); else ObdService.start(this);
        }
        Obd.addListener(this);
        Obd.desk = v.desk;
        awake(true);
        v.post(tick);
    }

    @Override protected void onPause() {
        Obd.removeListener(this);
        Obd.desk = Obd.DESK_FLOW;
        v.removeCallbacks(tick);
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has && Build.VERSION.SDK_INT >= 19) v.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override public void onBackPressed() {
        if (v.summary != null) { v.summary = null; v.invalidate(); } else super.onBackPressed();
    }

    @Override public void onObd() {
        if (Trip.last != seen) { seen = Trip.last; v.summary = seen; }               // the car was switched off
        else if (v.summary != null && v.summary == seen && Trip.cur != null && Hybrid.kmh > 0) v.summary = null;   // driving again
        boolean live = Hybrid.fresh(android.os.SystemClock.elapsedRealtime());
        if (live) awake(true);
        else if (awake) { awake = false; v.postDelayed(sleep, SLEEP_MS); }
        v.invalidate();
    }

    private void awake(boolean on) {
        awake = on;
        v.removeCallbacks(sleep);
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == ObdDialogs.REQ_BT_SCAN) dialogs.onPermission(res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
    }

    @Override public void trips() { history(); }
    @Override public void closeTrip() { v.summary = null; v.invalidate(); }
    @Override public void code(String code) { dialogs.showCode(code); }
    @Override public void chart(String key) { startActivity(new Intent(this, ObdActivity.class).putExtra("chart", key)); }

    @Override public void desk(int d) {
        v.desk = Obd.desk = d;
        v.scroll = 0;
        prefs.edit().putInt("monitor_desk", d).apply();
        v.invalidate();
    }

    private void swipe(int by) {
        int[] o = MonitorView.ORDER;
        for (int i = 0; i < o.length; i++) if (o[i] == v.desk) { desk(o[(i + by + o.length) % o.length]); return; }
    }

    // ── my page ──

    private void cardsChanged() {
        prefs.edit().putString("my_cards", MyCards.save()).apply();
        v.invalidate();
    }

    /** First the kind of data, then the data itself with its value of now. */
    @Override public void card(final int at) {
        if (Hybrid.kmh > 0 && Hybrid.fresh(android.os.SystemClock.elapsedRealtime())) { dialogs.toast("Detén el auto para cambiar las tarjetas"); return; }
        final String id = at < MyCards.mine.size() ? MyCards.mine.get(at) : null;
        final List<String> items = new java.util.ArrayList<String>();
        for (String g : MyCards.GROUPS) items.add(I18n.t(g) + "  ›");
        if (id != null) items.add(I18n.t("Quitar esta tarjeta"));
        new TB(this, Main.dlg()).raw().setTitle(id == null ? I18n.t("Agregar tarjeta") : I18n.t("Cambiar") + ": " + I18n.t(MyCards.label(id))).setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            if (w < MyCards.GROUPS.length) pick(at, w);
            else { MyCards.remove(at); cardsChanged(); }
        }}).setNegativeButton(I18n.t("Cancelar"), null).show();
    }

    private void pick(final int at, int group) {
        final List<String> ids = MyCards.group(group);
        if (ids.isEmpty()) { dialogs.toast("El auto todavía no ha enviado estos datos"); return; }
        long now = android.os.SystemClock.elapsedRealtime();
        String[] items = new String[ids.size()];
        for (int i = 0; i < items.length; i++) {
            String k = ids.get(i), x[] = MyCards.value(k, Hybrid.fresh(now), now);
            items[i] = (MyCards.mine.contains(k) ? "✓ " : "") + I18n.t(MyCards.label(k)) + (x == null ? "" : "   " + (x[0] + " " + x[1]).trim());
        }
        new TB(this, Main.dlg()).raw().setTitle(I18n.t(MyCards.GROUPS[group])).setItems(items, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            MyCards.put(at, ids.get(w));
            cardsChanged();
        }}).setNegativeButton(I18n.t("Atrás"), new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { card(at); } }).show();
    }

    /** Traditional Chinese <-> English, for the whole app. */
    @Override public void language() {
        boolean zh = "zh".equals(I18n.lang);
        prefs.edit().putString("lang", zh ? "en" : "zh").putBoolean("zh_hant", true).apply();
        I18n.init(this, prefs);
        v.invalidate();
    }

    @Override public void scan() {
        if (Ecus.scanning) return;
        if (!Hybrid.fresh(android.os.SystemClock.elapsedRealtime())) dialogs.toast("Esperando datos del auto");
        else if (Hybrid.kmh > 0) dialogs.toast("Detén el auto para revisar todos los computadores");
        else { Obd.requestEcus(); v.invalidate(); }
    }

    // ── settings desk ──

    private MonitorView.Hit flip(final String key, final boolean def) {
        return new MonitorView.Hit() { public void run() {
            prefs.edit().putBoolean(key, !prefs.getBoolean(key, def)).apply();
            Obd.reloadPrefs(MonitorActivity.this);
            v.invalidate();
        }};
    }

    private MonitorView.Row toggle(String sec, String title, String sub, String key, boolean def) {
        return new MonitorView.Row(I18n.t(sec), I18n.t(title), sub == null ? null : I18n.t(sub), null, prefs.getBoolean(key, def), flip(key, def));
    }

    private MonitorView.Row row(String sec, String title, String sub, String value, MonitorView.Hit hit) {
        return new MonitorView.Row(I18n.t(sec), I18n.t(title), sub == null ? null : I18n.t(sub), value, null, hit);
    }

    @Override public List<MonitorView.Row> settings() {
        List<MonitorView.Row> o = new java.util.ArrayList<MonitorView.Row>();
        final String addr = prefs.getString("obd_addr", "");
        String s = "Avisos por voz";
        o.add(toggle(s, "Avisos por voz", "Habla aunque estés en otra app o con música", "obd_voice", true));
        o.add(toggle(s, "Pitido antes del aviso", null, "obd_tone", true));
        o.add(toggle(s, "Avisar al conectar o perder el escáner", "Un corte de menos de 20 segundos no se avisa", "obd_voice_conn", true));
        o.add(toggle(s, "Códigos de falla nuevos (aviso por voz)", null, "obd_alert_dtc", true));
        o.add(toggle(s, "Subida rápida del refrigerante", "Más de 4 °C por minuto con el motor caliente", "obd_alert_coolant_rise", true));
        o.add(row(s, "Probar la voz", null, "▶", new MonitorView.Hit() { public void run() {
            if (!prefs.getBoolean("obd_voice", true)) dialogs.toast("Los avisos por voz están apagados");
            else if (!Obd.testVoice()) dialogs.toast("El teléfono no tiene voz para este idioma: instálala en Ajustes → Texto a voz");
        }}));

        s = "Conexión";
        o.add(row(s, "Escáner", null, ObdDialogs.deviceName(this), new MonitorView.Hit() { public void run() { dialogs.pickAdapter(); } }));
        String st = !Obd.running() ? I18n.t("Apagado") : I18n.t(Obd.status == Obd.LIVE ? "Conectado" : Obd.statusMsg);
        o.add(row(s, "Estado", null, st, null));
        o.add(row(s, "Cortes desde que se encendió", null, Obd.drops + (Obd.drops > 0 ? "  ·  " + MonitorView.clock(Obd.lastDrop) : ""), new MonitorView.Hit() { public void run() { dialogs.showLog(); } }));
        o.add(row(s, "Reconectar", null, "↻", new MonitorView.Hit() { public void run() { dialogs.reconnect(); } }));
        o.add(row(s, "Registro de la conexión", "Lo que respondió el escáner (para reportar un problema)", null, new MonitorView.Hit() { public void run() { dialogs.showLog(); } }));
        o.add(row(s, "Protocolo", null, ObdDialogs.protocolName(prefs.getString("obd_protocol", "auto")), new MonitorView.Hit() { public void run() { dialogs.pickProtocol(); } }));
        final boolean bad = addr.length() > 0 && addr.equals(prefs.getString("obd_multi_bad", "")), multi = prefs.getBoolean("obd_multi", true) && !bad;
        o.add(new MonitorView.Row(I18n.t(s), I18n.t("Leer varios datos por consulta"), I18n.t("Más rápido. Apágalo si tu escáner se desconecta a cada rato"), null, multi, new MonitorView.Hit() { public void run() {
            prefs.edit().putBoolean("obd_multi", !multi).remove("obd_multi_bad").apply();
            dialogs.reconnect();
        }}));
        final boolean noReset = addr.length() > 0 && addr.equals(prefs.getString("obd_noreset", ""));
        o.add(new MonitorView.Row(I18n.t(s), I18n.t("Reiniciar el escáner al conectar"), I18n.t("Lo normal. Apágalo si tu escáner se conecta y se desconecta sin parar"), null, !noReset, new MonitorView.Hit() { public void run() {
            if (noReset) prefs.edit().remove("obd_noreset").apply(); else prefs.edit().putString("obd_noreset", addr).apply();
            dialogs.reconnect();
        }}));

        s = "Batería híbrida";
        final String pairs = prefs.getString("hv_gauge", "");
        boolean soc = Hybrid.fresh(android.os.SystemClock.elapsedRealtime()) && !Float.isNaN(Hybrid.soc);
        o.add(row(s, "Corregir el % del tablero", "Escribe el % que ves ahora en el auto. Con dos o tres valores distintos (alto y bajo) queda mejor",
            soc ? Math.round(Hybrid.soc) + "% → " + Math.round(Hybrid.evPercent()) + "%" : "—", new MonitorView.Hit() { public void run() { gauge(); } }));
        if (pairs.length() > 0) o.add(row(s, "Quitar las correcciones", null, "" + pairs.split(",").length, new MonitorView.Hit() { public void run() {
            prefs.edit().remove("hv_gauge").apply();
            Hybrid.loadGauge("");
            v.invalidate();
        }}));

        s = "Cuándo avisa cada dato";
        for (final Obd.Sensor x : ObdDialogs.alertSensors(prefs)) {
            if (x == Obd.FUEL && Hybrid.active) continue;         // this car does not give the fuel level
            o.add(row(s, x == Obd.VOLT ? "Batería de 12 V" : x.label, null, ObdDialogs.limits(x), new MonitorView.Hit() { public void run() { dialogs.editAlert(x); } }));
        }

        s = "Mi página";
        o.add(row(s, "Volver a las tarjetas de ejemplo", null, "↻", new MonitorView.Hit() { public void run() { MyCards.load(MyCards.DEFAULT); cardsChanged(); dialogs.toast("Listo"); } }));

        s = "Otros";
        o.add(toggle(s, "Uso las luces en AUTO", "Cualquier luz encendida cuenta como faros. Apágalo si mueves el interruptor a mano: así se distinguen las luces de posición", "hv_auto_lights", true));
        final String[] keys = {"auto", "metric", "us", "uk"}, names = {I18n.t("Automáticas"), I18n.t("Métricas"), I18n.t("EE. UU."), I18n.t("Reino Unido")};
        final int cur = Math.max(0, java.util.Arrays.asList(keys).indexOf(prefs.getString("obd_units", "auto")));
        o.add(row(s, "Unidades", null, names[cur], new MonitorView.Hit() { public void run() {
            new TB(MonitorActivity.this, Main.dlg()).raw().setTitle(I18n.t("Unidades")).setSingleChoiceItems(names, cur, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                d.dismiss();
                prefs.edit().putString("obd_units", keys[w]).apply();
                Units.load(prefs);
                v.invalidate();
            }}).setNegativeButton(I18n.t("Cancelar"), null).show();
        }}));
        o.add(row(s, "Consumo eléctrico", null, Units.EV[Units.ev], new MonitorView.Hit() { public void run() {
            choose("Consumo eléctrico", Units.EV, Units.ev, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { prefs.edit().putInt("ev_use", w).apply(); } });
        }}));
        final String[] fk = {"kml", "l100", "auto"}, fn = {"km/L", "L/100 km", I18n.t("Según «Unidades»")};
        final int fc = Math.max(0, java.util.Arrays.asList(fk).indexOf(prefs.getString("fuel_use", "kml")));
        o.add(row(s, "Consumo de gasolina", null, fn[fc], new MonitorView.Hit() { public void run() {
            choose("Consumo de gasolina", fn, fc, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { prefs.edit().putString("fuel_use", fk[w]).apply(); } });
        }}));
        o.add(row(s, "Borrar códigos de falla", "Anótalos antes: no se puede deshacer", null, new MonitorView.Hit() { public void run() {
            if (Obd.status != Obd.LIVE) dialogs.toast("Esperando datos del auto");
            else if (Hybrid.kmh > 0) dialogs.toast("Detén el auto para borrar los códigos");
            else dialogs.confirmClear();
        }}));

        s = "Explicar códigos con IA";
        final String[] pr = DtcInfo.preset(this);
        o.add(row(s, "Proveedor", null, I18n.t(pr[1]), new MonitorView.Hit() { public void run() { dialogs.pickProvider(); } }));
        o.add(row(s, "API key", "La tuya: cada consulta la cobra tu proveedor", ObdDialogs.mask(prefs.getString("ai_key", "")), new MonitorView.Hit() { public void run() { dialogs.askKey(); } }));
        if ("custom".equals(pr[0])) o.add(row(s, "Dirección de la API", null, DtcInfo.baseUrl(this), new MonitorView.Hit() { public void run() { dialogs.askUrl(); } }));
        o.add(row(s, "Modelo", null, DtcInfo.model(this).length() > 0 ? DtcInfo.model(this) : I18n.t("elegir…"), new MonitorView.Hit() { public void run() { dialogs.pickModel(); } }));
        String car = prefs.getString("obd_vehicle", "");
        o.add(row(s, "Tu vehículo (para la IA)", null, car.length() > 0 ? car : "—", new MonitorView.Hit() { public void run() { dialogs.askVehicle(); } }));
        o.add(toggle(s, "Enviar el VIN a la IA", "Identifica tu auto de forma única. Apagado por defecto", "obd_ai_vin", false));
        o.add(row(s, "Probar la IA", null, "▶", new MonitorView.Hit() { public void run() { dialogs.testAi(); } }));
        return o;
    }

    private void choose(String title, String[] names, int cur, final DialogInterface.OnClickListener save) {
        new TB(this, Main.dlg()).raw().setTitle(I18n.t(title)).setSingleChoiceItems(names, cur, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            d.dismiss();
            save.onClick(d, w);
            Units.load(prefs);
            v.invalidate();
        }}).setNegativeButton(I18n.t("Cancelar"), null).show();
    }

    /** The driver types what the dashboard shows; it is paired with the real charge of this moment. */
    @Override public void gauge() {
        if (!Hybrid.fresh(android.os.SystemClock.elapsedRealtime()) || Float.isNaN(Hybrid.soc)) { dialogs.toast("Esperando datos del auto"); return; }
        final float real = Hybrid.soc;
        dialogs.askText(I18n.t("% de batería en el tablero del auto") + "  (" + I18n.t("Carga real") + " " + Math.round(real) + "%)", "", "" + Math.round(Hybrid.evPercent()), new ObdDialogs.TextCb() { public void on(String x) {
            float d;
            try { d = Float.parseFloat(x.replace("%", "").trim().replace(',', '.')); } catch (Throwable e) { d = -1; }
            if (d < 0 || d > 100) { dialogs.toast("Escribe un número"); return; }
            if (Obd.isDemo(prefs.getString("obd_addr", ""))) { dialogs.toast("Con el auto simulado no se guarda"); return; }
            String old = prefs.getString("hv_gauge", ""), all = (old.length() > 0 ? old + "," : "") + String.format(java.util.Locale.US, "%.1f:%.0f", real, d);
            String[] p = all.split(",");
            if (p.length > 8) all = all.substring(all.indexOf(',') + 1);
            prefs.edit().putString("hv_gauge", all).apply();
            Hybrid.loadGauge(all);
            v.invalidate();
        }});
    }

    @Override public void menu() {
        String[] items = {I18n.t("Elegir escáner"), I18n.t("Gráficos en vivo"), I18n.t("Viajes guardados"), I18n.t("Abrir StradaOS completo"), I18n.t("Desconectar escáner y salir")};
        new TB(this, Main.dlg()).raw().setTitle(I18n.t("Menú")).setItems(items, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            if (w == 0) dialogs.pickAdapter();
            else if (w == 1) startActivity(new Intent(MonitorActivity.this, ObdActivity.class).putExtra("chart", "hv_kw"));
            else if (w == 2) history();
            else if (w == 3) startActivity(new Intent(MonitorActivity.this, Main.class));
            else { prefs.edit().putBoolean("obd_on", false).apply(); ObdService.stop(MonitorActivity.this); finish(); }
        }}).setNegativeButton(I18n.t("Cancelar"), null).show();
    }

    private void history() {
        final List<Trip> all = Trip.read(Obd.tripsFile(this));
        if (all.isEmpty()) { dialogs.toast("Todavía no hay viajes guardados"); return; }
        String[] items = new String[all.size()];
        for (int i = 0; i < items.length; i++) {
            Trip t = all.get(i);
            items[i] = new java.text.SimpleDateFormat("MM/dd HH:mm", I18n.num).format(new java.util.Date(t.start)) + "  ·  "
                + String.format(I18n.num, "%.1f ", Units.to("km", (float) t.km)) + Units.unit("km") + "  ·  " + MonitorView.time(t.seconds());
        }
        new TB(this, Main.dlg()).raw().setTitle(I18n.t("Viajes guardados")).setItems(items, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            v.summary = all.get(w);
            v.invalidate();
        }}).setNegativeButton(I18n.t("Cancelar"), null).show();
    }
}
