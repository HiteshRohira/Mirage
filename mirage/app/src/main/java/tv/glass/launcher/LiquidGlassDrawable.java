package tv.glass.launcher;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/**
 * Quiet glass surface: an optional blurred backdrop, one flat tint and, on
 * large surfaces only, a hairline that is slightly brighter along the top.
 * Rows are a flat plate with no edge, so a list reads as one calm group and
 * the solid selected row is the only thing that stands out.
 *
 * <p>Android 11 has no live backdrop blur, so sheets receive a downsampled,
 * pre-blurred capture of the window from {@link GlassBackdrop}. Panels keep
 * the same dark tint with or without one; the blur fades in underneath and
 * the tint thins a little, so text contrast never depends on what is behind.
 *
 * <p>Rows switch between idle and selected with {@link #setSelected}: the
 * fills are plain colours, so focus moves allocate nothing.
 */
final class LiquidGlassDrawable extends Drawable {
    enum Style { PANEL, SURFACE, ROW, SELECTED }

    /** Panel tint is opaque RGB; its alpha comes from {@link #PANEL_ALPHA}. */
    private static final int PANEL_FILL = 0xFF17181D;
    private static final int PANEL_ALPHA = 0xF2;
    private static final int PANEL_ALPHA_ON_BACKDROP = 0xD1;
    private static final int SURFACE_FILL = 0x1CFFFFFF;
    private static final int ROW_FILL = 0x14FFFFFF;
    private static final int SELECTED_FILL = 0xFFF2F1F4;
    /** Top-to-bottom hairline for panels and surfaces; rows have none. */
    private static final int[] RIM = {0x38FFFFFF, 0x14FFFFFF};
    private static final long BACKDROP_FADE_MS = 180;

    private Style style;
    private final float radius;
    private final float rimWidth;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private Paint backdropPaint;
    private Matrix backdropMatrix;
    private int[] location;
    private Bitmap backdrop;
    private float backdropScale = 1f;
    private long backdropShownAt;
    private View host;
    private ColorFilter colorFilter;
    private int alpha = 255;

    LiquidGlassDrawable(Style style, float radius, float density) {
        this.style = style;
        this.radius = radius;
        this.rimWidth = Math.max(1f, density * 0.75f);
        fill.setStyle(Paint.Style.FILL);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(rimWidth);
    }

    Style style() { return style; }
    float radius() { return radius; }

    /** Switch a row between idle and selected without allocating. */
    void setSelected(boolean selected) {
        if (style != Style.ROW && style != Style.SELECTED) return;
        Style next = selected ? Style.SELECTED : Style.ROW;
        if (next == style) return;
        style = next;
        invalidateSelf();
    }

    /** Show a blurred window capture behind this surface, fading it in.
     *  {@code scale} is capture pixels per window pixel; {@code view} is the
     *  view this drawable is the background of, used to align the capture. */
    void setBackdrop(Bitmap bitmap, float scale, View view) {
        if (bitmap == backdrop && view == host) return;
        boolean wasShowing = backdrop != null;
        backdrop = bitmap;
        backdropScale = scale;
        host = view;
        if (bitmap != null) {
            if (backdropPaint == null) {
                backdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                backdropMatrix = new Matrix();
                location = new int[2];
                ColorMatrix tone = new ColorMatrix();
                tone.setSaturation(1.15f);
                // Darker than the scene, so a bright tile behind stays muted.
                ColorMatrix darken = new ColorMatrix();
                darken.setScale(.78f, .78f, .78f, 1f);
                tone.postConcat(darken);
                backdropPaint.setColorFilter(new ColorMatrixColorFilter(tone));
            }
            backdropPaint.setShader(new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            // A replacement capture swaps in place; only the first one fades.
            if (!wasShowing) backdropShownAt = SystemClock.uptimeMillis();
        } else if (backdropPaint != null) {
            backdropPaint.setShader(null);
        }
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect b) {
        super.onBoundsChange(b);
        rim.setShader(b.isEmpty() || !hasRim() ? null : new LinearGradient(0f, b.top, 0f, b.bottom,
                RIM, null, Shader.TileMode.CLAMP));
    }

    private boolean hasRim() { return style == Style.PANEL || style == Style.SURFACE; }

    private int fillColor() {
        switch (style) {
            case PANEL: return PANEL_FILL;
            case SURFACE: return SURFACE_FILL;
            case SELECTED: return SELECTED_FILL;
            default: return ROW_FILL;
        }
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty() || alpha == 0) return;
        rect.set(b);
        int color = fillColor();
        int fillAlpha = color >>> 24;
        if (style == Style.PANEL) {
            fillAlpha = PANEL_ALPHA;
            if (backdrop != null && host != null) {
                float t = Math.min(1f, (SystemClock.uptimeMillis() - backdropShownAt) / (float) BACKDROP_FADE_MS);
                // Align the capture with the screen. The resting position is
                // used, so the short slide-in moves the blur with the sheet.
                host.getLocationInWindow(location);
                float x = location[0] - host.getTranslationX();
                float y = location[1] - host.getTranslationY();
                float inv = 1f / backdropScale;
                backdropMatrix.setScale(inv, inv);
                backdropMatrix.postTranslate(-x, -y);
                backdropPaint.getShader().setLocalMatrix(backdropMatrix);
                backdropPaint.setAlpha(Math.round(255 * t * alpha / 255f));
                canvas.drawRoundRect(rect, radius, radius, backdropPaint);
                fillAlpha = Math.round(PANEL_ALPHA + (PANEL_ALPHA_ON_BACKDROP - PANEL_ALPHA) * t);
                if (t < 1f) invalidateSelf();
            }
        }
        fill.setColor(color);
        fill.setAlpha(fillAlpha * alpha / 255);
        canvas.drawRoundRect(rect, radius, radius, fill);
        if (!hasRim()) return;
        rim.setAlpha(alpha);
        float inset = rimWidth / 2f;
        rect.inset(inset, inset);
        float r = Math.max(0f, radius - inset);
        canvas.drawRoundRect(rect, r, r, rim);
    }

    @Override public void getOutline(Outline outline) {
        Rect b = getBounds();
        if (b.isEmpty()) outline.setEmpty();
        else outline.setRoundRect(b, radius);
        // Elevated sheets cast a full shadow; smaller glass casts a soft one.
        outline.setAlpha(style == Style.PANEL ? 1f : 0.5f);
    }

    @Override public void setAlpha(int a) {
        a = Math.max(0, Math.min(255, a));
        if (a == alpha) return;
        alpha = a;
        invalidateSelf();
    }

    @Override public int getAlpha() { return alpha; }

    @Override public void setColorFilter(ColorFilter cf) {
        colorFilter = cf;
        fill.setColorFilter(cf);
        rim.setColorFilter(cf);
        // The backdrop keeps its own tone filter; dim it with the rest by
        // folding the external filter in only when one is set.
        if (backdropPaint != null && cf != null) backdropPaint.setColorFilter(cf);
        invalidateSelf();
    }

    @Override public ColorFilter getColorFilter() { return colorFilter; }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
