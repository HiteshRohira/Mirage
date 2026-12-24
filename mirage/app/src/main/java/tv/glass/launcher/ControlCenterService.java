package tv.glass.launcher;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Parcel;
import android.os.RemoteException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Lets the phone remote, in its own process, open Control Center in the one
 *  that keeps it ready, and press keys there while Mirage itself is on screen:
 *  they arrive several times sooner than through Android. Being connected also keeps that process around. */
public final class ControlCenterService extends Service {
    private static final int TOGGLE = IBinder.FIRST_CALL_TRANSACTION, KEY = TOGGLE + 1;
    /** Longer than this and Mirage is busy: the press goes through Android. */
    private static final long KEY_MS = 150;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final IBinder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == KEY) { reply.writeInt(press(data.readInt()) ? 1 : 0); return true; }
            if (code != TOGGLE) return super.onTransact(code, data, reply, flags);
            boolean able = ControlCenterShortcut.canToggleHere();
            if (able) main.sendMessageAtFrontOfQueue(Message.obtain(main,
                    () -> ControlCenterShortcut.toggle(ControlCenterService.this)));
            reply.writeInt(able ? 1 : 0);
            return true;
        }
    };
    /** Whether the UI thread took the key. Once this gave up, it will not. */
    private boolean press(int key) {
        AtomicInteger state = new AtomicInteger();   // 1 taken, 2 not
        CountDownLatch done = new CountDownLatch(1);
        Message m = Message.obtain(main, () -> {
            if (state.compareAndSet(0, 1) && !ControlCenterShortcut.press(key)) state.set(2);
            done.countDown();
        });
        m.setAsynchronous(true);
        main.sendMessageAtFrontOfQueue(m);
        try { if (done.await(KEY_MS, TimeUnit.MILLISECONDS)) return state.get() == 1; }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return !state.compareAndSet(0, 2) && state.get() == 1;
    }
    @Override public IBinder onBind(Intent intent) { return binder; }

    /** The phone remote's end. */
    static final class Link implements ServiceConnection {
        private final Context context;
        private volatile IBinder remote;
        private boolean bound;
        Link(Context context) { this.context = context; }

        synchronized void open() {
            if (bound) return;
            try { bound = context.bindService(new Intent(context, ControlCenterService.class), this, BIND_AUTO_CREATE); }
            catch (RuntimeException ignored) { }
        }
        synchronized void close() {
            if (!bound) return;
            bound = false; remote = null;
            try { context.unbindService(this); } catch (RuntimeException ignored) { }
        }
        /** False if Control Center has to be opened another way. */
        boolean toggle() { return ask(TOGGLE, 0); }
        /** False if Mirage does not have the keys now; Android then takes it. */
        boolean press(int key) { return ask(KEY, key); }
        private boolean ask(int what, int key) {
            IBinder b = remote;
            if (b == null) return false;
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            data.writeInt(key);
            try { return b.transact(what, data, reply, 0) && reply.readInt() == 1; }
            catch (RemoteException e) { return false; }
            finally { data.recycle(); reply.recycle(); }
        }
        @Override public void onServiceConnected(ComponentName name, IBinder service) { remote = service; }
        @Override public void onServiceDisconnected(ComponentName name) { remote = null; }
    }
}
