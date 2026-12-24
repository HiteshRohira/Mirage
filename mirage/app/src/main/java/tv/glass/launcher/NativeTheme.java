package tv.glass.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

/** Shared, allocation-light material and type for the ambient launcher. */
final class NativeTheme {
    /** Type ramp in {@link #px} units (1280-wide screen; x1.5 at 1080p).
     *  Nothing on a TV goes below {@link #CAPTION}: it is read from a sofa. */
    static final float DISPLAY = 40, TITLE = 26, ROW = 18, BODY = 16, CAPTION = 14;
    /** Text on glass, then on the solid selected row. */
    static final int TEXT = 0xFFF6F5F8, TEXT_DIM = 0xB3F6F5F8;
    static final int ON_SELECTED = 0xFF15151A, ON_SELECTED_DIM = 0xFF5B5A63;
    /** One status vocabulary for every dot, badge and toggle. */
    static final int OK = 0xFF5FD08F, BUSY = 0xFFF2C46B, ERROR = 0xFFFF7A6E, ACTIVE = 0xFF7DB4FF, OFF = 0x66FFFFFF;
    /** Corner radii: the sheet itself, and every tile, card and row on it. */
    static final float R_SHEET = 30, R_ROW = 18;

    private static Typeface light, regular, medium;
    static synchronized void init(Context context) {
        if (regular != null) return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) { buildFonts(context); return; }
            light = new Typeface.Builder(context.getAssets(), "fonts/outfit.ttf")
                    .setFontVariationSettings("'wght' 300").setWeight(300).build();
            regular = new Typeface.Builder(context.getAssets(), "fonts/outfit.ttf")
                    .setFontVariationSettings("'wght' 400").setWeight(400).build();
            medium = new Typeface.Builder(context.getAssets(), "fonts/outfit.ttf")
                    .setFontVariationSettings("'wght' 500").setWeight(500).build();
        } catch (RuntimeException | java.io.IOException ignored) {
            light = Typeface.create("sans-serif-light", Typeface.NORMAL);
            regular = Typeface.create("sans-serif", Typeface.NORMAL);
            medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        }
    }
    /** One family with the three weights: each separate typeface would read the
     *  file and go through all of the system's fonts again. */
    @android.annotation.TargetApi(29)
    private static void buildFonts(Context context) throws java.io.IOException {
        java.nio.ByteBuffer file;
        try (java.io.InputStream in = context.getAssets().open("fonts/outfit.ttf")) {
            byte[] chunk = new byte[16384];
            file = java.nio.ByteBuffer.allocateDirect(in.available());   // an asset: all of it
            for (int n; file.hasRemaining() && (n = in.read(chunk, 0, Math.min(chunk.length, file.remaining()))) > 0; )
                file.put(chunk, 0, n);
            file.flip();
        }
        android.graphics.fonts.FontFamily.Builder family = null;
        for (int weight = 300; weight <= 500; weight += 100) {
            android.graphics.fonts.Font font = new android.graphics.fonts.Font.Builder(file)
                    .setFontVariationSettings("'wght' " + weight).setWeight(weight).build();
            if (family == null) family = new android.graphics.fonts.FontFamily.Builder(font);
            else family.addFont(font);
        }
        light = new Typeface.CustomFallbackBuilder(family.build())
                .setStyle(new android.graphics.fonts.FontStyle(300,
                        android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT)).build();
        medium = Typeface.create(light, 500, false);
        regular = Typeface.create(light, 400, false);
    }
    /** Has the fonts ready by the time the first text asks for them. */
    static void initSoon(Context context) {
        if (regular == null) new Thread(() -> init(context), "fonts").start();
    }
    static Typeface light() { return light != null ? light : Typeface.DEFAULT; }
    static Typeface regular() { return regular != null ? regular : Typeface.DEFAULT; }
    static Typeface medium() { return medium != null ? medium : Typeface.DEFAULT; }
    static int px(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().widthPixels / 1280f);
    }
    /** Text size: screen-scaled like {@link #px}, plus the user's font size
     *  setting (capped at 1.3x so fixed-height rows do not clip). */
    static int textPx(Context c, float value) {
        float scale = Math.max(1f, Math.min(1.3f, c.getResources().getConfiguration().fontScale));
        return Math.round(px(c, value) * scale);
    }
    /** Lets screen readers treat a glass row with a drawn toggle as a switch. */
    static void switchSemantics(View row, boolean checked) { checkable(row, "android.widget.Switch", checked); }
    /** The same for a row that is one of several choices. */
    static void choiceSemantics(View row, boolean checked) { checkable(row, "android.widget.RadioButton", checked); }
    private static void checkable(View row, String kind, boolean checked) {
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(kind);
                info.setCheckable(true);
                info.setChecked(checked);
            }
        });
    }
    /** Speak a change only when a screen reader is on. */
    static void announce(View v, CharSequence text) {
        android.view.accessibility.AccessibilityManager am = (android.view.accessibility.AccessibilityManager)
                v.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (am != null && am.isEnabled()) v.announceForAccessibility(text);
    }
    static LiquidGlassDrawable glass(Context c, float radius, boolean panel) {
        return new LiquidGlassDrawable(panel ? LiquidGlassDrawable.Style.PANEL : LiquidGlassDrawable.Style.SURFACE,
                px(c, radius), c.getResources().getDisplayMetrics().density);
    }
    static LiquidGlassDrawable row(Context c, boolean selected, float radius) {
        return new LiquidGlassDrawable(selected ? LiquidGlassDrawable.Style.SELECTED : LiquidGlassDrawable.Style.ROW,
                px(c, radius), c.getResources().getDisplayMetrics().density);
    }
    /** Set a row's glass state, reusing its drawable so focus moves do not
     *  allocate. Restores full opacity (some rows hide the idle plate). */
    static void setRow(View v, boolean selected, float radius) {
        android.graphics.drawable.Drawable bg = v.getBackground();
        if (bg instanceof LiquidGlassDrawable) {
            LiquidGlassDrawable.Style s = ((LiquidGlassDrawable) bg).style();
            if (s == LiquidGlassDrawable.Style.ROW || s == LiquidGlassDrawable.Style.SELECTED) {
                ((LiquidGlassDrawable) bg).setSelected(selected);
                bg.setAlpha(255);
                return;
            }
        }
        v.setBackground(row(v.getContext(), selected, radius));
    }
    /** The shared right-edge glass sheet used by Control Center and Bluetooth. */
    static FrameLayout sheet(Context c) {
        FrameLayout card = new FrameLayout(c);
        sheetSurface(card);
        return card;
    }
    static void sheetSurface(View card) {
        card.setBackground(glass(card.getContext(), R_SHEET, true));
        card.setElevation(px(card.getContext(), 18));
        card.setClipToOutline(true);
    }
    static FrameLayout.LayoutParams sheetParams(Context c) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(c, ControlCenterPanel.SHEET_W), -1, Gravity.END);
        lp.topMargin = px(c, 24); lp.bottomMargin = px(c, 24); lp.setMarginEnd(px(c, 24));
        return lp;
    }
    static void sheetIn(View card) {
        card.animate().cancel();
        if (NavigationMotion.instant()) { card.setAlpha(1f); card.setTranslationX(0f); return; }
        card.setAlpha(0f); card.setTranslationX(px(card.getContext(), 36));
        card.animate().alpha(1f).translationX(0f).setDuration(NavigationMotion.ms(200)).setInterpolator(new DecelerateInterpolator(1.6f)).withLayer().start();
    }
    static Toggle toggle(Context c, boolean on) { return new Toggle(c, on); }

    /** Small on/off switch drawn to match the glass rows. */
    static final class Toggle extends View {
        private final boolean on;
        private boolean focusedStyle;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Toggle(Context c, boolean on) { super(c); this.on = on; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        void setFocusedStyle(boolean f) { focusedStyle = f; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            paint.setColor(on ? (focusedStyle ? 0xFF2E7D5B : 0xFF6ED69A) : (focusedStyle ? 0x33000000 : 0x33FFFFFF));
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);
            paint.setColor(on ? 0xFFFFFFFF : (focusedStyle ? 0xFF6B6570 : 0xFFE6E1EA));
            float knob = r - px(getContext(), 3);
            canvas.drawCircle(on ? w - r : r, r, knob, paint);
        }
    }
    private NativeTheme() { }
}
