package tv.glass.launcher;

import android.content.Context;
import android.content.SharedPreferences;

/** How much the interface moves, as chosen in Launcher settings, and the
 *  geometry of that movement. Read on the UI thread. */
final class NavigationMotion {

    enum Level {
        /** Every slide and fade at its full length. */
        SMOOTH("smooth", 1f),
        /** The same movement in half the time. */
        QUICK("quick", .5f),
        /** None: selection and surfaces land in the frame after the key press. */
        INSTANT("instant", 0f);

        /** As stored; never rename. */
        final String key;
        final float scale;
        Level(String key, float scale) { this.key = key; this.scale = scale; }

        static Level of(String key) {
            for (Level l : values()) if (l.key.equals(key)) return l;
            return SMOOTH;
        }
    }

    private static final String KEY_MOTION = "motion";
    private static final float MAX_SURFACE_TRAVEL_FRACTION = 0.55f;
    private static volatile Level level = Level.SMOOTH;

    private NavigationMotion() {}

    /** Call before building anything that moves. */
    static void load(Context context) { level = Level.of(prefs(context).getString(KEY_MOTION, null)); }

    static void save(Context context, Level chosen) {
        prefs(context).edit().putString(KEY_MOTION, chosen.key).apply();
        level = chosen;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("glass_launcher", Context.MODE_PRIVATE);
    }

    static Level level() { return level; }
    static void setForTest(Level chosen) { level = chosen; }

    /** True if nothing should move. Every extra frame of travel is time the
     *  viewer waits, so callers then also skip work only a movement needs. */
    static boolean instant() { return level == Level.INSTANT; }

    /** Length of a transition that takes {@code smooth} at full length. A view
     *  animator of zero length applies its end state as it starts. */
    static int ms(int smooth) { return Math.round(smooth * level.scale); }

    /**
     * Returns the translation that visually aligns a resting target with the
     * source center. Travel is bounded so malformed geometry cannot move the
     * full-screen drawer completely outside the viewport.
     */
    static float surfaceOffsetY(float sourceCenterY, float targetCenterY,
                                int viewportHeight) {
        if (!Float.isFinite(sourceCenterY) || !Float.isFinite(targetCenterY)
                || viewportHeight <= 0) {
            return 0f;
        }
        float limit = viewportHeight * MAX_SURFACE_TRAVEL_FRACTION;
        return clamp(sourceCenterY - targetCenterY, -limit, limit);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(value, max));
    }
}
