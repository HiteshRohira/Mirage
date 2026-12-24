package tv.glass.launcher;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.Choreographer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Draws what a key press changed at once. Android holds every frame back
 *  until the next tick of the display, up to a whole refresh; a frame that is
 *  ready earlier is on the panel one refresh sooner. Where Android does not
 *  offer this, the frame comes with the next tick as usual. UI thread only. */
final class FrameNow {
    /** A little more than one refresh: never more frames than the panel shows. */
    private static final long REFRESH_NS = 17_000_000L;
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Runnable draw = FrameNow::draw;
    private static boolean looked;
    private static Method doFrame;
    private static Field lastFrame;

    /** Call before the change: draws right after the message being handled. */
    static void soon() {
        Message m = Message.obtain(handler, draw);
        // A waiting frame holds back every other kind of message.
        m.setAsynchronous(true);
        handler.sendMessageAtFrontOfQueue(m);
    }

    @SuppressLint({"DiscouragedPrivateApi", "SoonBlockedPrivateApi"})   // optional; see above
    private static void look() {
        looked = true;
        try {
            Field last = Choreographer.class.getDeclaredField("mLastFrameTimeNanos");
            Method frame = Choreographer.class.getDeclaredMethod("doFrame", long.class, int.class);
            last.setAccessible(true);
            frame.setAccessible(true);
            lastFrame = last;
            doFrame = frame;
        } catch (ReflectiveOperationException | RuntimeException unavailable) { doFrame = null; }
    }

    private static void draw() {
        if (!looked) look();
        if (doFrame == null) return;
        try {
            Choreographer frames = Choreographer.getInstance();
            long now = System.nanoTime();
            if (now - lastFrame.getLong(frames) >= REFRESH_NS) doFrame.invoke(frames, now, 0);
        } catch (java.lang.reflect.InvocationTargetException e) {
            // The app's own code failed in that frame; hiding it would leave half a picture.
            if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
            if (e.getCause() instanceof Error) throw (Error) e.getCause();
            doFrame = null;
        } catch (IllegalAccessException e) { doFrame = null; }
    }

    private FrameNow() { }
}
