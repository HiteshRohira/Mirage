package tv.glass.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The one header, row, note and status dot shared by every page of the side
 *  sheet, so moving between pages only changes the content. */
final class SheetUi {
    /** The whole sheet's spacing, in px() units: its inset, the minimum row
     *  height, the gap between any two plates, and a plate's own side padding.
     *  Tiles, cards and rows all use these, so every page shares its edges. */
    static final int PAD = 28, ROW_H = 64, GAP = 10, PLATE_PAD = 16;
    /** How far the focused Back plate reaches past the content edge. */
    private static final int OUTSET = 12;
    private static final int ERROR_ON_SELECTED = 0xFFB3261E;
    private static final ColorStateList ICON = ColorStateList.valueOf(NativeTheme.TEXT);
    private static final ColorStateList ICON_SELECTED = ColorStateList.valueOf(NativeTheme.ON_SELECTED);

    /** Give a sheet page its inset; Back's plate may draw into the padding. */
    static void inset(LinearLayout page) {
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = px(page, PAD);
        page.setPadding(pad, px(page, 22), pad, pad);
        page.setClipChildren(false);
        page.setClipToPadding(false);
    }

    /** The page's scrolling list. It slides under the fixed header and out
     *  through the bottom of the sheet, and stops one inset above it. */
    static ScrollView scroll(LinearLayout page, View list) {
        page.setClipChildren(true);
        page.setPadding(page.getPaddingLeft(), page.getPaddingTop(), page.getPaddingRight(), 0);
        list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(), px(page, PAD));
        int peek = px(page, ROW_H / 2f);
        ScrollView sv = new ScrollView(page.getContext()) {
            // Keep part of the next row in view, as reveal() does.
            @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
                rect.top -= peek;
                rect.bottom += peek;
                return super.computeScrollDeltaToGetChildRectOnScreen(rect);
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // Only its rows take focus; the scroller itself would be an invisible stop.
        sv.setFocusable(false);
        sv.addView(list, new ScrollView.LayoutParams(-1, -2));
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        return sv;
    }

    /** Title bar and one-line caption, added straight to the page. The caption
     *  keeps its space when empty, so content always starts at the same height. */
    static final class Header {
        final LinearLayout bar;
        final TextView title, caption;
        private final ImageView chevron;

        Header(LinearLayout page, CharSequence titleText, CharSequence captionText, boolean back) {
            Context c = page.getContext();
            bar = new LinearLayout(c);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(px(page, OUTSET), 0, px(page, OUTSET + 6), 0);
            chevron = icon(c, R.drawable.ic_feather_chevron);
            chevron.setRotation(180);
            // The glyph has 8 units of air on each side: pull it out so its
            // stroke, not its box, lines up with the rows below.
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(px(page, 24), px(page, 24));
            cl.setMarginStart(-px(page, 8));
            cl.setMarginEnd(px(page, 4));
            bar.addView(chevron, cl);
            title = text(c, titleText, NativeTheme.TITLE, false);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            bar.addView(title, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, px(page, 44));
            bl.setMarginStart(-px(page, OUTSET));
            page.addView(bar, bl);
            caption = text(c, "", NativeTheme.CAPTION, true);
            caption.setSingleLine(true);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
            tl.bottomMargin = px(page, 20);
            page.addView(caption, tl);
            setCaption(captionText);
            setBack(back);
        }
        void setBack(boolean back) {
            chevron.setVisibility(back ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) caption.getLayoutParams();
            lp.setMarginStart(back ? px(caption, 20) : 0);
            caption.setLayoutParams(lp);
        }
        void setCaption(CharSequence value) {
            CharSequence text = value == null ? "" : value;
            if (!TextUtils.equals(caption.getText(), text)) caption.setText(text);
            caption.setVisibility(TextUtils.isEmpty(value) ? View.INVISIBLE : View.VISIBLE);
        }
    }

    /** Icon column, title, optional caption and optional trailing view on the
     *  idle plate. Not interactive: see {@link #row}. */
    static LinearLayout plate(Context c, int icon, CharSequence title, CharSequence caption, View trailing) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(NativeTheme.px(c, ROW_H));
        int side = NativeTheme.px(c, PLATE_PAD), top = NativeTheme.px(c, 9);
        row.setPadding(side, top, side, top);
        if (icon != 0) {
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(NativeTheme.px(c, 24), NativeTheme.px(c, 24));
            il.setMarginEnd(NativeTheme.px(c, 14));
            row.addView(icon(c, icon), il);
        }
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(c, title, NativeTheme.ROW, false);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(name);
        if (!TextUtils.isEmpty(caption)) {
            TextView sub = text(c, caption, NativeTheme.CAPTION, true);
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
            sl.topMargin = NativeTheme.px(c, 3);
            words.addView(sub, sl);
        }
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) row.addView(trailing);
        NativeTheme.setRow(row, false, NativeTheme.R_ROW);
        return row;
    }

    /** A focusable action row; focus turns it into the solid plate. */
    static LinearLayout row(Context c, String tag, int icon, CharSequence title, CharSequence caption,
                            View trailing, Runnable action) {
        LinearLayout row = plate(c, icon, title, caption, trailing);
        row.setTag(tag);
        row.setContentDescription(TextUtils.isEmpty(caption) ? title : title + ", " + caption);
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setClickable(true);
        row.setOnClickListener(v -> { v.requestFocus(); action.run(); });
        row.setOnFocusChangeListener(SheetUi::select);
        return row;
    }

    static LinearLayout toggleRow(Context c, String tag, int icon, CharSequence title, CharSequence caption,
                                  boolean on, Runnable action) {
        LinearLayout row = row(c, tag, icon, title, caption, toggle(c, on), action);
        NativeTheme.switchSemantics(row, on);
        return row;
    }

    /** Loading and empty states: same columns as a row but no plate, so it sits
     *  where the content will be without looking selectable. */
    static LinearLayout info(Context c, int icon, CharSequence title, CharSequence caption) {
        LinearLayout row = plate(c, icon, title, caption, null);
        row.setBackground(null);
        TextView sub = row.findViewWithTag("secondary");
        if (sub != null) sub.setMaxLines(4);
        if (icon != 0) row.getChildAt(0).setAlpha(.7f);
        return row;
    }

    /** Plain help text lined up with the row edges. */
    static TextView note(Context c, CharSequence value) {
        TextView v = text(c, value, NativeTheme.BODY, true);
        v.setLineSpacing(NativeTheme.px(c, 3), 1f);
        v.setPadding(0, 0, 0, NativeTheme.px(c, 8));
        return v;
    }

    static TextView section(Context c, CharSequence value) {
        TextView v = text(c, value, NativeTheme.CAPTION, true);
        v.setTypeface(NativeTheme.medium());
        v.setPadding(0, NativeTheme.px(c, 10), 0, NativeTheme.px(c, 2));
        return v;
    }

    static ImageView chevron(Context c) {
        ImageView v = icon(c, R.drawable.ic_feather_chevron);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(NativeTheme.px(c, 20), NativeTheme.px(c, 20));
        lp.setMarginStart(NativeTheme.px(c, 12));
        v.setLayoutParams(lp);
        return v;
    }

    /** Marks the chosen row of a list. */
    static ImageView check(Context c) {
        ImageView v = chevron(c);
        v.setImageResource(R.drawable.ic_feather_check);
        return v;
    }

    static View toggle(Context c, boolean on) {
        View v = NativeTheme.toggle(c, on);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(NativeTheme.px(c, 46), NativeTheme.px(c, 26));
        lp.setMarginStart(NativeTheme.px(c, 12));
        v.setLayoutParams(lp);
        return v;
    }

    /** Add a row under whatever the page already holds, with the shared gap. */
    static <T extends View> T add(LinearLayout page, T child) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (page.getChildCount() > 0) lp.topMargin = px(page, GAP);
        page.addView(child, lp);
        return child;
    }

    static ColorStateList iconTint(boolean selected) { return selected ? ICON_SELECTED : ICON; }

    static void select(View row, boolean selected) {
        NativeTheme.setRow(row, selected, NativeTheme.R_ROW);
        tint(row, selected);
    }

    static void tint(View v, boolean selected) {
        if (v instanceof TextView) {
            Object tag = v.getTag();
            ((TextView) v).setTextColor("warning".equals(tag) ? (selected ? ERROR_ON_SELECTED : NativeTheme.ERROR)
                    : "secondary".equals(tag) ? (selected ? NativeTheme.ON_SELECTED_DIM : NativeTheme.TEXT_DIM)
                    : (selected ? NativeTheme.ON_SELECTED : NativeTheme.TEXT));
        } else if (v instanceof ImageView) {
            if (!"image".equals(v.getTag())) ((ImageView) v).setImageTintList(iconTint(selected));
        } else if (v instanceof NativeTheme.Toggle) {
            ((NativeTheme.Toggle) v).setFocusedStyle(selected);
        } else if (v instanceof Dot) {
            ((Dot) v).setOnSelected(selected);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) tint(g.getChildAt(i), selected);
        }
    }

    /** Let a page hold focus, unhighlighted, while its rows are being replaced.
     *  Otherwise focus falls to Back, which lights up as if it were chosen. */
    static void holdFocus(View page) {
        page.setFocusable(true);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
    }

    /** Undo {@link #holdFocus}. Call once a row has taken focus. */
    static void releaseFocus(View page) {
        page.setFocusableInTouchMode(false);
        page.setFocusable(false);
    }

    /** Bring a self-highlighted (unfocused) row into view. */
    static void reveal(ScrollView scroll, View row) {
        if (scroll == null || row == null) return;
        if (row.getHeight() == 0 || scroll.isLayoutRequested()) {
            scroll.post(() -> { if (row.getHeight() > 0) revealNow(scroll, row); });
        } else revealNow(scroll, row);
    }
    private static void revealNow(ScrollView scroll, View row) {
        int margin = px(row, ROW_H / 2f), y = scroll.getScrollY();
        if (row.getTop() - margin < y) scroll.smoothScrollTo(0, Math.max(0, row.getTop() - margin));
        else if (row.getBottom() + margin > y + scroll.getHeight())
            scroll.smoothScrollTo(0, row.getBottom() + margin - scroll.getHeight());
    }

    static ImageView icon(Context c, int id) {
        ImageView v = new ImageView(c);
        v.setImageResource(id);
        v.setImageTintList(ICON);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    static TextView text(Context c, CharSequence value, float size, boolean secondary) {
        TextView v = new TextView(c);
        v.setText(value);
        v.setTypeface(NativeTheme.regular());
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, NativeTheme.textPx(c, size));
        v.setTextColor(secondary ? NativeTheme.TEXT_DIM : NativeTheme.TEXT);
        v.setTag(secondary ? "secondary" : "primary");
        v.setIncludeFontPadding(false);
        return v;
    }

    /** Status dot. Its colour deepens on the solid selected plate, where the
     *  pastel status colours would wash out. */
    static final class Dot extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color;
        private boolean onSelected;
        Dot(Context c, int color) {
            super(c);
            this.color = color;
            setTag("dot");
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void setColor(int value) { if (color != value) { color = value; invalidate(); } }
        void setOnSelected(boolean value) { if (onSelected != value) { onSelected = value; invalidate(); } }
        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(!onSelected ? color : color == NativeTheme.OFF ? 0x59000000
                    : 0xFF000000 | deepen(color >> 16) << 16 | deepen(color >> 8) << 8 | deepen(color));
            float r = Math.min(getWidth(), getHeight()) / 2f;
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, r, paint);
        }
        private static int deepen(int channel) { return (channel & 0xFF) * 62 / 100; }
    }

    private static int px(View v, float n) { return NativeTheme.px(v.getContext(), n); }
    private SheetUi() { }
}
