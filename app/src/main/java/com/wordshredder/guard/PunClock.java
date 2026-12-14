package com.wordshredder.guard;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.io.File;
import java.util.Locale;

/**
 * ⏱ The live punishment clock (the same as in Word Shredder and the parent remotes): a 60-minute kitchen timer on the frame picture
 * (Studio → ⏱ Punishment clock, else the built-in punclock.webp). Red = time left (all red while more than 60 min are left),
 * the minute hand on the edge of the red, a ticking second hand, "PUNISHMENT TIME: h:mm:ss" on the sign.
 * When it reaches 0 (or crack() is called) the ice cracks; then the window plays Mom's / Dad's "punishment: unlocked" video.
 * Cheap: one redraw a second; the frame is decoded once per window.
 */
final class PunClock extends View {
    // the dial and the sign in the frame picture (830 × 865), the same numbers as PCLK_G in the pages
    private static final float FW = 830f, FH = 865f, CX = 415f, CY = 432.5f, RAD = 229f, SX = 417f, SY = 764f, SW = 388f;

    private final Bitmap frame;
    private final long leftAt0, t0;                 // ms left when the window was built, and when (elapsed realtime)
    private final Runnable onZero;
    private boolean zeroSent = false;
    private long crackAt = 0;                       // when the cracks started (0 = not yet)
    private final Paint red = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG), hand = new Paint(Paint.ANTI_ALIAS_FLAG),
        handLine = new Paint(Paint.ANTI_ALIAS_FLAG), sec = new Paint(Paint.ANTI_ALIAS_FLAG), flake = new Paint(Paint.ANTI_ALIAS_FLAG),
        cap = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG), textEdge = new Paint(Paint.ANTI_ALIAS_FLAG),
        crack = new Paint(Paint.ANTI_ALIAS_FLAG), flash = new Paint(Paint.ANTI_ALIAS_FLAG), bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF(CX - RAD, CY - RAD, CX + RAD, CY + RAD), dst = new RectF();
    private float[][] cracks;

    PunClock(Context c, long leftMs, Runnable onZero) {
        super(c);
        this.leftAt0 = leftMs;
        this.t0 = SystemClock.elapsedRealtime();
        this.onZero = onZero;
        Bitmap b = null;
        try {
            File f = new File(c.getFilesDir(), "clock.img");                   // Studio's frame
            if (f.exists() && f.length() > 0) b = BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable ignored) {
        }
        if (b == null) try {
            b = BitmapFactory.decodeResource(c.getResources(), com.wordshredder.guard.R.drawable.punclock);
        } catch (Throwable ignored) {
        }
        frame = b;
        red.setShader(new RadialGradient(CX, CY, RAD, new int[]{0x73FF5A4A, 0x9EE01A2A, 0xC7B0001A}, new float[]{0f, .8f, 1f}, Shader.TileMode.CLAMP));
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(3);
        edge.setColor(0xFFFF8B7D);
        hand.setColor(0xFF1D1208);
        handLine.setStyle(Paint.Style.STROKE);
        handLine.setStrokeWidth(2.5f);
        handLine.setColor(0xFFF3D9A6);
        sec.setColor(0xFFFF2B3A);
        sec.setStrokeWidth(4);
        sec.setStrokeCap(Paint.Cap.ROUND);
        flake.setColor(Color.WHITE);
        flake.setStrokeWidth(3.2f);
        flake.setStrokeCap(Paint.Cap.ROUND);
        cap.setColor(0xFF0E3550);
        text.setColor(0xFF0B2C4D);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        text.setTextSize(31);
        textEdge.set(text);
        textEdge.setColor(0xFFE9F8FF);
        textEdge.setStyle(Paint.Style.STROKE);
        textEdge.setStrokeWidth(5);
        crack.setStyle(Paint.Style.STROKE);
        crack.setStrokeWidth(5);
        crack.setStrokeCap(Paint.Cap.ROUND);
        crack.setStrokeJoin(Paint.Join.ROUND);
        crack.setColor(0xFFF2FBFF);
        crack.setShadowLayer(6, 0, 0, 0xFF8FDCFF);
        flash.setColor(Color.WHITE);
        setLayerType(LAYER_TYPE_SOFTWARE, null);                                // the crack glow (shadow layer)
    }

    long left() {
        return Math.max(0, leftAt0 - (SystemClock.elapsedRealtime() - t0));
    }

    boolean cracking() {
        return crackAt > 0;
    }

    /** 💥 the ice cracks (about 2.4 s), then done runs once. */
    void crack(Runnable done) {
        if (crackAt > 0) return;
        crackAt = SystemClock.elapsedRealtime();
        zeroSent = true;
        long s = 7;
        cracks = new float[12][];
        float ox = CX + 18, oy = CY - 26;
        for (int i = 0; i < 11; i++) {                                          // the same pattern as the pages
            s = (s * 9301 + 49297) % 233280;
            double a = i / 11.0 * Math.PI * 2 + s / 233280.0 * .4;
            float[] p = new float[14];
            p[0] = ox;
            p[1] = oy;
            for (int k = 1; k <= 6; k++) {
                s = (s * 9301 + 49297) % 233280;
                double rr = RAD * k / 6.0 * (.88 + s / 233280.0 * .14);
                s = (s * 9301 + 49297) % 233280;
                a += (s / 233280.0 - .5) * .5;
                p[k * 2] = (float) (ox + rr * Math.sin(a));
                p[k * 2 + 1] = (float) (oy - rr * Math.cos(a));
            }
            cracks[i] = p;
        }
        float[] ring = new float[26];
        for (int i = 0; i <= 12; i++) {
            s = (s * 9301 + 49297) % 233280;
            double a = i / 12.0 * Math.PI * 2, rr = RAD * (.34 + s / 233280.0 * .1);
            ring[i * 2] = (float) (ox + rr * Math.sin(a));
            ring[i * 2 + 1] = (float) (oy - rr * Math.cos(a));
        }
        cracks[11] = ring;
        invalidate();
        postDelayed(done, 2_600);
    }

    private static String hms(long ms) {
        long s = (ms + 999) / 1000;
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float k = Math.min(w / FW, h / FH);
        c.save();
        c.translate((w - FW * k) / 2, (h - FH * k) / 2);
        c.scale(k, k);
        if (frame != null) {
            dst.set(0, 0, FW, FH);
            c.drawBitmap(frame, null, dst, bmp);
        }
        long left = left();
        float crackT = crackAt > 0 ? (SystemClock.elapsedRealtime() - crackAt) / 1000f : -1;
        int alpha = crackT < 0 ? 255 : (int) (255 * Math.max(0, 1 - Math.max(0, crackT - .9f) / .7f));   // red and hands fade away
        if (alpha > 0) {
            float f = Math.min(1f, left / 3_600_000f);
            red.setAlpha(alpha);
            edge.setAlpha(alpha);
            if (f >= .9999f) {
                c.drawCircle(CX, CY, RAD, red);
                c.drawCircle(CX, CY, RAD, edge);
            } else if (f > 0) {
                path.reset();
                path.moveTo(CX, CY);
                path.arcTo(oval, -90, f * 360);
                path.close();
                c.drawPath(path, red);
                c.drawPath(path, edge);
            }
            c.save();                                                            // minute hand on the edge of the red
            c.rotate(f * 360, CX, CY);
            path.reset();
            path.moveTo(CX - 9, CY + 22);
            path.lineTo(CX - 5, CY - RAD * .8f);
            path.lineTo(CX, CY - RAD * .9f);
            path.lineTo(CX + 5, CY - RAD * .8f);
            path.lineTo(CX + 9, CY + 22);
            path.close();
            hand.setAlpha(alpha);
            handLine.setAlpha(alpha);
            c.drawPath(path, hand);
            c.drawPath(path, handLine);
            c.restore();
            long secs = ((left + 999) / 1000) % 60;                             // ticking second hand
            c.save();
            c.rotate((360 - secs * 6) % 360, CX, CY);
            sec.setAlpha(alpha);
            c.drawLine(CX, CY + 40, CX, CY - RAD * .93f, sec);
            c.drawCircle(CX, CY + 40, 7, sec);
            c.restore();
            cap.setAlpha(alpha);                                                 // ❄ the cap
            c.drawCircle(CX, CY, 17, cap);
            flake.setAlpha(alpha);
            for (int i = 0; i < 6; i++) {
                c.save();
                c.rotate(i * 60, CX, CY);
                c.drawLine(CX, CY, CX, CY - 25, flake);
                c.drawLine(CX, CY - 15, CX + 8, CY - 20, flake);
                c.drawLine(CX, CY - 15, CX - 8, CY - 20, flake);
                c.restore();
            }
        }
        String t = crackT >= 0 ? "🔓 TIME IS UP!" : "PUNISHMENT TIME: " + hms(left);
        float tw = text.measureText(t);
        float sx = tw > SW ? SW / tw : 1f;
        c.save();
        c.scale(sx, 1, SX, SY);
        float base = SY - (text.descent() + text.ascent()) / 2;
        c.drawText(t, SX, base, textEdge);
        c.drawText(t, SX, base, text);
        c.restore();
        if (crackT >= 0 && cracks != null) {                                     // 💥 cracks grow, then a white flash on the ice
            float g = Math.min(1f, crackT / .9f);
            for (int i = 0; i < cracks.length; i++) {
                float[] p = cracks[i];
                int n = p.length / 2, upto = Math.max(1, (int) (g * (n - 1) + .999f));
                path.reset();
                path.moveTo(p[0], p[1]);
                for (int j = 1; j <= upto && j < n; j++) path.lineTo(p[j * 2], p[j * 2 + 1]);
                c.drawPath(path, crack);
            }
            if (crackT > 1.2f) {
                float x = (crackT - 1.2f) / 1.3f;
                flash.setAlpha((int) (255 * (x < .35f ? x / .35f * .9f : Math.max(.15f, .9f - (x - .35f) / .65f * .75f))));
                c.drawCircle(CX, CY, RAD, flash);
            }
        }
        c.restore();
        if (crackAt > 0) {
            if (crackT < 2.6f) postInvalidateDelayed(33);
        } else if (left <= 0) {
            if (!zeroSent) {
                zeroSent = true;
                post(onZero);
            }
        } else postInvalidateDelayed(Math.max(50, left % 1000 + 5));            // tick on the second
    }
}
