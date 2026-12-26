package com.stradaos.launcher;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

/**
 * The energy flow as a glass car floating over a grid, drawn with a small 3D projection (no OpenGL). Metres: x runs from
 * the front (-) to the back (+), y from the car's right (-) to its left (+, nearer to the viewer), z up. Orange = from the engine, yellow = out of the hybrid battery,
 * blue = into the hybrid battery.
 */
final class EnergyScene {
    static final int FUEL = 0xFFFF6A3D, OUT = 0xFFFFC53D, IN = 0xFF3FA9FF, EV = 0xFF2EE6A8, HV = 0xFF7C9BFF;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float ox, oy, sc, u, sy, cy, sp, cp;
    private float qx, qy;                                  // last projected point
    private float phase;
    private long last;

    /** Where the number of the battery line goes, after draw(). */
    float labelX, labelY;
    /** Where the labels of the engine, the motor and the battery go. */
    float engX, engY, motX, motY, batX, batY, lowX, lowY;
    /** The 12 V battery is being charged (from the big one, through the converter); set before draw(). */
    boolean low;
    static final int LOW = 0xFFC79BFF;

    /** Where each wheel is on the screen: front left, front right, rear left, rear right. */
    final float[] wheelX = new float[4], wheelY = new float[4];

    // side view of the body: x, z (bumper, bonnet, windscreen, roof, hatch, tail, sill)
    private static final float[][] SIDE = {{-2.28f, .42f}, {-2.24f, .62f}, {-1.95f, .78f}, {-1.35f, .92f}, {-.85f, 1.14f}, {-.3f, 1.36f}, {.2f, 1.42f}, {.75f, 1.37f},
        {1.4f, 1.18f}, {1.95f, 1.0f}, {2.22f, .93f}, {2.28f, .62f}, {2.2f, .34f}};
    private static final float[][] CURVE = smooth(SIDE, 5);

    private static float[][] smooth(float[][] a, int n) {
        float[][] o = new float[(a.length - 1) * n + 1][];
        for (int i = 0; i < a.length - 1; i++) {
            float[] p0 = a[Math.max(0, i - 1)], p1 = a[i], p2 = a[i + 1], p3 = a[Math.min(a.length - 1, i + 2)];
            for (int k = 0; k < n; k++) {
                float t = k / (float) n, t2 = t * t, t3 = t2 * t;
                float[] q = new float[2];
                for (int d = 0; d < 2; d++)
                    q[d] = .5f * (2 * p1[d] + (p2[d] - p0[d]) * t + (2 * p0[d] - 5 * p1[d] + 4 * p2[d] - p3[d]) * t2 + (3 * p1[d] - p0[d] - 3 * p2[d] + p3[d]) * t3);
                o[i * n + k] = q;
            }
        }
        o[o.length - 1] = a[a.length - 1];
        return o;
    }

    /** Half the width of the body at a point: narrower at the nose, the tail and the roof. */
    private static float half(float x, float z) {
        float e = Math.abs(x) / 2.45f, plan = 1 - .42f * e * e * e * e * e * e;
        return .88f * plan * (z > .85f ? 1 - (z - .85f) * .55f : 1);
    }

    static int alpha(int color, float a) { return color & 0xFFFFFF | Math.max(0, Math.min(255, Math.round(a * 255))) << 24; }

    private void at(float x, float y, float z) {
        float a = x * cy - y * sy, b = x * sy + y * cy;    // turn around z
        z -= .55f;
        float depth = b * cp + z * sp;                     // towards the viewer
        float k = sc / (1 - depth * .085f);
        qx = ox + a * k;
        qy = oy + (b * sp - z * cp) * k;
    }

    private void to(boolean first, float x, float y, float z) { at(x, y, z); if (first) path.moveTo(qx, qy); else path.lineTo(qx, qy); }

    private void stroke(int color, float width) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(width * u);
        p.setColor(color);
    }

    private void fill(int color) { p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(color); }

    private void halo(Canvas c, float x, float y, float r, int color, float a) {
        if (!(r > 0)) return;                               // Android does not accept it (a very small window)
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        p.setShader(new RadialGradient(x, y, r, alpha(color, a), alpha(color, 0), Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, p);
        p.setShader(null);
    }

    /** Draws the car inside the box. «tall» = portrait: the car is turned to use the height. */
    void draw(Canvas c, float x, float y, float w, float h, float unit, boolean tall, boolean live, long now) {
        u = unit;
        float kw = live ? Hybrid.kw : 0, mk = live ? Hybrid.motorKw : 0;
        boolean engine = live && Hybrid.engineRpm > 0, moving = Hybrid.kmh > 0;
        boolean in = kw < -Hybrid.REST_KW, out = kw > Hybrid.REST_KW, drive = mk > .5f, regen = mk < -.5f;
        boolean fuelWheels = engine && moving && mk > -2, fuelCharge = engine && in && mk > -1;
        long dt = Math.min(100, now - last);
        last = now;
        phase = (phase + dt / 1000f * (.35f + Math.min(1.3f, Math.abs(kw) / 22f))) % 1;

        double yaw = Math.toRadians((tall ? -58 : -17) + 2.5 * Math.sin(now / 4200.0)), pitch = Math.toRadians(tall ? 42 : 33);
        sy = (float) Math.sin(yaw); cy = (float) Math.cos(yaw); sp = (float) Math.sin(pitch); cp = (float) Math.cos(pitch);
        ox = x + w / 2;
        oy = y + h * .55f;
        sc = tall ? Math.min(w / 3.9f, h / 4.1f) : Math.min(w / 5.0f, h / 3.0f);
        int skin = !live ? 0xFF6B7C93 : Hybrid.mode == 1 ? EV : Hybrid.mode == 0 ? HV : OUT;

        halo(c, ox, oy, sc * 3.0f, skin, .13f);
        // floor
        for (int i = -7; i <= 7; i++) {
            float f = i * .55f, a = .20f * (1 - Math.abs(i) / 8f);
            line(c, f, -2.0f, 0, f, 2.0f, 0, alpha(skin, a * .8f), 1);
            if (Math.abs(i) <= 3) line(c, -3.7f, f * 1.1f, 0, 3.7f, f * 1.1f, 0, alpha(skin, a * .8f), 1);
        }
        // shadow of light under the sills
        outline(.02f, 1.02f);
        stroke(alpha(skin, .10f), 16); c.drawPath(path, p);
        stroke(alpha(skin, .35f), 2); c.drawPath(path, p);

        // far side first
        wheel(c, -1.42f, -.80f, tyre(1, skin), .30f);
        wheel(c, 1.36f, -.80f, tyre(3, skin), .30f);
        side(c, -1, skin, .28f);

        // chassis
        outline(.26f, .93f);
        fill(alpha(skin, .07f)); c.drawPath(path, p);
        stroke(alpha(skin, .35f), 1.4f); c.drawPath(path, p);

        // empty lines, then what they carry
        float z = .38f, ax = -1.42f, my = -.22f, ey = .34f;
        float[] cable = {-1.12f, my, z, -.85f, 0, z, .52f, 0, z};
        float[] left = {ax, my, z, ax, -.78f, z}, right = {ax, my, z, ax, .78f, z};
        float[] fuelL = {ax - .17f, ey, z, ax - .17f, -.78f, z}, fuelR = {ax - .17f, ey, z, ax - .17f, .78f, z}, gen = {ax - .02f, ey, z, ax - .02f, my, z};
        // the 12 V battery: at the back, on the right. It never feeds the big one, so its line only goes one way
        float[] low12 = {1.5f, -.2f, .45f, 1.93f, -.2f, .45f, 1.93f, -.40f, .45f};
        rail(c, cable); rail(c, left); rail(c, right); rail(c, low12);
        small(c, live && low);
        battery(c, live);
        if (live && low) flow(c, low12, LOW, false, .7f);
        if (drive) { flow(c, left, OUT, false, .8f); flow(c, right, OUT, false, .8f); }
        else if (regen) { flow(c, left, IN, true, .8f); flow(c, right, IN, true, .8f); }
        if (fuelWheels) { flow(c, fuelL, FUEL, false, .8f); flow(c, fuelR, FUEL, false, .8f); }
        if (fuelCharge) flow(c, gen, FUEL, false, .8f);
        if (in) flow(c, cable, IN, false, 1.25f);
        else if (out) flow(c, cable, OUT, true, 1.25f);
        engine(c, engine, now, ey);
        motor(c, my, drive ? OUT : regen || in ? IN : 0, now);

        wheel(c, -1.42f, .80f, tyre(0, skin), .9f);
        wheel(c, 1.36f, .80f, tyre(2, skin), .9f);
        ribs(c, skin);
        side(c, 1, skin, .85f);
        lamps(c, live ? Extras.lights(now) : Extras.UNKNOWN, live);

        for (int i = 0; i < 4; i++) { at(i < 2 ? -1.42f : 1.36f, i % 2 == 0 ? .8f : -.8f, .33f); wheelX[i] = qx; wheelY[i] = qy; }
        at(-.18f, 0, 1.45f); labelX = qx; labelY = qy;
        at(tall ? -1.9f : -2.75f, tall ? 1.45f : .75f, .55f); engX = qx; engY = qy;
        at(-1.42f, my, .8f); motX = qx; motY = qy;
        at(1.02f, 0, .58f); batX = qx; batY = qy;
        at(1.93f, -.55f, .66f); lowX = qx; lowY = qy;
    }

    private void line(Canvas c, float x0, float y0, float z0, float x1, float y1, float z1, int color, float width) {
        stroke(color, width);
        at(x0, y0, z0);
        float a = qx, b = qy;
        at(x1, y1, z1);
        c.drawLine(a, b, qx, qy, p);
    }

    /** The body seen from above at one height. */
    private void outline(float z, float k) {
        path.rewind();
        for (int i = 0; i < 56; i++) {
            double t = i * Math.PI / 28;
            float a = (float) Math.cos(t), b = (float) Math.sin(t);
            to(i == 0, 2.27f * k * Math.signum(a) * (float) Math.pow(Math.abs(a), .5), .88f * k * Math.signum(b) * (float) Math.pow(Math.abs(b), .55), z);
        }
        path.close();
    }

    /** One side of the body: silhouette, window line, sill and glass. */
    private void side(Canvas c, int s, int skin, float a) {
        path.rewind();
        for (int i = 0; i < CURVE.length; i++) to(i == 0, CURVE[i][0], s * half(CURVE[i][0], CURVE[i][1]), CURVE[i][1]);
        glow(c, skin, a);
        path.rewind();                                      // sill
        for (int i = 0; i <= 24; i++) { float x = -2.2f + i * 4.4f / 24; to(i == 0, x, s * half(x, .3f), .27f); }
        stroke(alpha(skin, a * .6f), 1.6f); c.drawPath(path, p);
        path.rewind();                                      // shoulder line
        for (int i = 0; i <= 20; i++) { float x = -1.9f + i * 3.95f / 20; to(i == 0, x, s * half(x, .8f), .74f + (x + 1.9f) * .045f); }
        stroke(alpha(skin, a * .45f), 1.3f); c.drawPath(path, p);
        path.rewind();                                      // glass
        float[][] g = {{-1.02f, .96f}, {-.35f, 1.27f}, {.25f, 1.33f}, {.85f, 1.26f}, {1.5f, 1.04f}, {1.1f, .95f}};
        for (int i = 0; i < g.length; i++) to(i == 0, g[i][0], s * half(g[i][0], g[i][1]) * 1.0f, g[i][1]);
        path.close();
        fill(alpha(skin, a * .13f)); c.drawPath(path, p);
        stroke(alpha(skin, a * .5f), 1.3f); c.drawPath(path, p);
    }

    private void glow(Canvas c, int color, float a) {
        stroke(alpha(color, a * .10f), 13); c.drawPath(path, p);
        stroke(alpha(color, a * .22f), 6); c.drawPath(path, p);
        stroke(alpha(color, a), 2); c.drawPath(path, p);
    }

    /** Lines across the body: bonnet, windscreen, roof and hatch. */
    private void ribs(Canvas c, int skin) {
        float[][] at = {{-2.24f, .62f}, {-1.35f, .92f}, {-.3f, 1.36f}, {.75f, 1.37f}, {1.95f, 1.0f}, {2.22f, .93f}, {2.28f, .62f}};
        for (float[] r : at) {
            path.rewind();
            float w = half(r[0], r[1]);
            for (int i = 0; i <= 12; i++) {
                float t = i / 6f - 1;
                to(i == 0, r[0] + (r[0] < 0 ? -1 : 1) * .07f * (1 - t * t), t * w, r[1] + .05f * (1 - t * t));
            }
            stroke(alpha(skin, .10f), 6); c.drawPath(path, p);
            stroke(alpha(skin, .55f), 1.5f); c.drawPath(path, p);
        }
        path.rewind();                                      // windscreen
        to(true, -1.35f, -half(-1.35f, .92f), .92f); to(false, -.3f, -half(-.3f, 1.36f), 1.36f); to(false, -.3f, half(-.3f, 1.36f), 1.36f); to(false, -1.35f, half(-1.35f, .92f), .92f);
        path.close();
        fill(alpha(skin, .06f)); c.drawPath(path, p);
    }

    /** Headlights as the car reports them: dark, small lights, or low beam with its light on the floor. */
    private void lamps(Canvas c, int on, boolean lit) {
        boolean head = on == Extras.HEAD, small = on == Extras.SMALL;
        int white = 0xFFE8F6FF;
        for (int s = -1; s <= 1; s += 2) {
            if (head) for (int k = 0; k < 3; k++) {        // the beam: brighter in the middle, fading with the distance
                float far = 1.25f, open = .52f - k * .14f;
                at(-2.12f, s * .66f, .67f);
                float x0 = qx, y0 = qy;
                at(-2.28f - far, s * .7f, .45f);
                float len = Math.max(1, (float) Math.hypot(qx - x0, qy - y0));
                path.rewind();
                to(true, -2.2f, s * .55f, .64f);
                for (int i = 0; i <= 10; i++) { double t = Math.PI * i / 10; to(false, -2.28f - far * (.82f + .18f * (float) Math.sin(t)), s * .7f - s * open * (float) Math.cos(t), .45f); }
                to(false, -2.0f, s * .78f, .70f);
                path.close();
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFFFFFFF);
                p.setShader(new RadialGradient(x0, y0, len, alpha(0xFFDDF0FF, .24f), alpha(0xFFDDF0FF, 0), Shader.TileMode.CLAMP));
                c.drawPath(path, p);
                p.setShader(null);
            }
            at(-2.2f, s * .55f, .64f);
            float a = qx, b = qy;
            at(-2.0f, s * .78f, .70f);
            if (head || small) halo(c, (a + qx) / 2, (b + qy) / 2, sc * (head ? .34f : .2f), white, head ? .7f : .45f);
            stroke(alpha(white, head ? .4f : small ? .25f : .06f), head ? 13 : 9); c.drawLine(a, b, qx, qy, p);
            stroke(alpha(white, head ? 1 : small ? .8f : .28f), head ? 4 : 2.6f); c.drawLine(a, b, qx, qy, p);
        }
        if (!lit || !Hybrid.braking) return;               // the tail bar is the brake light
        at(2.27f, 0, .86f);
        halo(c, qx, qy, sc * .8f, 0xFFFF2038, .5f);
        path.rewind();
        for (int i = 0; i <= 8; i++) { float t = i / 4f - 1; to(i == 0, 2.27f, t * .66f, .86f); }
        stroke(alpha(0xFFFF2038, .22f), 22); c.drawPath(path, p);
        stroke(alpha(0xFFFF2038, .5f), 11); c.drawPath(path, p);
        stroke(0xFFFF8A94, 4); c.drawPath(path, p);
    }

    /** A tyre with little air is drawn in yellow or red. */
    private static int tyre(int i, int skin) { float p = Extras.psi[i]; return p < Extras.FLAT ? 0xFFFF4D5E : p < Extras.LOW ? OUT : skin; }

    private void circle(float x, float y, float r) {
        path.rewind();
        for (int i = 0; i < 28; i++) to(i == 0, x + r * (float) Math.cos(i * Math.PI / 14), y, .33f + r * (float) Math.sin(i * Math.PI / 14));
        path.close();
    }

    private void wheel(Canvas c, float x, float y, int skin, float a) {
        float dark = y > 0 ? .35f : .85f;                    // the near wheels let the energy behind them be seen
        float in = y - Math.signum(y) * .2f;
        circle(x, in, .33f);
        fill(alpha(0xFF0A101B, dark * .8f)); c.drawPath(path, p);
        stroke(alpha(skin, a * .35f), 1.2f); c.drawPath(path, p);
        circle(x, y, .33f);
        fill(alpha(0xFF0D1524, dark)); c.drawPath(path, p);
        stroke(alpha(skin, a * .18f), 7); c.drawPath(path, p);
        stroke(alpha(skin, a), 2); c.drawPath(path, p);
        circle(x, y, .21f);
        stroke(alpha(skin, a * .6f), 1.4f); c.drawPath(path, p);
        float turn = Hybrid.kmh > 0 ? phase * 6.283f / 5 : 0;
        for (int i = 0; i < 5; i++) {
            float t = -turn + i * 6.283f / 5;
            line(c, x + .05f * (float) Math.cos(t), y, .33f + .05f * (float) Math.sin(t), x + .2f * (float) Math.cos(t), y, .33f + .2f * (float) Math.sin(t), alpha(skin, a * .6f), 1.6f);
        }
    }

    private void face(Canvas c, int f, int s, float w, float... v) {
        path.rewind();
        for (int i = 0; i < v.length; i += 3) to(i == 0, v[i], v[i + 1], v[i + 2]);
        path.close();
        if (f != 0) { fill(f); c.drawPath(path, p); }
        if (s != 0) { stroke(s, w); c.drawPath(path, p); }
    }

    /** The hybrid battery: twelve slices that light up with the charge. */
    private void battery(Canvas c, boolean live) {
        float x0 = .55f, x1 = 1.5f, w = .56f, z0 = .27f, z1 = .52f;
        float soc = live && !Float.isNaN(Hybrid.soc) ? Hybrid.evPercent() : 0;       // as on the dashboard
        int col = soc > 0 && soc < 20 ? OUT : 0xFF35C8FF;
        at((x0 + x1) / 2, 0, z1);
        if (soc > 0) halo(c, qx, qy, sc * .95f, col, .30f);
        int n = 12;
        float d = (x1 - x0) / n;
        for (int i = 0; i < n; i++) {
            float a = x0 + i * d + d * .1f, b = x0 + (i + 1) * d - d * .1f;
            boolean on = soc > (n - 1 - i + .4f) * 100f / n;
            face(c, alpha(col, on ? .55f : .06f), alpha(col, on ? .9f : .3f), 1, a, w, z0, b, w, z0, b, w, z1, a, w, z1);
            face(c, alpha(col, on ? .42f : .05f), alpha(col, on ? .95f : .3f), 1, a, -w, z1, b, -w, z1, b, w, z1, a, w, z1);
        }
        face(c, 0, alpha(col, .8f), 1.6f, x0, -w, z1, x1, -w, z1, x1, w, z1, x0, w, z1);
    }

    private void small(Canvas c, boolean on) {
        float x0 = 1.80f, x1 = 2.06f, a = -.70f, b = -.40f, z0 = .33f, z1 = .60f;
        int col = on ? LOW : 0xFF8292A8;
        at((x0 + x1) / 2, (a + b) / 2, .5f);
        if (on) halo(c, qx, qy, sc * .45f, col, .5f);
        float f = on ? .35f : .08f, e = on ? .95f : .45f;
        face(c, alpha(col, f), alpha(col, e), 1.4f, x0, b, z0, x1, b, z0, x1, b, z1, x0, b, z1);
        face(c, alpha(col, f), alpha(col, e), 1.4f, x0, a, z0, x0, b, z0, x0, b, z1, x0, a, z1);
        face(c, alpha(col, f), alpha(col, e), 1.4f, x0, a, z1, x1, a, z1, x1, b, z1, x0, b, z1);
    }

    private void engine(Canvas c, boolean on, long now, float y) {
        float x0 = -2.0f, x1 = -1.62f, a = y - .22f, b = y + .26f, z0 = .3f, z1 = .72f;
        int col = on ? FUEL : 0xFF8292A8;
        at((x0 + x1) / 2, y, .5f);
        if (on) halo(c, qx, qy, sc * (.62f + .05f * (float) Math.sin(now / 90.0)), col, .55f);
        face(c, alpha(col, on ? .38f : .08f), alpha(col, on ? 1 : .45f), 1.5f, x0, b, z0, x1, b, z0, x1, b, z1, x0, b, z1);
        face(c, alpha(col, on ? .28f : .06f), alpha(col, on ? 1 : .45f), 1.5f, x0, a, z1, x1, a, z1, x1, b, z1, x0, b, z1);
        face(c, alpha(col, on ? .30f : .07f), alpha(col, on ? 1 : .45f), 1.5f, x0, a, z0, x0, b, z0, x0, b, z1, x0, a, z1);
        for (int i = 0; i < 4; i++) {                        // four cylinders
            float yy = a + .06f + i * .12f, lift = on ? .035f * (float) Math.sin(now / 45.0 + i * Math.PI) : 0;
            line(c, -1.81f, yy, z1, -1.81f, yy, z1 + .10f + lift, alpha(col, on ? .95f : .4f), 4);
        }
    }

    private void motor(Canvas c, float y, int color, long now) {
        int col = color == 0 ? 0xFF8292A8 : color;
        at(-1.42f, y, .4f);
        float x = qx, yy = qy;
        if (color != 0) halo(c, x, yy, sc * .5f, col, .6f);
        float r = sc * .20f;
        fill(alpha(0xFF0A101B, .9f)); c.drawCircle(x, yy, r, p);
        stroke(alpha(col, .25f), 8); c.drawCircle(x, yy, r, p);
        stroke(col, 2.4f); c.drawCircle(x, yy, r, p);
        float turn = color != 0 ? phase * 6.283f / 3 : 0;
        for (int i = 0; i < 6; i++) {
            float t = turn + i * 6.283f / 6;
            stroke(alpha(col, i % 2 == 0 ? .95f : .45f), 3);
            c.drawLine(x + r * .38f * (float) Math.cos(t), yy + r * .38f * (float) Math.sin(t), x + r * .74f * (float) Math.cos(t), yy + r * .74f * (float) Math.sin(t), p);
        }
    }

    private void rail(Canvas c, float[] v) {
        path.rewind();
        for (int i = 0; i < v.length; i += 3) to(i == 0, v[i], v[i + 1], v[i + 2]);
        stroke(alpha(0xFF8FB4E0, .16f), 9); c.drawPath(path, p);
        stroke(alpha(0xFF8FB4E0, .35f), 1.5f); c.drawPath(path, p);
    }

    /** Light running along a line; «back» = from its end to its start. */
    private void flow(Canvas c, float[] v, int color, boolean back, float size) {
        int n = v.length / 3;
        float[] px = new float[n], py = new float[n], len = new float[n];
        for (int i = 0; i < n; i++) {
            int k = (back ? n - 1 - i : i) * 3;
            at(v[k], v[k + 1], v[k + 2]);
            px[i] = qx; py[i] = qy;
            if (i > 0) len[i] = len[i - 1] + (float) Math.hypot(px[i] - px[i - 1], py[i] - py[i - 1]);
        }
        path.rewind();
        for (int i = 0; i < n; i++) if (i == 0) path.moveTo(px[i], py[i]); else path.lineTo(px[i], py[i]);
        stroke(alpha(color, .10f), 26 * size); c.drawPath(path, p);
        stroke(alpha(color, .22f), 13 * size); c.drawPath(path, p);
        stroke(alpha(color, .75f), 4.5f * size); c.drawPath(path, p);
        float total = len[n - 1], step = 92 * u * size, tail = 62 * u * size;
        for (float h = phase * step; h < total + tail; h += step) {
            for (int k = 0; k < 7; k++) {                    // a comet: brighter and wider towards the head
                float a = h - tail * (7 - k) / 7, b = h - tail * (6 - k) / 7;
                if (b <= 0 || a >= total) continue;
                along(px, py, len, Math.max(0, a));
                float x0 = qx, y0 = qy;
                along(px, py, len, Math.min(total, b));
                stroke(alpha(0xFFFFFFFF, .10f + k * .13f), (2.5f + k * .75f) * size);
                c.drawLine(x0, y0, qx, qy, p);
            }
            if (h > total) continue;
            along(px, py, len, h);
            halo(c, qx, qy, 17 * u * size, color, .9f);
        }
        if (size > 1) {                                      // chevrons: the direction is clear even in a glance
            for (int k = 1; k <= 3; k++) {
                float at = total * (.18f + k * .2f);
                along(px, py, len, at + 9 * u);
                float x1 = qx, y1 = qy;
                along(px, py, len, at - 5 * u);
                float dx = x1 - qx, dy = y1 - qy, l = (float) Math.hypot(dx, dy);
                if (l < 1) continue;
                dx /= l; dy /= l;
                float wing = 15 * u;
                path.rewind();
                path.moveTo(qx - dy * wing, qy + dx * wing);
                path.lineTo(x1, y1);
                path.lineTo(qx + dy * wing, qy - dx * wing);
                stroke(alpha(color, .3f), 9); c.drawPath(path, p);
                stroke(0xFFFFFFFF, 3); c.drawPath(path, p);
            }
        }
    }

    private void along(float[] px, float[] py, float[] len, float d) {
        int i = 1;
        while (i < len.length - 1 && len[i] < d) i++;
        float t = len[i] == len[i - 1] ? 0 : (d - len[i - 1]) / (len[i] - len[i - 1]);
        qx = px[i - 1] + (px[i] - px[i - 1]) * t;
        qy = py[i - 1] + (py[i] - py[i - 1]) * t;
    }
}
