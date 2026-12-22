package tv.glass.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import java.util.WeakHashMap;

/** Broad app-coloured light on near-black. One opaque, dithered gradient
 *  covers the screen in a single pass, and dithering breaks up the colour
 *  steps that would otherwise show as rings on a TV panel.
 *
 *  <p>Shaders are built only on resize or app selection. A new colour is a
 *  second gradient faded in over ~220 ms by paint alpha, so the fade itself
 *  allocates nothing. Each banner's colour is sampled once (cached by bitmap
 *  identity) instead of on every focus. */
final class AmbientBackgroundView extends View {
    private static final int BASE = 0xFF050609;
    /** Strength of the app colour at the centre of the light. */
    private static final float PEAK = .41f;
    /** Three stops at most: Skia evaluates those in the shader, where the
     *  dither works on the exact colour. With more it samples an 8-bit
     *  lookup strip on weak GPUs, and the rings come back. The middle stop
     *  flattens the centre, which would otherwise come to a visible point;
     *  the outer edge only reaches the far corner of the screen. */
    private static final float[] POSITIONS = {0f, .4f, 1f};
    private static final float[] STRENGTH = {1f, .7f, 0f};
    private final Paint settled = new Paint(Paint.DITHER_FLAG);
    private final Paint incoming = new Paint(Paint.DITHER_FLAG);
    private final float[] hsv = new float[3];
    /** Colour picked for each banner bitmap; weak keys drop with the bitmap. */
    private final WeakHashMap<Bitmap, Integer> sampled = new WeakHashMap<>();
    /** Colour of {@link #settled}, and the one being shown or faded to. */
    private int tint = Color.rgb(113, 43, 21);
    private int target = tint;
    /** 0 = only {@link #settled} is drawn. */
    private float mix;
    private ValueAnimator fade;
    AmbientBackgroundView(Context c) {
        super(c);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void select(Bitmap banner) {
        if (banner == null || banner.isRecycled()) return;
        Integer cached = sampled.get(banner);
        int color = cached != null ? cached : sample(banner);
        if (cached == null) { if (sampled.size() > 64) sampled.clear(); sampled.put(banner, color); }
        if (color == target) return;
        if (fade != null) fade.cancel();
        if (mix > 0f) {   // interrupted: carry on from the colour on screen
            tint = blend(tint, target, mix);
            settled.setShader(light(tint));
            mix = 0f;
        }
        target = color;
        Shader next = light(color);
        if (next == null || !isShown()) { settle(next); return; }
        incoming.setShader(next);
        fade = ValueAnimator.ofFloat(0f, 1f).setDuration(220);
        fade.addUpdateListener(a -> {
            mix = a.getAnimatedFraction();
            if (mix >= 1f) settle(incoming.getShader());
            else invalidate();
        });
        fade.start();
    }
    private void settle(Shader shader) {
        tint = target; mix = 0f;
        settled.setShader(shader);
        incoming.setShader(null);
        invalidate();
    }
    @Override protected void onDetachedFromWindow() {
        if (fade != null) fade.cancel();
        if (mix > 0f) settle(incoming.getShader());
        super.onDetachedFromWindow();
    }
    private int sample(Bitmap banner) {
        float[] weights = new float[12];
        long[] red = new long[12], green = new long[12], blue = new long[12];
        int[] count = new int[12];
        int step = Math.max(2, Math.min(banner.getWidth(), banner.getHeight()) / 20);
        for (int y = 0; y < banner.getHeight(); y += step) {
            for (int x = 0; x < banner.getWidth(); x += step) {
                int c = banner.getPixel(x, y);
                if (Color.alpha(c) < 128) continue;
                Color.colorToHSV(c, hsv);
                if (hsv[1] < .25f || hsv[2] < .18f) continue;
                int bin = Math.min(11, (int)(hsv[0] / 30));
                weights[bin] += hsv[1] * hsv[2];
                red[bin] += Color.red(c); green[bin] += Color.green(c); blue[bin] += Color.blue(c);
                count[bin]++;
            }
        }
        int best = 0;
        for (int i = 1; i < 12; i++) if (weights[i] > weights[best]) best = i;
        int color = Color.rgb(36, 39, 55);
        if (count[best] > 0) {
            Color.colorToHSV(Color.rgb((int)(red[best]/count[best]),
                    (int)(green[best]/count[best]), (int)(blue[best]/count[best])), hsv);
            hsv[1] *= .83f; hsv[2] = .44f;
            color = Color.HSVToColor(hsv);
        }
        return color;
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (fade != null) fade.cancel();
        settle(light(target));
    }
    /** Opaque falloff from the tinted centre to the base colour, or null
     *  before layout. */
    private Shader light(int rgb) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return null;
        int[] colors = new int[STRENGTH.length];
        for (int i = 0; i < colors.length; i++) colors[i] = blend(BASE, rgb, PEAK * STRENGTH[i]);
        RadialGradient g = new RadialGradient(0, 0, 1, colors, POSITIONS, Shader.TileMode.CLAMP);
        Matrix m = new Matrix(); m.setScale(w * .85f, h * 1.02f); m.postTranslate(w * .24f, h * .39f);
        g.setLocalMatrix(m);
        return g;
    }
    private static int blend(int from, int to, float t) {
        return Color.rgb(
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t));
    }
    @Override protected void onDraw(Canvas c) {
        c.drawRect(0, 0, getWidth(), getHeight(), settled);
        if (mix > 0f) {
            incoming.setAlpha(Math.round(255 * mix));
            c.drawRect(0, 0, getWidth(), getHeight(), incoming);
        }
    }
}
