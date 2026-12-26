package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * The whole monitor, drawn in one view. Seven desks: energy flow, the driver's own page, driving (PHEV), hybrid battery,
 * health (faults), every other reading of the car and settings; plus the summary of a trip.
 */
class MonitorView extends View {
    static final int RED = 0xFFFF4D5E, YELLOW = EnergyScene.OUT, BLUE = EnergyScene.IN, GREEN = EnergyScene.EV, FUEL = EnergyScene.FUEL;
    private static final int BG = 0xFF050910, TEXT = 0xFFF2F7FF, SOFT = 0xFF8FA3BD, LINE = 0x2E7FB2E6, GLASS = 0x147FB2E6, CYAN = 0xFF35C8FF;
    private static final String[] DESKS = {"Energía", "Conducción", "Batería EV", "Diagnóstico", "Lecturas", "Ajustes", "Mi página"};
    static final int MINE = Obd.DESK_MINE;
    /** The desks as they stand in the menu. */
    static final int[] ORDER = {0, MINE, 1, 2, 3, 4, 5};

    /** What a touch does. */
    interface Hit { void run(); }
    private static final class Zone { final RectF r = new RectF(); Hit hit; }
    interface Host { void menu(); void trips(); void language(); void desk(int d); void code(String code); void chart(String key); void scan(); void closeTrip(); void gauge(); void card(int at); List<Row> settings(); }

    /** A line of the settings desk; «on» = switch, null = opens something. */
    static final class Row {
        final String section, title, sub, value;
        final Boolean on;
        final Hit hit;
        Row(String section, String title, String sub, String value, Boolean on, Hit hit) { this.section = section; this.title = title; this.sub = sub; this.value = value; this.on = on; this.hit = hit; }
    }

    /** The trip on screen instead of the live data; null = live. */
    Trip summary;
    int padL, padR, padT, desk;
    float scroll;
    private float scrollMax;
    Host host;

    private final List<Zone> zones = new ArrayList<Zone>();
    private final EnergyScene scene = new EnergyScene();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path path = new Path();
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL), medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final float[] hv = new float[Obd.Sensor.LONG];
    private final long[] ht = new long[Obd.Sensor.LONG];
    private float u;            // size of one design unit; the short side is 600 units
    private float needle;       // the power ring follows the reading smoothly
    private boolean live, wide;
    private long now;

    MonitorView(Context c) { super(c); }

    private static String n1(double v) { return String.format(I18n.num, "%.1f", v); }
    private static String t(String s) { return I18n.t(s); }
    private static String temp(float c) { return Math.round(Units.to("°C", c)) + " " + Units.unit("°C"); }

    static String time(double seconds) {
        long s = Math.round(seconds);
        return s < 3600 ? String.format(I18n.num, "%d:%02d", s / 60, s % 60) : String.format(I18n.num, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    static String clock(long ms) { return new java.text.SimpleDateFormat("HH:mm", I18n.num).format(new Date(ms)); }

    void tap(float x, float y) {
        for (int i = zones.size() - 1; i >= 0; i--) if (zones.get(i).r.contains(x, y)) { zones.get(i).hit.run(); return; }
    }

    void scrollBy(float d) { scroll = Math.max(0, Math.min(scrollMax, scroll + d)); invalidate(); }

    private void zone(float x, float y, float w, float h, Hit hit) {
        Zone z = new Zone();
        z.r.set(x, y, x + w, y + h);
        z.hit = hit;
        zones.add(z);
    }

    @Override protected void onDraw(Canvas c) {
        zones.clear();
        c.drawColor(BG);
        float w = getWidth() - padL - padR, h = getHeight() - padT;
        if (w <= 0 || h <= 0) return;
        wide = w > h;
        u = Math.min(w, h) / 600f;
        now = android.os.SystemClock.elapsedRealtime();
        live = Obd.running() && Hybrid.fresh(now);
        float x = padL + 16 * u, y = padT + 12 * u;
        w -= 32 * u;
        h -= 24 * u;
        if (summary != null) { drawSummary(c, summary, x, y, w, h); return; }
        if (wide) { nav(c, x, y, 78 * u, h, true); x += 92 * u; w -= 92 * u; }
        else { nav(c, x, y + h - 78 * u, w, 78 * u, false); h -= 90 * u; }
        header(c, x, y, w);
        y += 60 * u;
        h -= 60 * u;
        if (desk < 3 || desk == MINE) scrollMax = 0;
        if (desk == 0) flowDesk(c, x, y, w, h);
        else if (desk == 1) driveDesk(c, x, y, w, h);
        else if (desk == 2) batteryDesk(c, x, y, w, h);
        else if (desk == 3) healthDesk(c, x, y, w, h);
        else if (desk == 4) dataDesk(c, x, y, w, h);
        else if (desk == MINE) mineDesk(c, x, y, w, h);
        else settingsDesk(c, x, y, w, h);
        if (scroll > scrollMax) scroll = scrollMax;
        if ((desk == 0 || desk == MINE) && live) postInvalidateDelayed(33);
    }

    // ── frame ──

    private void header(Canvas c, float x, float y, float w) {
        int m = live ? Hybrid.mode : 3, col = m == 1 ? GREEN : m == 0 ? EnergyScene.HV : m == 2 ? YELLOW : SOFT;
        r.set(x, y, x + 92 * u, y + 48 * u);
        fill(c, r, 24, EnergyScene.alpha(col, .16f));
        edge(c, r, 24, col, 2);
        text(c, m == 1 ? "EV" : m == 0 ? "HV" : m == 2 ? "CHG" : "—", x + 46 * u, y + 34 * u, 28, col, 2, Paint.Align.CENTER, 84 * u);
        float b = x + w;
        b = button(c, b, y, 0, new Hit() { public void run() { host.menu(); } });
        b = button(c, b, y, 1, new Hit() { public void run() { host.trips(); } });
        b = button(c, b, y, 2, new Hit() { public void run() { host.language(); } });
        String st = !Obd.running() ? t("Monitor apagado") : live ? (wide ? t(Hybrid.engineRpm > 0 ? "Motor encendido" : "Motor apagado") : "")
            : Obd.statusMsg.length() > 0 && Obd.status != Obd.LIVE ? t(Obd.statusMsg) : t(Obd.status == Obd.LIVE ? "Leyendo…" : "Conectando…");
        boolean time = wide || st.length() == 0;
        if (time) text(c, clock(System.currentTimeMillis()), b - 6 * u, y + 34 * u, 27, TEXT, 0, Paint.Align.RIGHT, 100 * u);
        float l = x + 108 * u, room = b - (time ? 100 * u : 6 * u) - l;
        if (desk != 0 && live) text(c, t(DESKS[desk]), l, y + 34 * u, 25, TEXT, 1, Paint.Align.LEFT, room);
        else text(c, st, l, y + 32 * u, 20, live ? SOFT : YELLOW, 0, Paint.Align.LEFT, room);
    }

    /** A round button ending at «right»: 0 = menu, 1 = trips, 2 = language. Returns where the next one ends. */
    private float button(Canvas c, float right, float y, int kind, Hit hit) {
        float w = (kind == 2 ? 74 : 54) * u, x = right - w, cx = x + w / 2, cy = y + 24 * u;
        r.set(x, y, right, y + 48 * u);
        fill(c, r, 24, GLASS);
        edge(c, r, 24, LINE, 1.5f);
        if (kind == 0) for (int i = -1; i <= 1; i++) { paint(TEXT); c.drawCircle(cx + i * 11 * u, cy, 3 * u, p); }
        else if (kind == 1) for (int i = -1; i <= 1; i++) line(c, cx - 11 * u, cy + i * 8 * u, cx + (i == 1 ? 3 : 11) * u, cy + i * 8 * u, TEXT, 2.6f);
        else text(c, "zh".equals(I18n.lang) ? "EN" : "中文", cx, cy + 8 * u, 21, TEXT, 1, Paint.Align.CENTER, w - 12 * u);
        zone(x, y - 8 * u, w + 6 * u, 62 * u, hit);
        return x - 8 * u;
    }

    private void nav(Canvas c, float x, float y, float w, float h, boolean column) {
        r.set(x, y, x + w, y + h);
        fill(c, r, 22, GLASS);
        edge(c, r, 22, LINE, 1.5f);
        int n = DESKS.length;
        float cw = column ? w : w / n, ch = column ? h / n : h;
        for (int i = 0; i < n; i++) {
            final int d = ORDER[i];
            float cx = x + (column ? 0 : i * cw) + cw / 2, cy = y + (column ? i * ch : 0) + ch / 2;
            boolean on = d == desk;
            int col = on ? CYAN : SOFT;
            if (on) { r.set(cx - 35 * u, cy - 35 * u, cx + 35 * u, cy + 35 * u); fill(c, r, 18, 0x2435C8FF); }
            icon(c, d, cx, cy - 9 * u, col);
            text(c, t(DESKS[d]), cx, cy + 25 * u, 15.5f, col, on ? 1 : 0, Paint.Align.CENTER, cw - 8 * u);
            if (d == 3 && faults() > 0) { paint(RED); c.drawCircle(cx + 20 * u, cy - 24 * u, 11 * u, p); text(c, "" + faults(), cx + 20 * u, cy - 18.5f * u, 15, 0xFFFFFFFF, 1, Paint.Align.CENTER, 18 * u); }
            zone(x + (column ? 0 : i * cw), y + (column ? i * ch : 0), cw, ch, new Hit() { public void run() { host.desk(d); } });
        }
    }

    private void icon(Canvas c, int i, float x, float y, int col) {
        path.rewind();
        if (i == 0) {
            path.moveTo(x + 3 * u, y - 14 * u); path.lineTo(x - 9 * u, y + 2 * u); path.lineTo(x - 1 * u, y + 2 * u);
            path.lineTo(x - 3 * u, y + 14 * u); path.lineTo(x + 9 * u, y - 2 * u); path.lineTo(x + 1 * u, y - 2 * u); path.close();
        } else if (i == 1) {
            r.set(x - 13 * u, y - 11 * u, x + 13 * u, y + 15 * u);
            pen(col, 2.4f); c.drawArc(r, 160, 220, false, p);
            path.moveTo(x, y + 2 * u); path.lineTo(x + 7 * u, y - 5 * u);
        } else if (i == 2) {
            r.set(x - 14 * u, y - 8 * u, x + 11 * u, y + 9 * u);
            edge(c, r, 4, col, 2.4f);
            line(c, x + 14.5f * u, y - 3 * u, x + 14.5f * u, y + 4 * u, col, 3);
            line(c, x - 8 * u, y - 2 * u, x - 8 * u, y + 3 * u, col, 3.4f); line(c, x - 2 * u, y - 2 * u, x - 2 * u, y + 3 * u, col, 3.4f);
            return;
        } else if (i == 3) {
            path.moveTo(x - 15 * u, y + 1 * u); path.lineTo(x - 7 * u, y + 1 * u); path.lineTo(x - 3 * u, y - 11 * u);
            path.lineTo(x + 3 * u, y + 11 * u); path.lineTo(x + 7 * u, y + 1 * u); path.lineTo(x + 15 * u, y + 1 * u);
        } else if (i == MINE) {
            for (int k = 0; k < 5; k++) {
                double a = -Math.PI / 2 + k * Math.PI * .8;       // a star in one line
                float q = x + 15 * u * (float) Math.cos(a), b = y + 1 * u + 15 * u * (float) Math.sin(a);
                if (k == 0) path.moveTo(q, b); else path.lineTo(q, b);
            }
            path.close();
        } else if (i == 5) {
            for (int k = -1; k <= 1; k++) {
                float b = y + k * 9 * u, q = x + (k == 0 ? 6 : -6) * u;
                line(c, x - 14 * u, b, x + 14 * u, b, col, 2.2f);
                paint(BG); c.drawCircle(q, b, 5 * u, p);
                pen(col, 2.2f); c.drawCircle(q, b, 4 * u, p);
            }
            return;
        } else {
            for (int k = 0; k < 4; k++) { float a = x + (k % 2 == 0 ? -12 : 2) * u, b = y + (k < 2 ? -12 : 2) * u; r.set(a, b, a + 10 * u, b + 10 * u); edge(c, r, 2.5f, col, 2.2f); }
            return;
        }
        pen(col, 2.4f);
        c.drawPath(path, p);
    }

    static int faults() {
        java.util.TreeSet<String> all = new java.util.TreeSet<String>(Obd.dtcs);
        all.addAll(Obd.pending);
        for (Ecus.Ecu e : Ecus.ALL) for (Ecus.Fault f : e.faults) all.add(f.code);
        return all.size();
    }

    // ── desk 0: energy flow ──

    private void flowDesk(Canvas c, float x, float y, float w, float h) {
        float strip = wide ? 104 * u : 226 * u, sh = h - strip - 10 * u;
        scene.low = recent(Obd.VOLT, 60000) && charging12();
        if (wide) {
            float gauge = 262 * u;
            c.save();
            c.clipRect(x - 20 * u, y - 70 * u, x + w + 20 * u, y + sh + 4 * u);           // the light stays above the cards
            scene.draw(c, x + gauge * .80f, y - 10 * u, w - gauge * .80f, sh + 12 * u, u, false, live, now);
            c.restore();
            ring(c, x + gauge / 2 - 6 * u, y + sh / 2 + 4 * u, 118 * u);
        } else {
            float top = 250 * u;
            c.save();
            c.clipRect(x - 20 * u, y - 70 * u, x + w + 20 * u, y + sh + 4 * u);           // the light stays above the cards
            scene.draw(c, x, y + top - 20 * u, w, sh - top + 16 * u, u, true, live, now);
            c.restore();
            ring(c, x + w / 2, y + top / 2 + 4 * u, 112 * u);
        }
        tyreTags(c, x, w);
        // the number the driver looks for, over the battery line
        float kw = live ? Hybrid.kw : 0;
        boolean in = kw < -Hybrid.REST_KW, out = kw > Hybrid.REST_KW;
        int col = in ? BLUE : out ? YELLOW : SOFT;
        float lx = scene.labelX, ly = scene.labelY - (wide ? 34 : 150) * u;
        if (wide) ly = Math.max(ly, y + 64 * u);
        String num = live ? n1(Math.abs(kw)) : "—";
        text(c, num, lx, ly, 66, live ? TEXT : SOFT, 0, Paint.Align.CENTER, 230 * u);
        float nw = tx.measureText(num);
        text(c, "kW", lx + nw / 2 + 8 * u, ly, 24, SOFT, 0, Paint.Align.LEFT, 60 * u);
        if (in || out) pill(c, lx, ly + 28 * u, t(out ? "Sale" : "Entra") + " · " + peer(), col);
        if (live) {
            if (Hybrid.engineRpm > 0) text(c, Math.round(Hybrid.engineRpm) + " rpm", scene.engX, scene.engY, 20, FUEL, 1, Paint.Align.CENTER, 150 * u);
            if (!Float.isNaN(Hybrid.soc)) {
                text(c, Math.round(Hybrid.evPercent()) + "%", scene.batX + (in ? 11 * u : 0), scene.batY + 10 * u, 34, 0xFFFFFFFF, 2, Paint.Align.CENTER, 120 * u);
                if (in) bolt(c, scene.batX + 11 * u - tx.measureText(Math.round(Hybrid.evPercent()) + "%") / 2 - 15 * u, scene.batY - 2 * u, 15 * u, 0xFFFFFFFF);
            }
        }
        if (live && scene.low) {
            float a12 = amp12();
            text(c, "12V" + (Float.isNaN(a12) ? "" : "  " + Math.round(a12 * Obd.VOLT.value) + " W"), scene.lowX + (wide ? 16 : 34) * u, scene.lowY + (wide ? -12 : 8) * u, 20, EnergyScene.LOW, 1, Paint.Align.LEFT, 130 * u);
        }
        if (!Obd.dtcs.isEmpty()) banner(c, wide ? x + 104 * u : x, wide ? y - 59 * u : y + h - strip - 62 * u, wide ? w - 440 * u : w, Obd.dtcs.get(0));

        float g = 10 * u, sy = y + h - strip;
        boolean tp = live && !Float.isNaN(Hybrid.tempMax), v12 = recent(Obd.VOLT, 60000), cool = recent(Obd.COOLANT, 60000);
        Trip tr = Trip.cur;
        String[][] a = {
            {t("Batería híbrida"), live ? Math.round(Hybrid.volts) + " V  " + String.format(I18n.num, "%+.0f A", Hybrid.amps) : "—", tp ? temp(Hybrid.tempMax) : ""},
            {t("Autonomía EV"), live && !Float.isNaN(Hybrid.soc) ? "≈ " + range() : "—", live && !Float.isNaN(Hybrid.soc) ? Math.round(Hybrid.evPercent()) + "% EV" : ""},
            {t("Batería de 12 V"), v12 ? n1(Obd.VOLT.value) + " V" : "—", v12 ? voltState() : ""},
            {t("Refrigerante"), cool ? temp(Obd.COOLANT.value) : "—", cool ? coolState() : ""},
            {t("Este viaje"), tr == null ? "—" : n1(Units.to("km", (float) tr.km)) + " " + Units.unit("km"), tr == null ? "" : time(tr.seconds())},
            {t("Energía del viaje"), tr == null ? "—" : "↑" + FlowView.energy(tr.outWh), tr == null ? "" : "↓" + FlowView.energy(tr.inWh)}};
        int[] cs = {tempColor(), GREEN, voltColor(), coolColor(), SOFT, BLUE};
        float left = live ? Hybrid.hoursToFull() : Float.NaN;
        if (!Float.isNaN(left)) {
            a[1] = new String[]{t("Cargando") + "  ·  ≈ " + range(), Math.round(Hybrid.evPercent()) + "%", t("Carga completa en") + " ≈ " + hours(left)};
        }
        int n = 6, cols = wide ? 6 : 3;
        float cw = (w - (cols - 1) * g) / cols, ch = wide ? strip : (strip - g) / 2;
        for (int i = 0; i < n; i++) {
            float cx = x + i % cols * (cw + g), cyy = sy + i / cols * (ch + g);
            panel(c, cx, cyy, cw, ch, cs[i]);
            text(c, a[i][0], cx + 14 * u, cyy + 27 * u, 16.5f, SOFT, 0, Paint.Align.LEFT, cw - 24 * u);
            text(c, a[i][1], cx + 14 * u, cyy + 62 * u, 27, a[i][1].equals("—") ? SOFT : i == 5 ? YELLOW : TEXT, 0, Paint.Align.LEFT, cw - 24 * u);
            if (i == 2 && v12 && charging12() || i == 1 && !Float.isNaN(left)) bolt(c, cx + cw - 24 * u, cyy + 52 * u, 15 * u, cs[i]);
            text(c, a[i][2], cx + 14 * u, cyy + 90 * u, i == 5 ? 22 : 18, cs[i], i == 5 ? 0 : 1, Paint.Align.LEFT, cw - 24 * u);
        }
    }

    /** Hours as h:mm, to the nearest five minutes. */
    static String hours(float h) { int m = Math.round(h * 12) * 5; return m / 60 + ":" + (m % 60 < 10 ? "0" : "") + m % 60; }

    private static String evUse(double wh) { String[] a = Units.ev(wh); return a[0] + " " + a[1]; }

    private static String range() { return Math.round(Units.to("km", (float) (Hybrid.evKwh() * 1000 / Trip.wattHoursPerKm()))) + " " + Units.unit("km"); }

    /** Pressure and temperature beside each wheel, joined to it by a thin line. Nothing until the car has sent them. */
    private void tyreTags(Canvas c, float x, float w) {
        if (!live) return;
        // from the wheel to the middle of its tag, in units: outside the car, away from the flow and the numbers
        float[][] d = wide ? new float[][]{{92, 22}, {-22, -98}, {98, 38}, {150, -112}} : new float[][]{{98, 22}, {-14, -92}, {62, 74}, {-118, 6}};
        float tw = 92 * u, th = 46 * u;
        for (int i = 0; i < 4; i++) {
            float q = Extras.psi[i], deg = Extras.tyreC[i];
            if (Float.isNaN(q)) continue;
            int col = q < Extras.FLAT ? RED : q < Extras.LOW ? YELLOW : GREEN;
            float wx = scene.wheelX[i], wy = scene.wheelY[i];
            float cx = Math.max(x + tw / 2, Math.min(x + w - tw / 2, wx + d[i][0] * u)), cy = wy + d[i][1] * u;
            line(c, wx, wy, cx, cy, EnergyScene.alpha(col, .45f), 1.4f);
            paint(col); c.drawCircle(wx, wy, 3 * u, p);
            r.set(cx - tw / 2, cy - th / 2, cx + tw / 2, cy + th / 2);
            fill(c, r, 11, 0xE6080E18);
            fill(c, r, 11, EnergyScene.alpha(col, col == GREEN ? .06f : .22f));
            edge(c, r, 11, EnergyScene.alpha(col, col == GREEN ? .45f : .95f), 1.5f);
            String v = String.valueOf(Math.round(q));
            boolean hasT = !Float.isNaN(deg);
            text(c, v, cx - tw / 2 + 10 * u, cy + 9 * u, 25, col == GREEN ? TEXT : col, 1, Paint.Align.LEFT, 40 * u);
            float vw = tx.measureText(v);
            text(c, "psi", cx - tw / 2 + 13 * u + vw, cy + (hasT ? -4 : 9) * u, 13, SOFT, 0, Paint.Align.LEFT, 34 * u);
            if (hasT) text(c, Math.round(Units.to("°C", deg)) + "°", cx - tw / 2 + 13 * u + vw, cy + 14 * u, 16, SOFT, 0, Paint.Align.LEFT, 40 * u);
        }
    }

    /** Speed inside a ring that shows the battery power: right = out, left = in. */
    private void ring(Canvas c, float x, float y, float rad) {
        Trip tr = Trip.cur;
        float kw = live ? Hybrid.kw : 0, full = tr != null && Math.max(tr.maxOut, tr.maxIn) > 40 ? 100 : 40;
        needle += (kw - needle) * .25f;
        r.set(x - rad, y - rad, x + rad, y + rad);
        pen(0x227FB2E6, 12); c.drawArc(r, 135, 270, false, p);
        for (int i = 0; i <= 8; i++) {
            double a = Math.toRadians(135 + i * 270 / 8.0);
            float q = rad - 17 * u, z = rad - (i == 4 ? 30 : 24) * u;
            line(c, x + q * (float) Math.cos(a), y + q * (float) Math.sin(a), x + z * (float) Math.cos(a), y + z * (float) Math.sin(a), i == 4 ? TEXT : 0x668FB4E0, 2);
        }
        float sweep = Math.max(-135, Math.min(135, needle / full * 135));
        int col = sweep < 0 ? BLUE : YELLOW;
        if (Math.abs(sweep) > .5f) {
            pen(EnergyScene.alpha(col, .14f), 34); c.drawArc(r, 270, sweep, false, p);
            pen(EnergyScene.alpha(col, .30f), 20); c.drawArc(r, 270, sweep, false, p);
            pen(col, 10); c.drawArc(r, 270, sweep, false, p);
        }
        text(c, live ? I18n.integer(Math.round(Units.to("km/h", Hybrid.kmh))) : "—", x, y + 28 * u, 88, live ? TEXT : SOFT, 0, Paint.Align.CENTER, rad * 1.5f);
        text(c, Units.unit("km/h"), x, y + 58 * u, 20, SOFT, 0, Paint.Align.CENTER, rad);
        text(c, "-" + Math.round(full), x - rad * .60f, y + rad * .95f, 15, BLUE, 0, Paint.Align.CENTER, 50 * u);
        text(c, "+" + Math.round(full) + " kW", x + rad * .64f, y + rad * .95f, 15, YELLOW, 0, Paint.Align.CENTER, 70 * u);
    }

    private void pill(Canvas c, float cx, float cy, String s, int col) {
        set(18, 1);
        float w = tx.measureText(s) + 30 * u;
        r.set(cx - w / 2, cy - 16 * u, cx + w / 2, cy + 16 * u);
        fill(c, r, 16, 0xCC070C15);
        fill(c, r, 16, EnergyScene.alpha(col, .18f));
        edge(c, r, 16, EnergyScene.alpha(col, .7f), 1.5f);
        text(c, s, cx, cy + 6.5f * u, 18, col, 1, Paint.Align.CENTER, w);
    }

    private void banner(Canvas c, float x, float y, float w, String code) {
        r.set(x, y, x + w, y + 46 * u);
        fill(c, r, 14, 0xFF2A0A12);
        edge(c, r, 14, RED, 2);
        text(c, "⚠ " + code + "  " + describe(code), x + 16 * u, y + 31 * u, 20, 0xFFFFFFFF, 1, Paint.Align.LEFT, w - 32 * u);
        zone(x, y, w, 46 * u, new Hit() { public void run() { host.desk(3); } });
    }

    private static String peer() {
        switch (Hybrid.flow()) {
            case Hybrid.TO_CAR: return t("Accesorios");
            case Hybrid.FROM_BRAKES: return t("Frenado");
            case Hybrid.FROM_ENGINE: return t("Motor");
            case Hybrid.FROM_CHARGER: return t("Cargador");
            default: return t("Motor eléctrico");
        }
    }

    // ── the driver's own page ──

    private void mineDesk(Canvas c, float x, float y, float w, float h) {
        float g = 10 * u, top = 50 * u;
        power(c, x, y, w, top);
        y += top + g;
        h -= top + g;
        float rad;
        if (wide) {
            rad = Math.min(w * .165f, h * .46f);
            speed(c, x + rad + 4 * u, y + h / 2, rad);
            x += 2 * rad + 22 * u;
            w -= 2 * rad + 22 * u;
        } else {
            rad = 112 * u;
            speed(c, x + w / 2, y + rad + 8 * u, rad);
            y += 2 * rad + 20 * u;
            h -= 2 * rad + 20 * u;
        }
        final List<String> ids = MyCards.mine;
        int n = Math.min(MyCards.MAX, ids.size() + 1), cols = n <= 4 ? 2 : n <= 9 || !wide ? 3 : 4, rows = (n + cols - 1) / cols;
        float cw = (w - (cols - 1) * g) / cols, ch = (h - (rows - 1) * g) / rows;
        for (int i = 0; i < n; i++) {
            final int at = i;
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (ch + g), m = cy + ch / 2, big = Math.min(52, ch / u * .36f), sm = Math.min(18, ch / u * .15f);
            zone(cx, cy, cw, ch, new Hit() { public void run() { host.card(at); } });
            r.set(cx, cy, cx + cw, cy + ch);
            if (i >= ids.size()) {                          // room for one more
                edge(c, r, 20, LINE, 1.4f);
                line(c, cx + cw / 2 - 11 * u, m, cx + cw / 2 + 11 * u, m, SOFT, 2.6f);
                line(c, cx + cw / 2, m - 11 * u, cx + cw / 2, m + 11 * u, SOFT, 2.6f);
                continue;
            }
            String id = ids.get(i), v[] = MyCards.value(id, live, now);
            int col = cardColor(id, v != null);
            fill(c, r, 20, 0xFF0A1320);
            fill(c, r, 20, EnergyScene.alpha(col, .06f));
            edge(c, r, 20, EnergyScene.alpha(col, .75f), 2);
            text(c, t(MyCards.label(id)), cx + cw / 2, cy + ch * .22f, sm, v == null ? SOFT : col, 1, Paint.Align.CENTER, cw - 20 * u);
            text(c, v == null ? "—" : v[0], cx + cw / 2, cy + ch * .47f + big * .36f * u, big, v == null ? SOFT : TEXT, 1, Paint.Align.CENTER, cw - 20 * u);
            if (v != null) text(c, v[1], cx + cw / 2, cy + ch * .87f, sm, SOFT, 0, Paint.Align.CENTER, cw - 20 * u);
        }
    }

    private int cardColor(String id, boolean has) {
        if (!has) return 0xFF4A5C75;
        if (id.equals("v12") || id.equals("a12") || id.equals("w12")) return voltColor();
        if (id.equals("water")) return coolColor();
        if (id.equals("tmax") || id.equals("tmin")) return tempColor();
        if (id.equals("kw") || id.equals("motor") || id.equals("amps")) { float k = id.equals("motor") ? Hybrid.motorKw : Hybrid.kw; return k < -Hybrid.REST_KW ? BLUE : k > Hybrid.REST_KW ? YELLOW : CYAN; }
        if (id.equals("out")) return YELLOW;
        if (id.equals("in") || id.equals("regen")) return BLUE;
        if (id.equals("ev") || id.equals("range") || id.equals("allrange") || id.equals("kwh") || id.equals("soc")) return Hybrid.evPercent() < 10 ? YELLOW : GREEN;
        if (id.equals("mode")) return Hybrid.mode == 1 ? GREEN : Hybrid.mode == 0 ? EnergyScene.HV : YELLOW;
        int k = id.equals("fl") ? 0 : id.equals("fr") ? 1 : id.equals("rl") ? 2 : id.equals("rr") ? 3 : id.equals("low") ? MyCards.lowest() : -1;
        if (id.equals("faults")) return faults() > 0 ? RED : GREEN;
        if (id.equals("cdiff")) { float d = MyCards.cell(2) * 1000; return d >= 100 ? RED : d >= 50 ? YELLOW : GREEN; }
        if (k >= 0) return Extras.psi[k] < Extras.FLAT ? RED : Extras.psi[k] < Extras.LOW ? YELLOW : GREEN;
        return CYAN;
    }

    /** The energy flow in one line. The battery is on the left: power that goes out runs away from it, power that comes in runs to it. */
    private void power(Canvas c, float x, float y, float w, float h) {
        float kw = live ? Hybrid.kw : 0, m = y + h / 2, ev = live ? Hybrid.evPercent() : Float.NaN;
        boolean in = kw < -Hybrid.REST_KW, out = kw > Hybrid.REST_KW;
        int col = in ? BLUE : out ? YELLOW : SOFT, bat = Float.isNaN(ev) ? SOFT : ev < 10 ? RED : ev < 20 ? YELLOW : GREEN;
        r.set(x, y, x + w, y + h);
        fill(c, r, 25, GLASS);
        edge(c, r, 25, EnergyScene.alpha(col, .55f), 1.6f);
        float bw = (wide ? 26 : 17) * u, l = x + 18 * u;
        for (int i = 0; i < 5; i++) {
            r.set(l, m - 10 * u, l + bw, m + 10 * u);
            fill(c, r, 6, ev > i * 20 + 2 ? bat : 0x227FB2E6);
            l += bw + 5 * u;
        }
        text(c, Float.isNaN(ev) ? "—" : Math.round(ev) + "%", l + 5 * u, m + 8 * u, 23, bat, 1, Paint.Align.LEFT, 64 * u);
        l += 74 * u;
        float right = x + w - 20 * u;
        if (wide) {
            String who = in || out ? t(out ? "Sale" : "Entra") + " · " + peer() : "";
            text(c, who, right, m + 7 * u, 19, col, 1, Paint.Align.RIGHT, 210 * u);
            right -= 222 * u;
        }
        text(c, live ? n1(Math.abs(kw)) + " kW" : "—", right, m + 10 * u, 29, live ? TEXT : SOFT, 1, Paint.Align.RIGHT, 124 * u);
        right -= 136 * u;
        float bar = right - l, hh = 9 * u;
        r.set(l, m - hh, right, m + hh);
        fill(c, r, 9, 0x227FB2E6);
        needle += (kw - needle) * .25f;
        // root scale up to 100 kW: small powers of the town can be seen too
        float len = bar * (float) Math.sqrt(Math.min(1, Math.abs(needle) / 100));
        if (!in && !out || len < 2 * hh) return;
        r.set(l, m - hh, l + len, m + hh);
        fill(c, r, 9, EnergyScene.alpha(col, .85f));
        c.save();
        c.clipRect(l + 4 * u, m - hh, l + len - 4 * u, m + hh);
        float step = 26 * u, run = now % 900 / 900f * step, d = in ? -1 : 1;
        for (float q = l - step + (in ? step - run : run); q < l + len + step; q += step) {
            line(c, q - 4 * u * d, m - 5 * u, q + 2 * u * d, m, 0xCC07101C, 2.6f);
            line(c, q - 4 * u * d, m + 5 * u, q + 2 * u * d, m, 0xCC07101C, 2.6f);
        }
        c.restore();
    }

    private void speed(Canvas c, float x, float y, float rad) {
        int skin = !live ? SOFT : Hybrid.mode == 1 ? GREEN : Hybrid.mode == 0 ? EnergyScene.HV : YELLOW;
        float k = live ? Hybrid.kmh : 0, q = rad - 14 * u, sweep = 270 * Math.min(1, k / 160);
        r.set(x - rad, y - rad, x + rad, y + rad);
        pen(EnergyScene.alpha(skin, .55f), 2.4f); c.drawArc(r, 0, 360, false, p);
        r.set(x - q, y - q, x + q, y + q);
        pen(0x227FB2E6, 12); c.drawArc(r, 135, 270, false, p);
        if (sweep > 1) {
            pen(EnergyScene.alpha(CYAN, .2f), 26); c.drawArc(r, 135, sweep, false, p);
            pen(CYAN, 11); c.drawArc(r, 135, sweep, false, p);
        }
        text(c, t("Velocidad"), x, y - rad * .42f, 21, CYAN, 1, Paint.Align.CENTER, rad * 1.2f);
        text(c, live ? I18n.integer(Math.round(Units.to("km/h", k))) : "—", x, y + rad * .27f, rad / u * .72f, live ? TEXT : SOFT, 1, Paint.Align.CENTER, rad * 1.5f);
        text(c, Units.unit("km/h"), x, y + rad * .56f, 21, SOFT, 0, Paint.Align.CENTER, rad);
    }

    // ── desk 1: driving a PHEV ──

    private void driveDesk(Canvas c, float x, float y, float w, float h) {
        Trip tr = Trip.cur;
        boolean s = live && !Float.isNaN(Hybrid.soc);
        float g = 10 * u, tip = 54 * u;
        tip(c, x, y + h - tip, w, tip);
        h -= tip + g;
        // range and power bar
        float hw = wide ? w * .36f : w, hh = wide ? h : 236 * u;
        panel(c, x, y, hw, hh, GREEN);
        float l = x + 20 * u, in = hw - 40 * u;
        text(c, t("Autonomía EV estimada"), l, y + 32 * u, 18, SOFT, 0, Paint.Align.LEFT, in);
        text(c, s ? "≈ " + range() : "—", l, y + 96 * u, 60, s ? TEXT : SOFT, 0, Paint.Align.LEFT, in);
        float by = y + 118 * u;
        bar(c, l, by, in, 14, s ? Hybrid.evPercent() / 100 : 0, GREEN);
        text(c, s ? Math.round(Hybrid.evPercent()) + "% EV" : "—", l, by + 44 * u, 23, GREEN, 1, Paint.Align.LEFT, in * .5f);
        text(c, s ? n1(Hybrid.evKwh()) + " kWh" : "—", x + hw - 20 * u, by + 44 * u, 23, TEXT, 0, Paint.Align.RIGHT, in * .5f);
        text(c, t("Calculada con tu consumo") + ": " + evUse(Trip.wattHoursPerKm()), l, by + 74 * u, 16, SOFT, 0, Paint.Align.LEFT, in);
        if (wide) history(c, l, by + 112 * u, in, y + hh - by - 128 * u, 180000);
        // tiles
        float tx0 = wide ? x + hw + g : x, ty0 = wide ? y : y + hh + g, tw = wide ? w - hw - g : w, th = wide ? h : h - hh - g;
        boolean nowOk = live && Hybrid.engineRpm == 0 && Trip.nowKm > .25, avg = tr != null && tr.evKm > .3;
        double regen = tr != null && tr.outWh > 20 ? tr.brakeWh / tr.outWh * 100 : Double.NaN;
        float[] tank = Extras.lastTank();
        boolean ac = live && !Float.isNaN(Hybrid.acKw), cool = recent(Obd.COOLANT, 60000);
        String[][] v = {
            {t("Consumo EV, último km"), nowOk ? Units.ev(Trip.nowWh / Trip.nowKm)[0] : "—", Units.EV[Units.ev]},
            {t("Consumo EV del viaje"), avg ? Units.ev(tr.evWh / tr.evKm)[0] : "—", Units.EV[Units.ev]},
            {t("Recuperada al frenar"), Double.isNaN(regen) ? "—" : Math.round(regen) + "%", tr == null ? "" : FlowView.energy(tr.brakeWh)},
            {t("Con el motor apagado"), tr == null || tr.km < .05 ? "—" : Math.round(tr.evKm / tr.km * 100) + "%", tr == null ? "" : n1(Units.to("km", (float) tr.evKm)) + " / " + n1(Units.to("km", (float) tr.km)) + " " + Units.unit("km")},
            {t("Climatizador"), ac ? n1(Hybrid.acKw) + " kW" : "—", tr == null ? "" : FlowView.energy(tr.acWh)},
            {t("Motor encendido"), tr == null ? "—" : time(tr.engineS), tr == null ? "" : I18n.t("Arranques") + ": " + Math.round(tr.starts) + (cool ? "  ·  " + temp(Obd.COOLANT.value) : "")},
            {t("Combustible"), Float.isNaN(Extras.fuel) ? "—" : n1(Extras.fuel) + " L", tank == null ? "" : t("Último tanque") + ": " + Units.fuel(tank[0])[0] + " " + Units.fuel(tank[0])[1]},
            {t("Temperatura del sistema eléctrico"), Extras.MOTOR.has() ? temp(Extras.MOTOR.value) : "—", Extras.ICOOL.has() ? t("Refrigerante") + " " + temp(Extras.ICOOL.value) : ""}};
        int hot = !Extras.MOTOR.has() ? SOFT : Extras.MOTOR.value >= 100 ? RED : Extras.MOTOR.value >= 85 ? YELLOW : GREEN;
        int[] cs = {CYAN, CYAN, BLUE, GREEN, EnergyScene.HV, FUEL, FUEL, hot};
        int cols = 2, rows = 4;
        float cw = (tw - g) / cols, ch = (th - (rows - 1) * g) / rows;
        for (int i = 0; i < 8; i++) tile(c, tx0 + i % cols * (cw + g), ty0 + i / cols * (ch + g), cw, ch, v[i][0], v[i][1], v[i][2], cs[i]);
    }

    /** One useful sentence for this moment. */
    private void tip(Canvas c, float x, float y, float w, float h) {
        String s;
        int col = CYAN;
        boolean cool = recent(Obd.COOLANT, 60000);
        if (!live) s = t("Esperando datos del auto");
        else if (!Float.isNaN(Hybrid.tempMax) && Hybrid.tempMax >= 45) { s = t("La batería está caliente: conduce suave y evita cargarla ahora"); col = RED; }
        else if (Hybrid.engineRpm > 0 && cool && Obd.COOLANT.value < 60) { s = t("El motor se está calentando: acelera suave unos minutos"); col = FUEL; }
        else if (Hybrid.mode == 1 && Hybrid.kmh >= 95) { s = t("A esta velocidad conviene el modo HV: guarda la batería para la ciudad"); col = YELLOW; }
        else if (Hybrid.mode == 0 && Hybrid.evPercent() > 15 && Hybrid.kmh > 0 && Hybrid.kmh < 50) { s = t("Hay carga y vas despacio: aquí rinde más el modo EV"); col = GREEN; }
        else if (Hybrid.acKw > 1.5f) { s = t("El climatizador usa mucha energía ahora"); col = EnergyScene.HV; }
        else if (!Float.isNaN(Hybrid.tempMin) && Hybrid.tempMin < 10) s = t("Batería fría: menos autonomía y menos frenado regenerativo");
        else s = t("Todo en orden");
        r.set(x, y, x + w, y + h);
        fill(c, r, 16, EnergyScene.alpha(col, .12f));
        edge(c, r, 16, EnergyScene.alpha(col, .6f), 1.5f);
        paint(col); c.drawCircle(x + 24 * u, y + h / 2, 5 * u, p);
        text(c, s, x + 42 * u, y + h / 2 + 7 * u, 20, TEXT, 0, Paint.Align.LEFT, w - 60 * u);
    }

    // ── desk 2: hybrid battery ──

    private void batteryDesk(Canvas c, float x, float y, float w, float h) {
        boolean s = live && !Float.isNaN(Hybrid.soc);
        float g = 10 * u, cellsH = wide ? 226 * u : 300 * u, top = h - cellsH - g;
        float pw = wide ? 250 * u : w, ph = wide ? top : 190 * u;
        panel(c, x, y, pw, ph, GREEN);
        float rad = Math.min(ph * .36f, 88 * u), rx = wide ? x + pw / 2 : x + 110 * u, ry = y + ph / 2 + 4 * u;
        r.set(rx - rad, ry - rad, rx + rad, ry + rad);
        pen(0x227FB2E6, 12); c.drawArc(r, -90, 360, false, p);
        if (s) {
            pen(EnergyScene.alpha(GREEN, .2f), 26); c.drawArc(r, -90, 3.6f * Hybrid.soc, false, p);
            pen(GREEN, 11); c.drawArc(r, -90, 3.6f * Hybrid.soc, false, p);
        }
        text(c, s ? n1(Hybrid.soc) + "%" : "—", rx, ry + 8 * u, 40, s ? TEXT : SOFT, 0, Paint.Align.CENTER, rad * 1.6f);
        text(c, t("Carga real"), rx, ry + 34 * u, 16, SOFT, 0, Paint.Align.CENTER, rad * 1.4f);
        if (!wide) {
            float l = x + 230 * u, in = w - 246 * u;
            text(c, t("En el tablero"), l, y + 44 * u, 17, SOFT, 0, Paint.Align.LEFT, in);
            text(c, s ? "≈ " + Math.round(Hybrid.evPercent()) + "% EV" : "—", l, y + 78 * u, 30, GREEN, 0, Paint.Align.LEFT, in);
            text(c, t("Energía EV restante"), l, y + 118 * u, 17, SOFT, 0, Paint.Align.LEFT, in);
            text(c, s ? "≈ " + n1(Hybrid.evKwh()) + " kWh" : "—", l, y + 152 * u, 30, TEXT, 0, Paint.Align.LEFT, in);
        }
        boolean tm = live && !Float.isNaN(Hybrid.tempMax), sc = live && !Float.isNaN(Hybrid.socHi) && !Float.isNaN(Hybrid.socLo);
        float hp = Hybrid.health();
        boolean counting = Float.isNaN(hp) && live;
        String[][] v = {
            {t("Potencia"), live ? n1(Math.abs(Hybrid.kw)) + " kW" : "—", live && Math.abs(Hybrid.kw) > Hybrid.REST_KW ? t(Hybrid.kw > 0 ? "Sale" : "Entra") : ""},
            {t("Voltaje y corriente"), live ? Math.round(Hybrid.volts) + " V" : "—", live ? String.format(I18n.num, "%+.1f A", Hybrid.amps) : ""},
            {t("Temperatura"), tm ? temp(Hybrid.tempMax) : "—", tm && !Float.isNaN(Hybrid.tempMin) ? t("Mín.") + " " + temp(Hybrid.tempMin) : ""},
            {t("Carga por celda"), sc ? n1(Hybrid.socHi) + "%" : "—", sc ? t("Mín.") + " " + n1(Hybrid.socLo) + "%" : ""},
            {t("Salud de la batería"), Float.isNaN(hp) ? "—" : "≈ " + Math.round(hp * 100) + "%", counting ? t("Midiendo") + ": " + Math.round(Hybrid.countSpan) + " / " + Math.round(Hybrid.MIN_SPAN) + "%"
                : Float.isNaN(hp) ? "" : n1(Hybrid.bestAh()) + " / " + Math.round(Hybrid.NEW_AH) + " Ah"},
            {t("Energía EV restante"), s ? "≈ " + n1(Hybrid.evKwh()) + " kWh" : "—", s ? "≈ " + Math.round(Hybrid.evPercent()) + "% EV" : ""}};
        int[] cs = {Hybrid.kw < 0 ? BLUE : YELLOW, CYAN, tempColor(), CYAN, Float.isNaN(hp) ? SOFT : hp >= .8f ? GREEN : hp >= .7f ? YELLOW : RED, GREEN};
        zone(x, y, pw, ph, new Hit() { public void run() { host.gauge(); } });
        int cols = 3, rows = 2;
        float gx = wide ? x + pw + g : x, gy = wide ? y : y + ph + g, gw = wide ? w - pw - g : w, gh = wide ? top : Math.min(top - ph - g, 250 * u);
        float cw = (gw - (cols - 1) * g) / cols, ch = (gh - g) / rows;
        for (int i = 0; i < 6; i++) tile(c, gx + i % cols * (cw + g), gy + i / cols * (ch + g), cw, ch, v[i][0], v[i][1], v[i][2], cs[i]);
        zone(gx + 2 * (cw + g), gy + ch + g, cw, ch, new Hit() { public void run() { host.gauge(); } });
        float used = ph + g + gh + g;
        if (!wide && top - used > 90 * u) {
            panel(c, x, y + used, w, top - used, YELLOW);
            history(c, x + 18 * u, y + used + 14 * u, w - 36 * u, top - used - 28 * u, 180000);
        }
        cells(c, x, y + h - cellsH, w, cellsH);
    }

    private void cells(Canvas c, float x, float y, float w, float h) {
        zone(x, y, w, h, new Hit() { public void run() { underLoad = !underLoad; invalidate(); } });
        if (underLoad) { cellLoad(c, x, y, w, h); return; }
        float[] v = Hybrid.cells;
        float lo = 9, hi = 0, sum = 0;
        int il = 0, ih = 0;
        if (v != null) for (int i = 0; i < v.length; i++) {
            sum += v[i];
            if (v[i] < lo) { lo = v[i]; il = i; }
            if (v[i] > hi) { hi = v[i]; ih = i; }
        }
        int mv = Math.round((hi - lo) * 1000), col = v == null ? SOFT : mv >= 100 ? RED : mv >= 50 ? YELLOW : GREEN;
        panel(c, x, y, w, h, col);
        float l = x + 18 * u, in = w - 36 * u;
        text(c, t("Voltaje de las 72 celdas") + "  ⇄", l, y + 30 * u, 18, SOFT, 0, Paint.Align.LEFT, in * .5f);
        if (v == null) { text(c, live ? t("Leyendo…") : "—", x + w / 2, y + h / 2 + 10 * u, 24, SOFT, 0, Paint.Align.CENTER, in); return; }
        text(c, t("Diferencia") + " " + mv + " mV", x + w - 18 * u, y + 30 * u, 20, col, 1, Paint.Align.RIGHT, in * .48f);
        float bot = y + h - 40 * u, bh = bot - y - 50 * u, bw = in / v.length, avg = sum / v.length, span = Math.max(.03f, Math.max(hi - avg, avg - lo)) * 1.15f;
        line(c, l, bot - bh / 2, l + in, bot - bh / 2, 0x448FB4E0, 1.2f);
        for (int i = 0; i < v.length; i++) {
            float f = .5f + (v[i] - avg) / span * .5f;
            int k = i == il ? YELLOW : i == ih ? CYAN : 0xFF2C7FB8;
            r.set(l + i * bw + bw * .14f, bot - bh * Math.max(.03f, f), l + (i + 1) * bw - bw * .14f, bot);
            fill(c, r, 2, i == il || i == ih ? k : 0xB32C7FB8);
        }
        text(c, t("Mín.") + String.format(I18n.num, "  #%d  %.3f V", il + 1, lo), l, y + h - 14 * u, 18, YELLOW, 0, Paint.Align.LEFT, in * .34f);
        text(c, t("Promedio") + String.format(I18n.num, "  %.3f V", avg), x + w / 2, y + h - 14 * u, 18, SOFT, 0, Paint.Align.CENTER, in * .3f);
        text(c, t("Máx.") + String.format(I18n.num, "  #%d  %.3f V", ih + 1, hi), x + w - 18 * u, y + h - 14 * u, 18, CYAN, 0, Paint.Align.RIGHT, in * .34f);
    }

    private boolean underLoad;

    /** Resistance of each cell against the average: a tired cell sags more when the current is high. */
    private void cellLoad(Canvas c, float x, float y, float w, float h) {
        float[] o = Hybrid.extraOhms();
        int worst = 0;
        float max = .15f;
        if (o != null) for (int i = 0; i < o.length; i++) { if (o[i] > o[worst]) worst = i; max = Math.max(max, Math.abs(o[i])); }
        int col = o == null ? SOFT : o[worst] >= .5f ? RED : o[worst] >= .25f ? YELLOW : GREEN;
        panel(c, x, y, w, h, col);
        float l = x + 18 * u, in = w - 36 * u;
        text(c, t("Celdas bajo carga") + "  ⇄", l, y + 30 * u, 18, SOFT, 0, Paint.Align.LEFT, in * .5f);
        text(c, t("Muestras") + ": " + Hybrid.loads(), x + w - 18 * u, y + 30 * u, 18, SOFT, 0, Paint.Align.RIGHT, in * .4f);
        if (o == null) {
            float ly = y + h / 2;
            for (String q : wrap(t("Deja esta página abierta al manejar: necesita aceleraciones y frenadas para comparar las celdas"), 20, in)) { text(c, q, x + w / 2, ly, 20, SOFT, 0, Paint.Align.CENTER, in); ly += 27 * u; }
            text(c, Math.min(Hybrid.loads(), Hybrid.MIN_LOADS) + " / " + Hybrid.MIN_LOADS + "   ·   " + Math.round(Hybrid.loadMax - Hybrid.loadMin) + " / " + Math.round(Hybrid.MIN_SWING) + " A", x + w / 2, ly + 6 * u, 20, CYAN, 0, Paint.Align.CENTER, in);
            return;
        }
        float bot = y + h - 40 * u, bh = bot - y - 50 * u, mid = bot - bh / 2, bw = in / o.length;
        line(c, l, mid, l + in, mid, 0x668FB4E0, 1.2f);
        for (int i = 0; i < o.length; i++) {
            float d = o[i] / max * bh / 2;
            r.set(l + i * bw + bw * .14f, Math.min(mid, mid - d), l + (i + 1) * bw - bw * .14f, Math.max(mid, mid - d) + u);
            fill(c, r, 2, i == worst ? YELLOW : 0xB32C7FB8);
        }
        text(c, t("Celda más débil") + String.format(I18n.num, "  #%d  %+.2f mΩ", worst + 1, o[worst]), l, y + h - 14 * u, 18, col, 1, Paint.Align.LEFT, in * .5f);
        text(c, t("0 = promedio; hacia arriba = más resistencia"), x + w - 18 * u, y + h - 14 * u, 16, SOFT, 0, Paint.Align.RIGHT, in * .48f);
    }

    /** Battery power of the last minutes: above the line = out, below = in. */
    private void history(Canvas c, float x, float y, float w, float h, long ms) {
        if (h < 50 * u) return;
        text(c, t("Potencia, últimos 3 min") + " (kW)", x, y + 15 * u, 16, SOFT, 0, Paint.Align.LEFT, w * .8f);
        y += 24 * u;
        h -= 24 * u;
        float mid = y + h / 2;
        long t1 = System.currentTimeMillis();
        int n = Obd.HV_KW.since(t1 - ms, hv, ht);
        float max = 10;
        for (int i = 0; i < n; i++) max = Math.max(max, Math.abs(hv[i]));
        line(c, x, mid, x + w, mid, 0x558FB4E0, 1.2f);
        text(c, "" + Math.round(max), x + w, y + 14 * u, 15, SOFT, 0, Paint.Align.RIGHT, 60 * u);
        float bw = 3 * u;
        int bars = (int) (w / (bw * 1.5f)), at = 0;
        for (int b = 0; b < bars; b++) {
            long to = t1 - ms + ms * (b + 1) / bars;
            float s = 0; int k = 0;
            while (at < n && ht[at] <= to) { s += hv[at++]; k++; }
            if (k == 0) continue;
            float v = s / k / max * h / 2, bx = x + b * bw * 1.5f;
            r.set(bx, Math.min(mid, mid - v), bx + bw, Math.max(mid, mid - v) + u);
            fill(c, r, 1, v > 0 ? YELLOW : BLUE);
        }
    }

    // ── desk 3: health ──

    private static final java.util.HashMap<String, String> NAMES = new java.util.HashMap<String, String>();

    /** Short description of a code in the language of now. */
    static String describe(String code) {
        String key = I18n.lang + code, s = NAMES.get(key);
        if (s != null || Obd.ctx() == null) return s == null ? "" : s;
        DtcInfo.Entry e = DtcInfo.get(Obd.ctx(), code);
        s = e.es != null ? e.es : e.en != null ? e.en : DtcInfo.system(code);
        int dot = s.indexOf(". ");
        if (dot > 0) s = s.substring(0, dot);
        NAMES.put(key, s);
        return s;
    }

    private void healthDesk(Canvas c, float x, float y, float w, float h) {
        float g = 10 * u, y0 = y;
        c.save();
        c.clipRect(x - 4 * u, y, x + w + 4 * u, y + h + 10 * u);
        y -= scroll;
        int n = faults();
        boolean known = Obd.dtcOkAt > 0;
        int col = n > 0 || Obd.mil ? RED : known ? GREEN : SOFT;
        r.set(x, y, x + w, y + 84 * u);
        fill(c, r, 20, EnergyScene.alpha(col, .13f));
        edge(c, r, 20, EnergyScene.alpha(col, .8f), 2);
        text(c, n > 0 ? "" + n : known ? "✓" : "?", x + 44 * u, y + 57 * u, 42, col, 1, Paint.Align.CENTER, 60 * u);
        float bw = 210 * u, room = w - 90 * u - bw - 30 * u;
        text(c, t(n > 0 ? "Hay códigos de falla" : known ? "Sin códigos de falla" : "Códigos aún sin leer"), x + 88 * u, y + 39 * u, 26, TEXT, 1, Paint.Align.LEFT, room);
        text(c, known ? t("Leído a las") + " " + clock(Obd.dtcOkAt) + (Obd.mil ? "  ·  " + t("Luz del motor encendida") : "") : t("El auto debe estar encendido (READY)"), x + 88 * u, y + 66 * u, 17, Obd.mil ? RED : SOFT, 0, Paint.Align.LEFT, room);
        r.set(x + w - bw - 14 * u, y + 17 * u, x + w - 14 * u, y + 67 * u);
        boolean can = live && Hybrid.kmh == 0 && !Ecus.scanning;
        fill(c, r, 25, can ? 0x3335C8FF : GLASS);
        edge(c, r, 25, can ? CYAN : LINE, 1.8f);
        text(c, t(Ecus.scanning && live ? Hybrid.kmh > 0 ? "Sigue al detenerte" : "Revisando…" : "Revisar todo el auto"), x + w - 14 * u - bw / 2, y + 49 * u, 19, can ? TEXT : SOFT, 1, Paint.Align.CENTER, bw - 20 * u);
        if (y + 84 * u > y0) zone(x + w - bw - 14 * u, y + 10 * u, bw, 64 * u, new Hit() { public void run() { host.scan(); } });
        y += 84 * u + g;

        // quick checks
        boolean v12 = recent(Obd.VOLT, 60000), cool = recent(Obd.COOLANT, 60000), tm = live && !Float.isNaN(Hybrid.tempMax);
        String[][] q = {{t("Batería de 12 V"), v12 ? n1(Obd.VOLT.value) + " V" : "—", v12 ? voltState() : t("Sin dato")},
            {t("Refrigerante"), cool ? temp(Obd.COOLANT.value) : "—", cool ? coolState() : t("Sin dato")},
            {t("Batería híbrida"), tm ? temp(Hybrid.tempMax) : "—", tm ? t(Hybrid.tempMax >= 50 ? "Sobrecalentado" : Hybrid.tempMax >= 45 ? "Alto" : "En rango") : t("Sin dato")}};
        int[] cs = {voltColor(), coolColor(), tempColor()};
        float cw = (w - 2 * g) / 3;
        for (int i = 0; i < 3; i++) tile(c, x + i * (cw + g), y, cw, 104 * u, q[i][0], q[i][1], q[i][2], cs[i]);
        y += 104 * u + g;
        tyres(c, x, y, w, 104 * u);
        y += 104 * u + g;

        // the faults
        java.util.TreeSet<String> done = new java.util.TreeSet<String>();
        for (String k : Obd.dtcs) if (done.add(k)) y = fault(c, x, y, w, y0, k, "", t("Confirmado"), RED);
        for (String k : Obd.pending) if (done.add(k)) y = fault(c, x, y, w, y0, k, "", t("Sin confirmar"), YELLOW);
        for (Ecus.Ecu e : Ecus.ALL) for (Ecus.Fault f : e.faults) if (done.add(f.code))
            y = fault(c, x, y, w, y0, f.code, t(e.name) + "  ·  ", t((f.status & 1) != 0 ? "Fallando ahora" : (f.status & 8) != 0 ? "En memoria" : "Sin confirmar"), (f.status & 1) != 0 ? RED : YELLOW);

        // the computers
        text(c, t("Computadores del auto") + (Ecus.at > 0 ? "  ·  " + t("Revisión completa") + " " + clock(Ecus.at) + "  ·  " + t("Contestaron") + " " + (Ecus.answered() + (known ? 1 : 0)) + "/" + (Ecus.ALL.length + 1) : ""), x + 4 * u, y + 24 * u, 18, SOFT, 0, Paint.Align.LEFT, w);
        y += 36 * u;
        int cols = wide ? 4 : 2, total = Ecus.ALL.length + 1;
        cw = (w - (cols - 1) * g) / cols;
        for (int i = 0; i < total; i++) {
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (62 * u + g);
            Ecus.Ecu e = i == 0 ? null : Ecus.ALL[i - 1];
            int st = e == null ? (known ? Ecus.OK : Ecus.WAIT) : e.state, k = e == null ? Obd.dtcs.size() + Obd.pending.size() : e.faults.size();
            int cc = st == Ecus.OK ? k > 0 ? RED : GREEN : SOFT;
            r.set(cx, cy, cx + cw, cy + 62 * u);
            fill(c, r, 14, GLASS);
            edge(c, r, 14, LINE, 1.3f);
            paint(cc); c.drawCircle(cx + 20 * u, cy + 31 * u, 6 * u, p);
            text(c, e == null ? t("Motor y emisiones") : t(e.name), cx + 38 * u, cy + 27 * u, 18, TEXT, 0, Paint.Align.LEFT, cw - 50 * u);
            text(c, st == Ecus.OK ? k > 0 ? k + " " + t(k == 1 ? "código" : "códigos") : t("Sin códigos") : t(st == Ecus.NO_REPLY ? "No contestó" : st == Ecus.REFUSED ? "No permite leerlos" : Ecus.scanning ? "Revisando…" : "Sin revisar"),
                cx + 38 * u, cy + 49 * u, 16, cc, 0, Paint.Align.LEFT, cw - 50 * u);
        }
        y += ((total + cols - 1) / cols) * (62 * u + g);
        c.restore();
        scrollMax = Math.max(0, y + scroll - y0 - h);
        bar(c, x + w, y0, h);
    }

    private void tyres(Canvas c, float x, float y, float w, float h) {
        float low = Extras.lowest();
        int col = Float.isNaN(low) ? SOFT : low < Extras.FLAT ? RED : low < Extras.LOW ? YELLOW : GREEN;
        panel(c, x, y, w, h, col);
        String[] n = {"Delantera izq.", "Delantera der.", "Trasera izq.", "Trasera der."};
        float cw = (w - 20 * u) / 4;
        for (int i = 0; i < 4; i++) {
            float p = Extras.psi[i], l = x + 18 * u + i * cw, in = cw - 14 * u, m = y + h / 2;
            text(c, t(n[i]), l, m - 26 * u, 17, SOFT, 0, Paint.Align.LEFT, in);
            text(c, Float.isNaN(p) ? "—" : n1(p) + " psi", l, m + 12 * u, 30, Float.isNaN(p) ? SOFT : p < Extras.FLAT ? RED : p < Extras.LOW ? YELLOW : TEXT, 0, Paint.Align.LEFT, in);
            text(c, Float.isNaN(Extras.tyreC[i]) ? i == 0 && Float.isNaN(low) ? t("Después de rodar un poco") : "" : temp(Extras.tyreC[i]), l, m + 40 * u, 17, SOFT, 0, Paint.Align.LEFT, i == 0 && Float.isNaN(low) ? w - 40 * u : in);
        }
    }

    private float fault(Canvas c, float x, float y, float w, float clip, final String code, String where, String state, int col) {
        float h = 66 * u;
        r.set(x, y, x + w, y + h);
        fill(c, r, 14, EnergyScene.alpha(col, .10f));
        edge(c, r, 14, EnergyScene.alpha(col, .5f), 1.5f);
        text(c, code, x + 18 * u, y + 42 * u, 26, col, 1, Paint.Align.LEFT, 110 * u);
        text(c, describe(code), x + 138 * u, y + 29 * u, 19, TEXT, 0, Paint.Align.LEFT, w - 180 * u);
        text(c, where + state, x + 138 * u, y + 53 * u, 16, SOFT, 0, Paint.Align.LEFT, w - 180 * u);
        text(c, "›", x + w - 22 * u, y + 43 * u, 30, SOFT, 0, Paint.Align.CENTER, 20 * u);
        if (y + h > clip) zone(x, Math.max(clip, y), w, y + h - Math.max(clip, y), new Hit() { public void run() { host.code(code); } });
        return y + h + 8 * u;
    }

    // ── desk 4: every other reading ──

    private void dataDesk(Canvas c, float x, float y, float w, float h) {
        float g = 8 * u, y0 = y, ch = 72 * u;
        int cols = wide ? 4 : 2, i = 0;
        float cw = (w - (cols - 1) * g) / cols;
        c.save();
        c.clipRect(x - 4 * u, y, x + w + 4 * u, y + h + 10 * u);
        y -= scroll;
        for (final Obd.Sensor s : Obd.ALL) {
            if (!s.has() || s == Obd.CONSUMPTION || s == Obd.AVG || s == Obd.FUEL_H) continue;
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (ch + g);
            i++;
            if (cy > y0 + h || cy + ch < y0) continue;
            int lv = s.rawLevel();
            boolean old = now - s.at > 60000;
            datum(c, cx, cy, cw, ch, t(s == Obd.VOLT ? "Batería de 12 V" : s.label), s.full(), old ? SOFT : lv == Obd.CRIT ? RED : lv == Obd.WARN ? YELLOW : TEXT);
            zone(cx, Math.max(y0, cy), cw, ch, new Hit() { public void run() { host.chart(s.key); } });
        }
        for (Extras.Pid p : Extras.ALL) {
            if (!p.has() || p == Extras.COOL || p == Extras.ODO || p == Extras.AIR) continue;      // already above
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (ch + g);
            i++;
            if (cy <= y0 + h && cy + ch >= y0) datum(c, cx, cy, cw, ch, t(p.label), "°C".equals(p.unit) ? temp(p.value) : String.format(I18n.num, p == Extras.AMP12 ? "%+.1f " : "%.0f ", p.value) + p.unit, TEXT);
        }
        int li = live ? Extras.lights(now) : Extras.UNKNOWN;
        String[][] own = {{"Luces", li == Extras.UNKNOWN ? null : t(li == Extras.HEAD ? "Faros encendidos" : li == Extras.SMALL ? "Luces de posición" : "Apagadas")},
            {"Carga según el computador de carga", Float.isNaN(Extras.plugSoc) ? null : Math.round(Extras.plugSoc) + " %"},
            {"Temperatura de la cabina", Float.isNaN(Extras.cabin) ? null : temp(Extras.cabin)}};
        for (String[] o : own) {
            if (o[1] == null) continue;
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (ch + g);
            i++;
            if (cy <= y0 + h && cy + ch >= y0) datum(c, cx, cy, cw, ch, t(o[0]), o[1], TEXT);
        }
        float[][] fills = Extras.refuels;
        if (fills != null) for (float[] f : fills) {
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (ch + g);
            i++;
            if (cy <= y0 + h && cy + ch >= y0) datum(c, cx, cy, cw, ch, t("Recarga") + "  ·  " + I18n.integer(Math.round(f[2])) + " km", String.format(I18n.num, "+%.1f L  (%.1f → %.1f)", f[1] - f[0], f[0], f[1]), TEXT);
        }
        if (live && !Float.isNaN(Hybrid.boostOut)) {
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (ch + g);
            i++;
            datum(c, cx, cy, cw, ch, t("Elevador de voltaje"), Math.round(Hybrid.boostIn) + " → " + Math.round(Hybrid.boostOut) + " V", TEXT);
        }
        List<Map.Entry<Integer, byte[]>> more;
        synchronized (Obd.extra) { more = new ArrayList<Map.Entry<Integer, byte[]>>(new java.util.TreeMap<Integer, byte[]>(Obd.extra).entrySet()); }
        for (Map.Entry<Integer, byte[]> e : more) {
            String v = Scan.value(e.getKey(), e.getValue());
            if (v == null) continue;
            float cx = x + i % cols * (cw + g), cy = y + i / cols * (ch + g);
            i++;
            if (cy <= y0 + h && cy + ch >= y0) datum(c, cx, cy, cw, ch, Scan.label(e.getKey()), v, TEXT);
        }
        c.restore();
        if (i == 0) text(c, t(live ? "Leyendo…" : "Esperando datos del auto"), x + w / 2, y0 + h / 2, 26, SOFT, 0, Paint.Align.CENTER, w);
        scrollMax = Math.max(0, (i + cols - 1) / cols * (ch + g) - h);
        bar(c, x + w, y0, h);
    }

    private void datum(Canvas c, float x, float y, float w, float h, String name, String v, int col) {
        r.set(x, y, x + w, y + h);
        fill(c, r, 12, GLASS);
        edge(c, r, 12, LINE, 1.3f);
        text(c, name, x + 14 * u, y + 25 * u, 16, SOFT, 0, Paint.Align.LEFT, w - 26 * u);
        text(c, v, x + 14 * u, y + 57 * u, 25, col, 0, Paint.Align.LEFT, w - 26 * u);
    }

    /** The scroll mark at the right edge. */
    private void bar(Canvas c, float x, float y, float h) {
        if (scrollMax <= 0) return;
        float len = h * h / (h + scrollMax);
        line(c, x + 7 * u, y + (h - len) * scroll / scrollMax, x + 7 * u, y + (h - len) * scroll / scrollMax + len, 0x8835C8FF, 4);
    }

    // ── desk 5: settings ──

    private void settingsDesk(Canvas c, float x, float y, float w, float h) {
        List<Row> rows = host.settings();
        int cols = wide ? 2 : 1;
        float g = 12 * u, cw = (w - (cols - 1) * g) / cols, y0 = y;
        float[] end = new float[cols];
        c.save();
        c.clipRect(x - 4 * u, y, x + w + 4 * u, y + h + 10 * u);
        for (int i = 0; i < rows.size(); ) {
            int n = i;
            float sh = 38 * u;
            while (n < rows.size() && rows.get(n).section.equals(rows.get(i).section)) sh += rowHeight(rows.get(n++), cw);
            int col = cols == 2 && end[1] < end[0] ? 1 : 0;       // each section goes to the shorter column
            float cx = x + col * (cw + g), cy = y - scroll + end[col];
            text(c, rows.get(i).section, cx + 6 * u, cy + 26 * u, 18, CYAN, 1, Paint.Align.LEFT, cw - 12 * u);
            r.set(cx, cy + 38 * u, cx + cw, cy + sh);
            fill(c, r, 16, GLASS);
            edge(c, r, 16, LINE, 1.4f);
            float ry = cy + 38 * u;
            for (; i < n; i++) {
                final Row q = rows.get(i);
                float rh = rowHeight(q, cw);
                if (ry + rh > y0 && ry < y0 + h + 10 * u) {
                    if (ry > cy + 39 * u) line(c, cx + 16 * u, ry, cx + cw - 16 * u, ry, 0x1A7FB2E6, 1.2f);
                    float right = cx + cw - 18 * u, room = cw - 36 * u;
                    if (q.on != null) {
                        float my = ry + rh / 2;
                        r.set(right - 52 * u, my - 14 * u, right, my + 14 * u);
                        fill(c, r, 14, q.on ? 0x5535C8FF : 0x2A7FB2E6);
                        edge(c, r, 14, q.on ? CYAN : SOFT, 1.8f);
                        paint(q.on ? 0xFFFFFFFF : SOFT);
                        c.drawCircle(q.on ? right - 14 * u : right - 38 * u, my, 9 * u, p);
                        room -= 68 * u;
                    } else if (q.value != null) {
                        set(18, 0);
                        float vw = Math.min(room * .55f, tx.measureText(q.value) + 2 * u);
                        text(c, q.value, right, ry + (q.sub == null ? rh / 2 + 7 * u : 36 * u), 18, CYAN, 0, Paint.Align.RIGHT, vw);
                        if (q.sub == null) room -= vw + 14 * u;
                    }
                    float tr = q.value != null && q.sub != null ? room * .55f : room;
                    text(c, q.title, cx + 18 * u, ry + (q.sub == null ? rh / 2 + 7 * u : 36 * u), 20, TEXT, 0, Paint.Align.LEFT, tr);
                    float ly = ry + 60 * u;
                    if (q.sub != null) for (String l : wrap(q.sub, 15.5f, cw - 36 * u - (q.on != null ? 68 * u : 0))) { text(c, l, cx + 18 * u, ly, 15.5f, SOFT, 0, Paint.Align.LEFT, room); ly += 20 * u; }
                    float a = Math.max(ry, y0);
                    if (q.hit != null && ry + rh > a) zone(cx, a, cw, ry + rh - a, q.hit);
                }
                ry += rh;
            }
            end[col] += sh + g;
        }
        c.restore();
        scrollMax = Math.max(0, Math.max(end[0], cols == 2 ? end[1] : 0) - h);
        bar(c, x + w, y0, h);
    }

    private float rowHeight(Row q, float cw) { return q.sub == null ? 60 * u : (56 + 20 * wrap(q.sub, 15.5f, cw - 36 * u - (q.on != null ? 68 * u : 0)).size()) * u; }

    /** Up to three lines; breaks at a space, or anywhere in Chinese. */
    private List<String> wrap(String s, float size, float max) {
        List<String> out = new ArrayList<String>();
        set(size, 0);
        while (s.length() > 0 && out.size() < 3) {
            int n = s.length();
            while (n > 1 && tx.measureText(s.substring(0, n)) > max) n--;
            if (n < s.length()) { int sp = s.lastIndexOf(' ', n); if (sp > n * 2 / 3) n = sp; }
            out.add(s.substring(0, n).trim());
            s = s.substring(n).trim();
        }
        return out;
    }

    // ── states ──

    private static boolean recent(Obd.Sensor s, long ms) { return Obd.running() && s.has() && android.os.SystemClock.elapsedRealtime() - s.at < ms; }

    private static float amp12() { return Extras.amp12(android.os.SystemClock.elapsedRealtime()); }

    /** By the current if the car gives it; if not, by the voltage: only a charger holds it that high. */
    private static boolean charging12() { float a = amp12(); return Float.isNaN(a) ? Obd.VOLT.value >= 13.2f : a > .3f; }

    private static String voltState() {
        float v = Obd.VOLT.value, a = amp12();
        if (!Float.isNaN(a) && v >= 11.8f) return (a > .3f ? t("Cargando") : a < -.3f ? t("Entregando") : t("En rango")) + String.format(I18n.num, " %+.1f A", a);
        return v >= 13.2f ? t("Cargando") : v >= 12.2f ? t("En rango") : t("Baja");
    }
    private static int voltColor() { float v = Obd.VOLT.value; return !recent(Obd.VOLT, 60000) ? SOFT : v >= 15.2f || v < 11.8f ? RED : v < 12.2f ? YELLOW : GREEN; }
    private static String coolState() { float v = Obd.COOLANT.value; return v >= 106 ? t("Sobrecalentado") : v >= 100 ? t("Alto") : v < 60 ? t("Frío") : t("En rango"); }
    private static int coolColor() { float v = Obd.COOLANT.value; return !recent(Obd.COOLANT, 60000) ? SOFT : v >= 106 ? RED : v >= 100 ? YELLOW : v < 60 ? BLUE : GREEN; }
    private int tempColor() { float v = Hybrid.tempMax; return !live || Float.isNaN(v) ? SOFT : v >= 50 ? RED : v >= 45 ? YELLOW : GREEN; }

    // ── the summary ──

    private void drawSummary(Canvas c, Trip t, float x, float y, float w, float h) {
        text(c, t("Resumen del viaje"), x, y + 36 * u, 34, TEXT, 0, Paint.Align.LEFT, w - 90 * u);
        text(c, new java.text.SimpleDateFormat("yyyy/MM/dd", I18n.num).format(new Date(t.start)) + "   " + clock(t.start) + " – " + clock(t.end),
            x, y + 66 * u, 20, SOFT, 0, Paint.Align.LEFT, w - 90 * u);
        r.set(x + w - 54 * u, y, x + w, y + 48 * u);
        fill(c, r, 24, GLASS);
        edge(c, r, 24, LINE, 1.5f);
        float mx = x + w - 27 * u, my = y + 24 * u;
        line(c, mx - 8 * u, my - 8 * u, mx + 8 * u, my + 8 * u, TEXT, 2.6f);
        line(c, mx - 8 * u, my + 8 * u, mx + 8 * u, my - 8 * u, TEXT, 2.6f);
        zone(x + w - 80 * u, y - 10 * u, 90 * u, 80 * u, new Hit() { public void run() { host.closeTrip(); } });

        double kmh = t.moveS > 0 ? t.km / t.moveS * 3600 : 0;
        String[][] v = {
            {t("Distancia"), n1(Units.to("km", (float) t.km)) + " " + Units.unit("km"), time(t.seconds())},
            {t("Velocidad media"), Math.round(Units.to("km/h", (float) kmh)) + " " + Units.unit("km/h"), t("Máx.") + " " + Math.round(Units.to("km/h", (float) t.maxKmh)) + " " + Units.unit("km/h")},
            {t("Consumo EV del viaje"), t.evKm > .3 ? Units.ev(t.evWh / t.evKm)[0] : "—", Units.EV[Units.ev]},
            {t("Carga de la batería"), Double.isNaN(t.soc0) || Double.isNaN(t.soc1) ? "—" : n1(t.soc0) + " → " + n1(t.soc1) + "%", ""},
            {t("Energía que salió"), FlowView.energy(t.outWh), t("Máx.") + " " + n1(t.maxOut) + " kW"},
            {t("Energía que entró"), FlowView.energy(t.inWh), t("Máx.") + " " + n1(t.maxIn) + " kW"},
            {t("Recuperada al frenar"), FlowView.energy(t.brakeWh), t.outWh > 0 ? Math.round(t.brakeWh / t.outWh * 100) + "%" : ""},
            {t("Climatizador"), FlowView.energy(t.acWh), ""},
            {t("Con el motor apagado"), (t.km > 0 ? Math.round(t.evKm / t.km * 100) : 0) + "%", n1(Units.to("km", (float) t.evKm)) + " " + Units.unit("km")},
            {t("Motor encendido"), time(t.engineS), t("Arranques") + ": " + Math.round(t.starts)},
            {t("Temp. máx. de la batería"), Double.isNaN(t.maxTemp) ? "—" : temp((float) t.maxTemp), ""},
            {t("Refrigerante máximo"), Double.isNaN(t.maxCoolant) ? "—" : temp((float) t.maxCoolant), ""}};
        int[] cs = {CYAN, CYAN, CYAN, GREEN, YELLOW, BLUE, BLUE, EnergyScene.HV, GREEN, FUEL, CYAN, CYAN};
        int cols = wide ? 4 : 2, rows = v.length / cols;
        float g = 10 * u, top = y + 84 * u, cw = (w - (cols - 1) * g) / cols, ch = (y + h - top - (rows - 1) * g) / rows;
        for (int i = 0; i < v.length; i++) tile(c, x + i % cols * (cw + g), top + i / cols * (ch + g), cw, ch, v[i][0], v[i][1], v[i][2], cs[i]);
    }

    // ── pieces ──

    /** A lightning bolt: s = half its height. */
    private void bolt(Canvas c, float x, float y, float s, int col) {
        path.rewind();
        path.moveTo(x + .25f * s, y - s); path.lineTo(x - .55f * s, y + .15f * s); path.lineTo(x - .05f * s, y + .15f * s);
        path.lineTo(x - .25f * s, y + s); path.lineTo(x + .55f * s, y - .2f * s); path.lineTo(x + .05f * s, y - .2f * s); path.close();
        paint(col); c.drawPath(path, p);
    }

    private void tile(Canvas c, float x, float y, float w, float h, String name, String v, String sub, int col) {
        panel(c, x, y, w, h, col);
        float l = x + 18 * u, in = w - 34 * u, m = y + h / 2;
        text(c, name, l, m - 26 * u, 17, SOFT, 0, Paint.Align.LEFT, in);
        text(c, v, l, m + 12 * u, 34, v.equals("—") ? SOFT : TEXT, 0, Paint.Align.LEFT, in);
        text(c, sub, l, m + 40 * u, 18, col == SOFT ? SOFT : col, 0, Paint.Align.LEFT, in);
    }

    /** Dark glass with a thin edge and a lit mark in the colour of what it shows. */
    private void panel(Canvas c, float x, float y, float w, float h, int col) {
        r.set(x, y, x + w, y + h);
        fill(c, r, 16, GLASS);
        edge(c, r, 16, LINE, 1.4f);
        line(c, x + 18 * u, y, x + 58 * u, y, EnergyScene.alpha(col, .25f), 8);
        line(c, x + 18 * u, y, x + 58 * u, y, col, 2.6f);
    }

    private void bar(Canvas c, float x, float y, float w, float h, float part, int col) {
        r.set(x, y, x + w, y + h * u);
        fill(c, r, h / 2, 0x227FB2E6);
        if (part <= 0) return;
        r.set(x, y, x + Math.max(h * u, w * Math.min(1, part)), y + h * u);
        fill(c, r, h / 2, col);
    }

    private void paint(int color) { p.setStyle(Paint.Style.FILL); p.setColor(color); }
    private void pen(int color, float width) { p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeWidth(width * u); p.setColor(color); }
    private void line(Canvas c, float a, float b, float d, float e, int color, float width) { pen(color, width); c.drawLine(a, b, d, e, p); }
    private void fill(Canvas c, RectF q, float round, int color) { paint(color); c.drawRoundRect(q, round * u, round * u, p); }
    private void edge(Canvas c, RectF q, float round, int color, float width) { pen(color, width); c.drawRoundRect(q, round * u, round * u, p); }

    private void set(float size, int weight) { tx.setTypeface(weight == 0 ? light : weight == 1 ? medium : Typeface.DEFAULT_BOLD); tx.setTextSize(size * u); }

    /** Text that shrinks if it does not fit (and is cut if it would be too small). weight: 0 light, 1 medium, 2 bold. */
    private void text(Canvas c, String s, float x, float y, float size, int color, int weight, Paint.Align al, float max) {
        if (s == null || s.length() == 0 || max <= 0) return;
        tx.setTextAlign(al);
        tx.setColor(color);
        set(size, weight);
        float w = tx.measureText(s);
        if (w > max) {
            float k = Math.max(max / w * .98f, Math.min(1, 12.5f / size));
            tx.setTextSize(size * u * k);
            while (s.length() > 2 && tx.measureText(s) > max) s = s.substring(0, s.length() - 2).trim() + "…";
        }
        c.drawText(s, x, y, tx);
    }
}
