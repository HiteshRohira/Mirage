package tv.glass.launcher;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Filters the Control Center shortcut without reading window content. */
public class SettingsKeyService extends AccessibilityService {
    private final ControlCenterShortcut.Matcher shortcut = new ControlCenterShortcut.Matcher();

    @Override protected boolean onKeyEvent(KeyEvent event) {
        return shortcut.dispatch(this, event, !ControlCenterShortcut.hasFocusedLauncher(),
                () -> ControlCenterShortcut.open(this));
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
}
