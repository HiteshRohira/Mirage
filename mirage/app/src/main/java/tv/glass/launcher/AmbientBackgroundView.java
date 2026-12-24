package tv.glass.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.Half;
import android.util.LruCache;
import android.view.View;
import java.nio.IntBuffer;
import java.util.WeakHashMap;

/** Broad app-coloured light on near-black. Each colour is one
 *  small picture stretched over the screen, which a TV's graphics chip paints
 *  in a third of the time it needs for a radial gradient. It holds more than
 *  8 bits per colour, so the light falls off as finely as the panel can show.
 *
 *  <p>With motion on, a new colour is a second pass faded in by paint alpha.
 *  Each banner's colour is sampled once, on the thread that loaded it ({@link #prepare}), so moving the selection only looks it up. */
final class AmbientBackgroundView extends View {
    private static final int BASE = 0xFF050609;
    /** Strength of the app colour at the centre of the light. */
    private static final float PEAK = .41f;
    /** Size of the picture, and the number of shades it is built from. */
    private static final int MAP_W = 160, MAP_H = 90, STEPS = 1024;
    private static short[] distances;
    /** The last few colours, about 115 KB each. */
    private final LruCache<Integer, Shader> lights = new LruCache<>(8);
    /** The middle stop flattens the centre, which would otherwise come to a
     *  visible point; the outer edge only reaches the far corner of the screen. */
    private static final float[] POSITIONS = {0f, .4f, 1f};
    private static final float[] STRENGTH = {1f, .7f, 0f};
    /** The same lights as they look through a sheet's scrim. */
    private final LruCache<Integer, Shader> dimmed = new LruCache<>(4);
    private final Paint shaded = new Paint(Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** The part of the screen a sheet hides, and where the scrim's own band starts. */
    private final android.graphics.Rect hole = new android.graphics.Rect();
    private int bandTop;
    private boolean covered;
    private final Paint settled = new Paint(Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint incoming = new Paint(Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** Colour picked for each banner bitmap; weak keys drop with the bitmap.
     *  Shared by the artwork threads and the UI: guarded by itself. */
    private static final WeakHashMap<Bitmap, Integer> SAMPLED = new WeakHashMap<>();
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
    /** A sheet is open over {@code sheet}, with its scrim. Painting the light
     *  darker, and only where it can be seen, saves the graphics chip two
     *  passes over the screen. Above {@code band} the scrim is part of this
     *  picture; from there down the sheet's window still draws it. */
    void cover(android.graphics.Rect sheet, int band) {
        hole.set(sheet); bandTop = band; covered = true;
        shaded.setShader(shade(target));
        invalidate();
    }
    void uncover() {
        if (!covered) return;
        covered = false;
        invalidate();
    }
    /** Has the darker light ready before a sheet asks for it. */
    void prepareCover() { shade(target); }
    private Shader shade(int rgb) {
        Shader known = dimmed.get(rgb);
        if (known != null) return known;
        Shader s = paint(rgb, 1f - SCRIM / 255f);
        if (s != null) dimmed.put(rgb, s);
        return s;
    }
    /** Opacity of the black over Home while a sheet is open. */
    static final int SCRIM = 0x40;
    void select(Bitmap banner) {
        if (banner == null || banner.isRecycled()) return;
        int color = colorOf(banner);
        if (color == target) return;
        if (fade != null) fade.cancel();
        if (mix > 0f) {   // interrupted: carry on from the colour on screen
            tint = blend(tint, target, mix);
            settled.setShader(light(tint));
            mix = 0f;
        }
        target = color;
        Shader next = light(color);
        if (NavigationMotion.instant() || next == null || !isShown()) { settle(next); return; }
        incoming.setShader(next);
        fade = ValueAnimator.ofFloat(0f, 1f).setDuration(NavigationMotion.ms(220));
        fade.addUpdateListener(a -> {
            mix = a.getAnimatedFraction();
            if (mix >= 1f) settle(incoming.getShader());
            else invalidate();
        });
        fade.start();
    }
    private void settle(Shader shader) {
        tint = target; mix = 0f;
        if (covered) shaded.setShader(shade(target));
        settled.setShader(shader);
        invalidate();
    }
    @Override protected void onDetachedFromWindow() {
        if (fade != null) fade.cancel();
        if (mix > 0f) settle(incoming.getShader());
        super.onDetachedFromWindow();
    }
    /** Picks the banner's colour ahead of time. Any thread. */
    static void prepare(Bitmap banner) {
        if (banner != null && !banner.isRecycled()) colorOf(banner);
    }
    /** The colour found for this banner earlier, kept with it on disk. Any thread. */
    static void prepare(Bitmap banner, int color) { synchronized (SAMPLED) { SAMPLED.put(banner, color); } }
    static int colorOf(Bitmap banner) {
        synchronized (SAMPLED) {
            Integer known = SAMPLED.get(banner);
            if (known != null) return known;
        }
        int color = sample(banner);
        synchronized (SAMPLED) { SAMPLED.put(banner, color); }
        return color;
    }
    private static int sample(Bitmap banner) {
        float[] weights = new float[12];
        int[] red = new int[12], green = new int[12], blue = new int[12], count = new int[12];
        int width = banner.getWidth(), height = banner.getHeight();
        int step = Math.max(2, Math.min(width, height) / 20);
        int[] row = new int[width];
        for (int y = 0; y < height; y += step) {
            banner.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x += step) {
                int c = row[x];
                if (c >>> 24 < 128) continue;
                int r = c >> 16 & 0xff, g = c >> 8 & 0xff, b = c & 0xff;
                int max = Math.max(r, Math.max(g, b)), delta = max - Math.min(r, Math.min(g, b));
                // Color.colorToHSV, inlined: it is a native call per pixel.
                if (delta == 0) continue;
                float saturation = (float) delta / max, value = max / 255f;
                if (saturation < .25f || value < .18f) continue;
                float hue = 60 * (r == max ? (float) (g - b) / delta
                        : g == max ? 2 + (float) (b - r) / delta
                        : 4 + (float) (r - g) / delta);
                if (hue < 0) hue += 360;
                int bin = Math.min(11, (int) (hue / 30));
                weights[bin] += saturation * value;
                red[bin] += r; green[bin] += g; blue[bin] += b;
                count[bin]++;
            }
        }
        int best = 0;
        for (int i = 1; i < 12; i++) if (weights[i] > weights[best]) best = i;
        if (count[best] == 0) return Color.rgb(36, 39, 55);
        float[] hsv = new float[3];
        Color.colorToHSV(Color.rgb(red[best] / count[best],
                green[best] / count[best], blue[best] / count[best]), hsv);
        hsv[1] *= .83f; hsv[2] = .44f;
        return Color.HSVToColor(hsv);
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (fade != null) fade.cancel();
        lights.evictAll(); dimmed.evictAll();
        settle(light(target));
        if (covered) shaded.setShader(shade(target));
    }
    /** For each point of the picture, its distance from the centre of the
     *  light in {@link #STEPS}; the same for every colour. */
    private static short[] distances() {
        short[] map = new short[MAP_W * MAP_H];
        for (int y = 0, i = 0; y < MAP_H; y++) {
            float dy = ((y + .5f) / MAP_H - .39f) / 1.02f;
            for (int x = 0; x < MAP_W; x++) {
                float dx = ((x + .5f) / MAP_W - .24f) / .85f;
                map[i++] = (short) Math.min(STEPS - 1,
                        Math.round((float) Math.sqrt(dx * dx + dy * dy) * (STEPS - 1)));
            }
        }
        return map;
    }
    /** Opaque falloff from the tinted centre to the base colour, or null
     *  before layout. */
    private Shader light(int rgb) {
        Shader known = lights.get(rgb);
        if (known != null) return known;
        Shader light = paint(rgb, 1f);
        if (light != null) lights.put(rgb, light);
        return light;
    }
    @android.annotation.SuppressLint("HalfFloat")   // packing pixels, not arithmetic
    private Shader paint(int rgb, float level) {
        if (getWidth() == 0 || getHeight() == 0) return null;
        if (distances == null) distances = distances();
        int[] redGreen = new int[STEPS], blueAlpha = new int[STEPS];
        int opaque = (Half.toHalf(1f) & 0xFFFF) << 16;
        for (int i = 0; i < STEPS; i++) {
            float d = i / (STEPS - 1f);
            float s = PEAK * (d < POSITIONS[1]
                    ? STRENGTH[0] + (STRENGTH[1] - STRENGTH[0]) * d / POSITIONS[1]
                    : STRENGTH[1] * (1f - d) / (1f - POSITIONS[1]));
            redGreen[i] = mix(Color.red(BASE), Color.red(rgb), s, level)
                    | mix(Color.green(BASE), Color.green(rgb), s, level) << 16;
            blueAlpha[i] = mix(Color.blue(BASE), Color.blue(rgb), s, level) | opaque;
        }
        int[] pixels = new int[MAP_W * MAP_H * 2];
        for (int i = 0, p = 0; i < distances.length; i++) {
            pixels[p++] = redGreen[distances[i]];
            pixels[p++] = blueAlpha[distances[i]];
        }
        Bitmap picture = Bitmap.createBitmap(MAP_W, MAP_H, Bitmap.Config.RGBA_F16);
        picture.copyPixelsFromBuffer(IntBuffer.wrap(pixels));
        BitmapShader light = new BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix stretch = new Matrix();
        stretch.setScale(getWidth() / (float) MAP_W, getHeight() / (float) MAP_H);
        light.setLocalMatrix(stretch);
        return light;
    }
    /** One colour channel as a half-precision number. */
    @android.annotation.SuppressLint("HalfFloat")
    private static int mix(int from, int to, float t, float level) {
        return Half.toHalf((from + (to - from) * t) / 255f * level) & 0xFFFF;
    }
    private static int blend(int from, int to, float t) {
        return Color.rgb(
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t));
    }
    @Override protected void onDraw(Canvas c) {
        if (covered && mix == 0f) {
            int w = getWidth(), h = getHeight();
            c.drawRect(0, 0, hole.left, bandTop, shaded);
            c.drawRect(0, bandTop, hole.left, h, settled);
            c.drawRect(hole.left, 0, hole.right, hole.top, shaded);
            c.drawRect(hole.left, hole.bottom, hole.right, h, shaded);
            c.drawRect(hole.right, 0, w, h, shaded);
            return;
        }
        c.drawRect(0, 0, getWidth(), getHeight(), settled);
        if (mix > 0f) {
            incoming.setAlpha(Math.round(255 * mix));
            c.drawRect(0, 0, getWidth(), getHeight(), incoming);
        }
    }
}
