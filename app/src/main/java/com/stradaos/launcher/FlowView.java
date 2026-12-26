package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

/** Hybrid battery energy flow: an arrow that points out of or into the battery with the kW on it, and the trip totals. */
class FlowView extends android.view.View {
    private static final String[] PEER = {"—", "Motor eléctrico", "Accesorios", "Frenado", "Motor", "Cargador", "Motor eléctrico"};
    private final float k;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path arrow = new Path();

    FlowView(Context c, float scale) { super(c); k = scale; }

    static String energy(double wh) {
        return wh < 1000 ? Math.round(wh) + " Wh" : String.format(I18n.num, "%.2f kWh", wh / 1000);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        boolean live = Obd.running() && Hybrid.fresh(android.os.SystemClock.elapsedRealtime());
        int flow = live ? Hybrid.flow() : Hybrid.IDLE;
        boolean out = flow == Hybrid.TO_MOTOR || flow == Hybrid.TO_CAR;
        int color = flow == Hybrid.IDLE ? Main.MUTED : out ? ObdDialogs.AMBER : ObdDialogs.GOOD;

        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Main.LIGHT ? 0x0A000000 : 0x0FFFFFFF);
        r.set(0, 0, w, h);
        c.drawRoundRect(r, 18 * k, 18 * k, fill);

        // top line: EV or HV, and the engine
        String mode = !live ? "—" : Hybrid.mode == 1 ? "EV" : Hybrid.mode == 0 ? "HV" : "—";
        text(c, mode, 18 * k, 28 * k, 17, Main.TEXT, true, Paint.Align.LEFT, w * 0.2f);
        String engine = !live ? "" : Hybrid.engineRpm > 0
            ? I18n.t("Motor") + " " + Math.round(Hybrid.engineRpm) + " rpm" : I18n.t("Motor apagado");
        text(c, engine, w - 18 * k, 28 * k, 14, Main.MUTED, false, Paint.Align.RIGHT, w * 0.6f);

        // the two ends
        float nodeW = Math.min(128 * k, w * 0.23f), top = 44 * k, bottom = h - 46 * k, mid = (top + bottom) / 2;
        node(c, 14 * k, top, nodeW, bottom, live && !Float.isNaN(Hybrid.soc)
            ? String.format(I18n.num, "%.1f%%", Hybrid.soc) : "—", I18n.t("Batería híbrida"));
        node(c, w - 14 * k - nodeW, top, nodeW, bottom, null, "—".equals(PEER[flow]) ? "—" : I18n.t(PEER[flow]));

        // the arrow, with the numbers over it
        float x0 = 14 * k + nodeW + 12 * k, x1 = w - x0, y = bottom - 16 * k, half = 5 * k, head = 15 * k;
        fill.setColor(color);
        if (flow == Hybrid.IDLE) {
            r.set(x0, y - 2 * k, x1, y + 2 * k);
            c.drawRoundRect(r, 2 * k, 2 * k, fill);
        } else {
            float tip = out ? x1 : x0, tail = out ? x0 : x1, neck = out ? tip - 2 * head : tip + 2 * head;
            arrow.rewind();
            arrow.moveTo(tail, y - half); arrow.lineTo(neck, y - half); arrow.lineTo(neck, y - head);
            arrow.lineTo(tip, y);
            arrow.lineTo(neck, y + head); arrow.lineTo(neck, y + half); arrow.lineTo(tail, y + half);
            arrow.close();
            c.drawPath(arrow, fill);
        }
        float cx = w / 2, room = x1 - x0;
        if (flow != Hybrid.IDLE) text(c, I18n.t(out ? "Sale" : "Entra"), cx, top + 14 * k, 14, color, true, Paint.Align.CENTER, room);
        text(c, live ? String.format(I18n.num, "%.1f kW", Math.abs(Hybrid.kw)) : "—", cx, mid + 14 * k, 38, live ? Main.TEXT : Main.MUTED, true, Paint.Align.CENTER, room);

        // trip totals
        text(c, I18n.t("En este viaje") + ":  " + I18n.t("Sale") + " " + energy(Hybrid.outWh) + "   ·   " + I18n.t("Entra") + " " + energy(Hybrid.inWh),
            cx, h - 17 * k, 15, Main.SOFT, false, Paint.Align.CENTER, w - 28 * k);
    }

    private void node(Canvas c, float x, float top, float nw, float bottom, String value, String label) {
        fill.setColor(Main.LIGHT ? 0x12000000 : 0x1AFFFFFF);
        r.set(x, top, x + nw, bottom);
        c.drawRoundRect(r, 14 * k, 14 * k, fill);
        float cx = x + nw / 2, mid = (top + bottom) / 2;
        if (value != null) text(c, value, cx, mid, 21, Main.TEXT, true, Paint.Align.CENTER, nw - 10 * k);
        text(c, label, cx, value != null ? mid + 22 * k : mid + 6 * k, 15, value != null ? Main.MUTED : Main.TEXT, value == null, Paint.Align.CENTER, nw - 10 * k);
    }

    /** Text that shrinks if it does not fit (long translations). */
    private void text(Canvas c, String s, float x, float y, float size, int color, boolean bold, Paint.Align al, float max) {
        txt.setTextAlign(al);
        txt.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        txt.setColor(color);
        txt.setTextSize(size * k * Main.FONT);
        float tw = txt.measureText(s);
        if (tw > max) txt.setTextSize(txt.getTextSize() * max / tw);
        c.drawText(s, x, y, txt);
    }
}
