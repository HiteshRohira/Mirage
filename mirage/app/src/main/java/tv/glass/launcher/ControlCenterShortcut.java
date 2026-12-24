package tv.glass.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.BaseInputConnection;

import java.lang.ref.WeakReference;

/** The remote binding is shared by the launcher and the global key filter. */
final class ControlCenterShortcut {
    private static final int TCL_QUICK_MENU = 4077; // TCL G06/AR16 Settings button
    private static final String KEY_CODE = "key_code";
    private static final String HOLD = "hold";
    private static WeakReference<View> launcherWindow = new WeakReference<>(null);
    private static WeakReference<View> captureWindow = new WeakReference<>(null);

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("control_center_shortcut", Context.MODE_PRIVATE);
    }

    static void save(Context context, int keyCode, boolean hold) {
        preferences(context).edit().putInt(KEY_CODE, keyCode).putBoolean(HOLD, hold).apply();
    }

    static void reset(Context context) {
        preferences(context).edit().remove(KEY_CODE).remove(HOLD).apply();
    }

    static void setLauncherWindow(View window) {
        launcherWindow = new WeakReference<>(window);
    }

    static boolean hasFocusedLauncher() {
        View window = launcherWindow.get();
        return window != null && window.hasWindowFocus();
    }

    /** Longer than Home takes to resume, even on a slow TV. */
    static final long TOGGLE_MS = 3000;
    private static long launcherToggleAt = -TOGGLE_MS;

    /** With Mirage's own Home in front, its sheet opens or closes instead of a
     *  second one over it. The launcher does so as it resumes. */
    static boolean toggleInLauncher() {
        if (!hasFocusedLauncher()) return false;
        launcherToggleAt = SystemClock.elapsedRealtime();
        return true;
    }

    /** Expires, so if something else came to the front instead, the sheet does
     *  not open by itself the next time Home does. */
    static boolean takeLauncherToggle() {
        boolean wanted = SystemClock.elapsedRealtime() - launcherToggleAt < TOGGLE_MS;
        launcherToggleAt = -TOGGLE_MS;
        return wanted;
    }

    static void startCapture(View window) {
        captureWindow = new WeakReference<>(window);
    }

    static void stopCapture(View window) {
        if (captureWindow.get() == window) captureWindow.clear();
    }

    static boolean hasFocusedCapture() {
        View window = captureWindow.get();
        return window != null && window.isShown() && window.hasWindowFocus();
    }

    private static WeakReference<LauncherActivity> launcher = new WeakReference<>(null);
    static void setLauncher(LauncherActivity activity) { launcher = new WeakReference<>(activity); }

    /** Whether {@link #toggle} works without starting an activity. Any thread. */
    static boolean canToggleHere() {
        return ControlCenterOverlay.isReady() || hasFocusedLauncher() && launcher.get() != null;
    }

    /** Opens Control Center over whatever is on screen, or closes it. */
    static void toggle(Context context) {
        FrameNow.soon();
        if (ControlCenterActivity.closeShowing()) return;
        LauncherActivity home = launcher.get();
        if (home != null && hasFocusedLauncher()) { home.toggleControlCenterFromOutside(); return; }
        if (!ControlCenterOverlay.toggle()) open(context);
    }

    /** Presses a key in Mirage's own window, the way a keyboard on the screen
     *  does; false if another app, or the system, has the keys. */
    static boolean press(int code) {
        View target = ControlCenterOverlay.focused();
        if (target == null && hasFocusedLauncher()) target = launcherWindow.get();
        if (target == null) return false;
        BaseInputConnection keys = new BaseInputConnection(target, false);
        long now = SystemClock.uptimeMillis();
        for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            keys.sendKeyEvent(new KeyEvent(now, now, action, code, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
        return true;
    }

    static void open(Context context) {
        context.startActivity(new Intent(context, ControlCenterActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    static boolean isDeviceKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_SOFT_SLEEP:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_TV_POWER:
            case KeyEvent.KEYCODE_STB_POWER:
            case KeyEvent.KEYCODE_AVR_POWER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD:
            case KeyEvent.KEYCODE_MEDIA_STEP_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD:
            case KeyEvent.KEYCODE_MEDIA_RECORD:
            case KeyEvent.KEYCODE_MEDIA_EJECT:
            case KeyEvent.KEYCODE_MEDIA_CLOSE:
            case KeyEvent.KEYCODE_MEDIA_TOP_MENU:
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_ASSIST:
            case KeyEvent.KEYCODE_VOICE_ASSIST:
            case KeyEvent.KEYCODE_ALL_APPS:
            case KeyEvent.KEYCODE_APP_SWITCH:
            case KeyEvent.KEYCODE_TV_INPUT:
                return true;
            default:
                return false;
        }
    }

    static boolean canAssign(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP_LEFT:
            case KeyEvent.KEYCODE_DPAD_UP_RIGHT:
            case KeyEvent.KEYCODE_DPAD_DOWN_LEFT:
            case KeyEvent.KEYCODE_DPAD_DOWN_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_TAB:
                return false;
            default:
                return code > KeyEvent.KEYCODE_UNKNOWN && !isDeviceKey(code);
        }
    }

    static final class Press {
        private final int code;
        private final int deviceId;
        private final long downTime;
        private boolean longRepeat;

        Press(KeyEvent down) {
            code = down.getKeyCode();
            deviceId = down.getDeviceId();
            downTime = down.getDownTime();
        }

        boolean matches(KeyEvent event) {
            return event.getKeyCode() == code && event.getDeviceId() == deviceId
                    && event.getDownTime() == downTime;
        }

        void repeat(KeyEvent event) {
            longRepeat |= event.isLongPress();
        }

        boolean held(KeyEvent up) {
            return longRepeat || up.getEventTime() - downTime >= ViewConfiguration.getLongPressTimeout();
        }
    }

    static final class Matcher {
        private final SparseArray<Match> presses = new SparseArray<>();
        private SharedPreferences prefs;

        boolean dispatch(Context context, KeyEvent event, Runnable open) {
            return dispatch(context, event, true, open);
        }

        boolean dispatch(Context context, KeyEvent event, boolean acceptNewPress, Runnable open) {
            int action = event.getAction();
            if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false;
            int code = event.getKeyCode();
            int device = event.getDeviceId();
            Match active = presses.get(device);
            if (active != null && active.press.matches(event)) {
                if (action == KeyEvent.ACTION_UP) {
                    presses.remove(device);
                    if (active.binding != Binding.DEFAULT && !event.isCanceled()
                            && !hasFocusedCapture()
                            && active.press.held(event) == (active.binding == Binding.HOLD)) open.run();
                    return true;
                }
                if (event.getRepeatCount() > 0) {
                    active.press.repeat(event);
                    return true;
                }
            }
            if (!acceptNewPress || hasFocusedCapture() || !canAssign(code)) return false;
            if (prefs == null) prefs = preferences(context);
            int configured = prefs.getInt(KEY_CODE, KeyEvent.KEYCODE_UNKNOWN);
            boolean useDefault = configured == KeyEvent.KEYCODE_UNKNOWN;
            if (useDefault ? code != TCL_QUICK_MENU && code != KeyEvent.KEYCODE_SETTINGS : code != configured) {
                return false;
            }
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !event.isCanceled()) {
                Binding binding = useDefault ? Binding.DEFAULT
                        : prefs.getBoolean(HOLD, false) ? Binding.HOLD : Binding.TAP;
                presses.put(device, new Match(new Press(event), binding));
                if (useDefault) open.run();
            }
            return true;
        }
    }

    private enum Binding { DEFAULT, TAP, HOLD }
    private record Match(Press press, Binding binding) {}
}
