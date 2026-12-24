package tv.glass.launcher;

import android.accessibilityservice.AccessibilityService;
import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** Control Center kept ready in a hidden window of {@link SettingsKeyService}.
 *  Showing it is one frame of work; starting {@link ControlCenterActivity}
 *  takes a slow TV several times as long, and pauses the app underneath.
 *  UI thread only, except {@link #isReady}. */
final class ControlCenterOverlay {
    private static volatile ControlCenterOverlay current;

    private final AccessibilityService service;
    private final WindowManager windows;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final FrameLayout root;
    private final ControlCenterSheet sheet;
    private final WindowManager.LayoutParams layout;
    private boolean showing;
    /** A dot off the edge of the screen. The display shows a window's new state
     *  with the next picture from anyone, or else a refresh later; this draws
     *  one at once, which takes far less than drawing the window again. */
    private final SurfaceView attention;
    private boolean changed;
    /** Telling the window manager takes several milliseconds, and the display
     *  has the change long before that call is back: this draws the dot in
     *  the meantime. UI thread draws it again after, in case it was too soon. */
    private final HandlerThread beside = new HandlerThread("control-center", Process.THREAD_PRIORITY_URGENT_DISPLAY);
    private Handler besideHandler;   // set before the window is added
    private static final long CHANGE_ARRIVES_MS = 4;
    /** Home was pressed, or the screen went off. */
    private final BroadcastReceiver leaving = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { close(); }
    };

    static boolean isReady() { return current != null; }
    /** The sheet, if it is what the remote's keys go to now. */
    static View focused() {
        ControlCenterOverlay o = current;
        return o != null && o.showing && o.root.hasWindowFocus() ? o.root : null;
    }

    /** Opens or closes the sheet; false if there is no overlay to do it. */
    static boolean toggle() {
        ControlCenterOverlay o = current;
        if (o == null) return false;
        if (o.isShowing()) o.close(); else o.show();
        return true;
    }
    /** Closes the sheet if it is open. */
    static boolean toggleShowing() {
        ControlCenterOverlay o = current;
        if (o == null || !o.isShowing()) return false;
        o.close();
        return true;
    }
    static void closeShowing() { toggleShowing(); }
    /** The hidden window holds the first picture of the entrance, which is
     *  another one now. An open one gets it when it closes. */
    static void motionChanged() {
        ControlCenterOverlay o = current;
        if (o != null && !o.showing) o.rearmNow();
    }

    static void create(AccessibilityService service) {
        destroy();
        try { current = new ControlCenterOverlay(service); }
        catch (RuntimeException e) {
            // Without it Control Center opens as an activity, as before.
            android.util.Log.w("Mirage", "Control Center overlay is not available", e);
        }
    }
    static void destroy() {
        ControlCenterOverlay o = current;
        current = null;
        if (o != null) o.remove();
    }

    private ControlCenterOverlay(AccessibilityService service) {
        this.service = service;
        NativeTheme.init(service);
        Context themed = new ContextThemeWrapper(service, R.style.Theme_GlassControls);
        root = new FrameLayout(themed) {
            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                FrameNow.soon();
                return sheet.key(event) || super.dispatchKeyEvent(event);
            }
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(width, height);
                // Right after this, the window manager is told.
                if (changed && besideHandler != null) besideHandler.sendEmptyMessageDelayed(0, CHANGE_ARRIVES_MS);
            }
        };
        sheet = new ControlCenterSheet(themed, root, new ControlCenterSheet.Window() {
            public void start(Intent intent) { service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            public void close() { ControlCenterOverlay.this.close(); }
            public boolean showsKeyboard() { return false; }
            // The activity closes this window when it is there to replace it.
            public void openPage(String page) { start(ControlCenterActivity.intent(service, page)); }
        });
        WindowManager.LayoutParams lp = layout = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.setTitle("Mirage Control Center");
        lp.windowAnimations = 0;
        attention = new SurfaceView(themed);
        attention.setZOrderOnTop(true);
        attention.getHolder().setFormat(PixelFormat.TRANSLUCENT);
        attention.setFocusable(false);
        FrameLayout.LayoutParams outside = new FrameLayout.LayoutParams(1, 1);
        outside.leftMargin = -8;
        root.addView(attention, outside);
        beside.start();
        besideHandler = new Handler(beside.getLooper(), m -> { drawAttention(); return true; });
        root.getViewTreeObserver().addOnPreDrawListener(this::drewAttention);
        hidden(true);
        sheet.arm();
        windows = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
        windows.addView(root, lp);
        listen();
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @SuppressWarnings("deprecation")   // sent by the system when Home is pressed
    private void listen() {
        IntentFilter f = new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            service.registerReceiver(leaving, f, Context.RECEIVER_EXPORTED);
        else service.registerReceiver(leaving, f);
    }

    /** A hidden window keeps its picture: the display leaves it out, and it
     *  takes neither keys nor touches. */
    private void hidden(boolean hidden) {
        showing = !hidden;
        layout.alpha = hidden ? 0 : 1;
        int out = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        layout.flags = hidden ? layout.flags | out : layout.flags & ~out;
        root.setImportantForAccessibility(hidden ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
    private boolean isShowing() { return showing; }

    /** The window manager has just been told; have the display look now. */
    private boolean drewAttention() {
        if (!changed) return true;
        changed = false;
        drawAttention();
        return true;
    }
    private synchronized void drawAttention() {
        Surface to = attention.getHolder().getSurface();
        if (to == null || !to.isValid()) return;
        try { to.unlockCanvasAndPost(to.lockCanvas(null)); }
        catch (RuntimeException gone) { }   // comes with the next refresh instead
    }
    private void show() {
        handler.removeCallbacks(rearm);
        hidden(false);
        changed = true;
        windows.updateViewLayout(root, layout);
        sheet.enter();
    }
    private void close() {
        if (!showing) return;
        hidden(true);
        changed = true;
        windows.updateViewLayout(root, layout);
        sheet.pause();
        handler.removeCallbacks(rearm);
        handler.postDelayed(rearm, 60);
    }
    /** Back to the first page, drawn while nobody sees it. */
    private final Runnable rearm = this::rearmNow;
    private void rearmNow() { sheet.release(); sheet.arm(); }
    private void remove() {
        handler.removeCallbacksAndMessages(null);
        beside.quitSafely();
        sheet.release();
        try { service.unregisterReceiver(leaving); } catch (RuntimeException ignored) { }
        try { windows.removeViewImmediate(root); } catch (RuntimeException ignored) { }
    }
}
