package tv.glass.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Filters the Control Center shortcut without reading window content, and
 *  holds the window Control Center opens in over other apps. */
public class SettingsKeyService extends AccessibilityService {
    /** Late enough to leave a starting Home alone. */
    private static final long PREPARE_MS = 2500;
    private final ControlCenterShortcut.Matcher shortcut = new ControlCenterShortcut.Matcher();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable prepare = () -> ControlCenterOverlay.create(this);
    private boolean connected;

    @Override protected void onServiceConnected() {
        connected = true;
        prepareSoon();
    }
    private void prepareSoon() {
        handler.removeCallbacks(prepare);
        handler.postDelayed(prepare, PREPARE_MS);
    }
    @Override protected boolean onKeyEvent(KeyEvent event) {
        return shortcut.dispatch(this, event, !ControlCenterShortcut.hasFocusedLauncher(), () -> {
            if (connected && !ControlCenterOverlay.isReady()) { handler.removeCallbacks(prepare); prepare.run(); }
            ControlCenterShortcut.toggle(this);
        });
    }
    /** Another screen size, text size or language: build it again to match. */
    @Override public void onConfigurationChanged(Configuration changed) {
        super.onConfigurationChanged(changed);
        ControlCenterOverlay.destroy();
        prepareSoon();
    }
    @Override public boolean onUnbind(Intent intent) { stop(); return super.onUnbind(intent); }
    @Override public void onDestroy() { stop(); super.onDestroy(); }
    private void stop() {
        if (!connected) return;
        connected = false;
        handler.removeCallbacks(prepare);
        ControlCenterOverlay.destroy();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
}
