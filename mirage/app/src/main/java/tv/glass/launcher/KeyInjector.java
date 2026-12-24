package tv.glass.launcher;

import android.os.Handler;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Persistent key injector for the phone remote. It is not part of the app's
 * runtime: {@link TvRemoteClient} starts it once over the TV's own authorized
 * local ADB connection, as the {@code shell} user, with
 * {@code CLASSPATH=<this APK> app_process /system/bin tv.glass.launcher.KeyInjector}.
 * The shell user may inject input (it is how {@code input keyevent} works),
 * but {@code input} starts a new Java runtime for every press; this process
 * starts once, so each key costs a few milliseconds.
 *
 * <p>Protocol on stdin/stdout, one line each way, nothing else: {@code k CODE}
 * (press), {@code l CODE} (long press), {@code c PACKAGE} (open or close
 * Mirage's Control Center), {@code e KEYBOARD} and {@code s KEYBOARD} (enable,
 * select an input method), {@code u} (someone is
 * using the TV), {@code p} (still there?), {@code q} (quit). Replies are {@code ok},
 * {@code err}, or {@code late} from an action whose outcome is unknown. Only
 * the remote's fixed key codes and these three actions are accepted; the
 * actions are what {@code am start} and {@code ime} do, asked of the system
 * directly instead of through a new shell process each time.
 * It opens no socket and exits when its stdin closes (Mirage or ADB went away).
 */
public final class KeyInjector {
    static final String VERSION = "3";
    private static final long LONG_PRESS_MS = 600;
    static final long SYSTEM_TIMEOUT_MS = 4_000;

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true);
        Method inject;
        Object inputManager;
        try {
            Class<?> cls = Class.forName("android.hardware.input.InputManager");
            inputManager = cls.getMethod("getInstance").invoke(null);
            inject = cls.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (Throwable t) {
            out.println("fail " + t.getClass().getSimpleName());
            return;
        }
        out.println("ready " + VERSION);
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.equals("q")) break;
                if (line.equals("p")) { out.println("ok"); continue; }
                if (line.equals("u")) { userActivity(); out.println("ok"); continue; }
                String[] action = systemCommand(line);
                if (action != null) { out.println(system(action)); continue; }
                String[] parts = line.split(" ");
                int code;
                try { code = parts.length == 2 ? Integer.parseInt(parts[1]) : -1; } catch (NumberFormatException e) { code = -1; }
                if (!allowedKey(code) || !(parts[0].equals("k") || parts[0].equals("l"))) { out.println("err"); continue; }
                boolean ok = parts[0].equals("k") ? press(inject, inputManager, code) : longPress(inject, inputManager, code);
                out.println(ok ? "ok" : "err");
            }
        } catch (Throwable ignored) {
            // stdin closed or broken: exit
        }
    }

    private static boolean press(Method inject, Object im, int code) {
        long now = SystemClock.uptimeMillis();
        return send(inject, im, event(now, now, KeyEvent.ACTION_DOWN, code, 0, 0))
                && send(inject, im, event(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0));
    }

    /** Down, then a repeat flagged as a long press, then up: what a held key
     *  produces, so apps see a real long press. */
    private static boolean longPress(Method inject, Object im, int code) {
        long down = SystemClock.uptimeMillis();
        if (!send(inject, im, event(down, down, KeyEvent.ACTION_DOWN, code, 0, 0))) return false;
        SystemClock.sleep(LONG_PRESS_MS);
        send(inject, im, event(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, 1, KeyEvent.FLAG_LONG_PRESS));
        return send(inject, im, event(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0));
    }

    /** What Android does itself for a key press: starts the wait for the
     *  screen saver again. */
    private static void userActivity() {
        try {
            IBinder power = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "power");
            Object manager = Class.forName("android.os.IPowerManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, power);
            for (Method m : Class.forName("android.os.IPowerManager").getMethods()) {
                if (!m.getName().equals("userActivity")) continue;
                long now = SystemClock.uptimeMillis();
                int button = 1;   // PowerManager.USER_ACTIVITY_EVENT_BUTTON
                if (m.getParameterCount() == 3) m.invoke(manager, now, button, 0);
                else m.invoke(manager, 0, now, button, 0);   // with the display first, since Android 12
            }
        } catch (Throwable ignored) { }
    }

    private static KeyEvent event(long downTime, long time, int action, int code, int repeat, int flags) {
        return new KeyEvent(downTime, time, action, code, repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                flags | KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
    }

    private static boolean send(Method inject, Object im, KeyEvent event) {
        try {
            return Boolean.TRUE.equals(inject.invoke(im, event, 0)); // INJECT_INPUT_EVENT_MODE_ASYNC
        } catch (Throwable t) {
            return false;
        }
    }

    /** The phone remote's fixed keys: directions, OK, Enter, Back, Home,
     *  volume, mute, media, Delete, Power, Menu and Captions. */
    static boolean allowedKey(int code) {
        switch (code) {
            case 3: case 4: case 19: case 20: case 21: case 22: case 23: case 24: case 25:
            case 26: case 66: case 67: case 82: case 85: case 87: case 88: case 89: case 90:
            case 164: case 175: return true;
            default: return false;
        }
    }

    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    private static final Pattern KEYBOARD = Pattern.compile("[A-Za-z0-9._]+/[A-Za-z0-9._$]+");

    /** The system service and arguments for a {@code c}, {@code e} or
     *  {@code s} line, or null if it is not exactly one of those. */
    static String[] systemCommand(String line) {
        if (line.length() < 3 || line.charAt(1) != ' ') return null;
        String target = line.substring(2);
        switch (line.charAt(0)) {
            case 'c':
                if (!PACKAGE.matcher(target).matches()) return null;
                return new String[] {"activity", "start", "-n",
                        target + "/tv.glass.launcher.ControlCenterActivity", "-f", "0x30000000"};
            case 'e':
            case 's':
                if (!KEYBOARD.matcher(target).matches()) return null;
                return new String[] {"input_method", "ime", line.charAt(0) == 'e' ? "enable" : "set", target};
            default: return null;
        }
    }

    /** What {@code cmd SERVICE ARGS...} does: {@code ok}, {@code err}, or
     *  {@code late} when it was asked but no clear answer came. */
    private static String system(String[] command) {
        ParcelFileDescriptor[] output = null;
        boolean asked = false;
        try (ParcelFileDescriptor none = ParcelFileDescriptor.open(new File("/dev/null"),
                ParcelFileDescriptor.MODE_READ_WRITE)) {
            IBinder service = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, command[0]);
            if (service == null) return "err";
            String[] args = java.util.Arrays.copyOfRange(command, 1, command.length);
            output = ParcelFileDescriptor.createPipe();
            CountDownLatch done = new CountDownLatch(1);
            int[] result = {-1};
            ResultReceiver receiver = new ResultReceiver((Handler) null) {
                @Override protected void onReceiveResult(int code, android.os.Bundle data) {
                    result[0] = code;
                    done.countDown();
                }
            };
            FileDescriptor in = none.getFileDescriptor(), out = output[1].getFileDescriptor();
            Method shellCommand = IBinder.class.getMethod("shellCommand", FileDescriptor.class, FileDescriptor.class,
                    FileDescriptor.class, String[].class, Class.forName("android.os.ShellCallback"), ResultReceiver.class);
            asked = true;
            shellCommand.invoke(service, in, out, out, args, null, receiver);
            if (!done.await(SYSTEM_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return "late";
            output[1].close();
            StringBuilder text = new StringBuilder();
            try (FileInputStream reply = new ParcelFileDescriptor.AutoCloseInputStream(output[0])) {
                byte[] buffer = new byte[1024];
                int n;
                while (text.length() < 4096 && (n = reply.read(buffer)) > 0)
                    text.append(new String(buffer, 0, n, StandardCharsets.US_ASCII));
            }
            return result[0] == 0 && text.indexOf("Error") < 0 ? "ok" : "err";
        } catch (Throwable t) {
            return asked ? "late" : "err";
        } finally {
            if (output != null) for (ParcelFileDescriptor end : output)
                try { end.close(); } catch (Exception ignored) { }
        }
    }

    private KeyInjector() { }
}
