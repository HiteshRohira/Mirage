package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

public class NavigationMotionTest {

    @Test
    public void surfaceOffsetAlignsTargetWithSource() {
        assertEquals(320f, NavigationMotion.surfaceOffsetY(900f, 580f, 1080), 0.001f);
        assertEquals(-240f, NavigationMotion.surfaceOffsetY(340f, 580f, 1080), 0.001f);
    }

    @Test
    public void surfaceOffsetIsBoundedAndRejectsInvalidGeometry() {
        assertEquals(550f, NavigationMotion.surfaceOffsetY(900f, 0f, 1000), 0.001f);
        assertEquals(-550f, NavigationMotion.surfaceOffsetY(0f, 900f, 1000), 0.001f);
        assertEquals(0f, NavigationMotion.surfaceOffsetY(Float.NaN, 400f, 1000), 0.001f);
        assertEquals(0f, NavigationMotion.surfaceOffsetY(700f, 400f, 0), 0.001f);
    }

    @After
    public void restore() { NavigationMotion.setForTest(NavigationMotion.Level.SMOOTH); }

    @Test
    public void eachLevelScalesEveryLength() {
        assertEquals(220, NavigationMotion.ms(220));
        assertFalse(NavigationMotion.instant());
        NavigationMotion.setForTest(NavigationMotion.Level.QUICK);
        assertEquals(110, NavigationMotion.ms(220));
        assertFalse(NavigationMotion.instant());
        NavigationMotion.setForTest(NavigationMotion.Level.INSTANT);
        assertEquals(0, NavigationMotion.ms(220));
        assertTrue(NavigationMotion.instant());
    }

    @Test
    public void anUnknownOrMissingChoiceIsSmooth() {
        assertEquals(NavigationMotion.Level.SMOOTH, NavigationMotion.Level.of(null));
        assertEquals(NavigationMotion.Level.SMOOTH, NavigationMotion.Level.of("faster"));
        for (NavigationMotion.Level l : NavigationMotion.Level.values())
            assertEquals(l, NavigationMotion.Level.of(l.key));
    }
}
