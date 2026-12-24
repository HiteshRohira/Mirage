package tv.glass.launcher;

/** Pure geometry and timing for lightweight launcher navigation motion. */
final class NavigationMotion {

    /** Selection and surfaces land in the frame after the key press. Every
     *  extra frame of travel is time the viewer waits for the result, and on a
     *  slow TV it is also work that can drop frames. Set to false for motion. */
    static final boolean INSTANT = true;
    static final int SURFACE_DURATION_MS = ms(220);
    static final int GRID_FOCUS_DURATION_MS = ms(120);

    private static final float MAX_SURFACE_TRAVEL_FRACTION = 0.55f;

    private NavigationMotion() {}

    /** Length of an interface transition: zero while {@link #INSTANT}. A view
     *  animator of zero length applies its end state as it starts. */
    static int ms(int smooth) { return INSTANT ? 0 : smooth; }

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
