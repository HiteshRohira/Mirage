package tv.glass.launcher;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/** Every page of the side sheet shares its edges, corners, padding and gaps. */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class SheetMetricsTest {
    @Before public void useDpadFocusMode() { getInstrumentation().setInTouchMode(false); }

    @Test public void everySheetPage_sharesItsEdgesCornersPaddingAndGaps() {
        try (ActivityScenario<LauncherActivity> scenario = ActivityScenario.launch(LauncherActivity.class)) {
            await(scenario, "settled launcher", a -> a.hasWindowFocus() && field(a, "mapperBtnView") != null
                    && ((View) field(a, "mapperBtnView")).isShown() && !((AtomicBoolean) field(a, "appsLoading")).get());
            scenario.onActivity(a -> ((View) field(a, "mapperBtnView")).performClick());
            check(scenario, "Control Center", 7);

            page(scenario, "openAirPlay", "AirPlay", 3);
            page(scenario, "openLauncherSettings", "Launcher settings", 2);
            scenario.onActivity(a -> invoke(controls(a), "openShortcut"));
            check(scenario, "Settings trigger", 3);
            // Back out one level, then into Appearance.
            scenario.onActivity(a -> controls(a).backToControls());
            check(scenario, "Launcher settings", 2);
            scenario.onActivity(a -> controls(a).openAppearanceFromLauncherSettings());
            check(scenario, "Appearance", 4);
            backToMain(scenario);

            scenario.onActivity(a -> ((View) field(a, "controlCenter")).findViewWithTag("bluetooth").performClick());
            await(scenario, "Bluetooth", a -> field(a, "btPanel") != null
                    && plates((View) field(field(a, "btPanel"), "card")).size() >= 1);
            scenario.onActivity(a -> assertPage("Bluetooth", (View) field(field(a, "btPanel"), "card")));
        }
    }

    private static void page(ActivityScenario<LauncherActivity> scenario, String open, String name, int atLeast) {
        scenario.onActivity(a -> invoke(controls(a), open));
        check(scenario, name, atLeast);
        if (!"openLauncherSettings".equals(open)) backToMain(scenario);
    }

    private static void backToMain(ActivityScenario<LauncherActivity> scenario) {
        for (int i = 0; i < 3; i++) {
            boolean[] main = {false};
            scenario.onActivity(a -> {
                main[0] = field(controls(a), "detail") == null;
                if (!main[0]) controls(a).backToControls();
            });
            if (main[0]) return;
            await(scenario, "end of slide", a -> !(Boolean) field(controls(a), "sliding"));
        }
    }

    private static void check(ActivityScenario<LauncherActivity> scenario, String name, int atLeast) {
        await(scenario, name, a -> controls(a) != null && controls(a).isVisible()
                && !(Boolean) field(controls(a), "sliding") && plates(shown(a)).size() >= atLeast);
        scenario.onActivity(a -> assertPage(name, shown(a)));
    }

    private static View shown(LauncherActivity a) {
        View detail = (View) field(controls(a), "detail");
        return detail != null ? detail : (View) field(controls(a), "controls");
    }

    private static void assertPage(String name, View page) {
        int pad = NativeTheme.px(page.getContext(), SheetUi.PAD);
        int gap = NativeTheme.px(page.getContext(), SheetUi.GAP);
        int inner = NativeTheme.px(page.getContext(), SheetUi.PLATE_PAD);
        Rect sheet = bounds(page);
        List<View> plates = plates(page);
        for (View plate : plates) {
            Rect r = bounds(plate);
            String at = name + " " + r.toShortString() + " in " + sheet.toShortString();
            assertEquals("corner, " + at, NativeTheme.px(page.getContext(), NativeTheme.R_ROW),
                    ((LiquidGlassDrawable) plate.getBackground()).radius(), 1f);
            assertEquals("left padding, " + at, inner, plate.getPaddingLeft());
            assertEquals("right padding, " + at, inner, plate.getPaddingRight());
            assertEquals("not scaled, " + at, 1f, plate.getScaleX(), 0f);
            View left = null, above = null;
            for (View other : plates) {
                Rect o = bounds(other);
                if (o.top == r.top && o.right <= r.left) left = other;
                if (o.bottom <= r.top && (above == null || o.bottom > bounds(above).bottom)) above = other;
            }
            if (left == null) assertEquals("left edge, " + at, sheet.left + pad, r.left);
            else assertEquals("gap beside, " + at, gap, r.left - bounds(left).right);
            if (above != null) assertEquals("gap above, " + at, gap, r.top - bounds(above).bottom, 1);
            boolean last = true;
            for (View other : plates) if (bounds(other).top == r.top && bounds(other).left > r.left) last = false;
            if (last) assertEquals("right edge, " + at, sheet.right - pad, r.right);
        }
    }

    /** Tiles, cards and rows; the Back title bar draws outside the column. */
    private static List<View> plates(View root) {
        List<View> found = new ArrayList<>();
        collect(root, found);
        return found;
    }
    private static void collect(View v, List<View> found) {
        if (v.getVisibility() != View.VISIBLE || "detail-back".equals(v.getTag())) return;
        Drawable bg = v.getBackground();
        if (bg instanceof LiquidGlassDrawable) {
            LiquidGlassDrawable.Style style = ((LiquidGlassDrawable) bg).style();
            if (v.getWidth() > 0 && (style == LiquidGlassDrawable.Style.ROW || style == LiquidGlassDrawable.Style.SELECTED)) {
                found.add(v);
                return;
            }
        }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), found);
    }

    private static Rect bounds(View v) {
        int[] at = new int[2];
        v.getLocationInWindow(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    private static ControlCenterPanel controls(LauncherActivity a) { return (ControlCenterPanel) field(a, "controlCenter"); }

    private static void await(ActivityScenario<LauncherActivity> scenario, String what, Predicate<LauncherActivity> ready) {
        long deadline = SystemClock.uptimeMillis() + 10_000;
        boolean[] done = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            getInstrumentation().waitForIdleSync();
            scenario.onActivity(a -> done[0] = ready.test(a));
            if (done[0]) return;
            SystemClock.sleep(50);
        }
        fail("Timed out waiting for " + what);
    }

    private static Object field(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void invoke(Object target, String name) {
        try {
            Method m = target.getClass().getDeclaredMethod(name);
            m.setAccessible(true);
            m.invoke(target);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
