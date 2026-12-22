package tv.glass.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeNotNull;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.os.Build;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Feeds the Bluetooth panel the system messages it gets while a speaker is
 * connecting or Bluetooth itself crashes. Uses stand-in profiles and an address
 * no device has, so nothing is paired, connected or switched.
 */
@RunWith(AndroidJUnit4.class)
public class BluetoothConnectionStateTest {
    private static final String ADDRESS = "02:00:00:00:00:01";
    private static final String HEADSET_STATE =
            "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED";

    @Before public void grantConnect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName(),
                android.Manifest.permission.BLUETOOTH_CONNECT);
    }

    @Test public void anotherProfileFailingDoesNotEndTheConnection() {
        withPanel((panel, device, toasts) -> {
            panel.press(device);
            assertTrue(panel.pending().containsKey(ADDRESS));
            panel.send(state(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, device,
                    BluetoothProfile.STATE_DISCONNECTED));
            assertTrue("still connecting", panel.pending().containsKey(ADDRESS));
            assertEquals(Collections.emptyList(), toasts);
        });
    }

    @Test public void theProfileBeingConnectedFailingIsReportedOnce() {
        withPanel((panel, device, toasts) -> {
            panel.press(device);
            panel.send(state(HEADSET_STATE, device, BluetoothProfile.STATE_DISCONNECTED));
            panel.send(state(HEADSET_STATE, device, BluetoothProfile.STATE_DISCONNECTED));
            assertFalse(panel.pending().containsKey(ADDRESS));
            assertEquals(1, toasts.size());
        });
    }

    @Test public void bluetoothGoingDownForgetsLinksAndPendingChanges() {
        withPanel((panel, device, toasts) -> {
            panel.send(new Intent(BluetoothDevice.ACTION_ACL_CONNECTED)
                    .putExtra(BluetoothDevice.EXTRA_DEVICE, device));
            assertTrue(panel.links().contains(ADDRESS));
            panel.press(device);
            panel.send(new Intent(BluetoothAdapter.ACTION_STATE_CHANGED)
                    .putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF));
            assertTrue("no stale Connected", panel.links().isEmpty());
            assertTrue(panel.pending().isEmpty());
        });
    }

    @Test public void disconnectingDropsEveryLinkOfASpeaker() {
        withPanel((panel, device, toasts) -> {
            StandInProfile sound = panel.standIn(BluetoothProfile.A2DP);
            StandInProfile calls = panel.standIn(BluetoothProfile.HEADSET);
            sound.state = calls.state = BluetoothProfile.STATE_CONNECTED;
            panel.press(device);
            assertEquals(1, sound.disconnects);
            assertEquals("still linked for calls", 1, calls.disconnects);
            assertEquals(0, sound.connects + calls.connects);
        });
    }

    @Test public void reopeningWhileBluetoothRestartsKeepsThePendingDisconnect() {
        withPanel((panel, device, toasts) -> {
            panel.standIn(BluetoothProfile.A2DP).state = BluetoothProfile.STATE_CONNECTED;
            panel.press(device);
            panel.proxies().clear();
            panel.prune();
            assertTrue(panel.pending().containsKey(ADDRESS));
        });
    }

    private interface Body { void run(Panel panel, BluetoothDevice device, List<String> toasts) throws Exception; }

    private static void withPanel(Body body) {
        try (ActivityScenario<LauncherActivity> scenario = ActivityScenario.launch(LauncherActivity.class)) {
            scenario.onActivity(activity -> {
                BluetoothAdapter adapter = activity.getSystemService(BluetoothManager.class).getAdapter();
                assumeNotNull(adapter);
                List<String> toasts = new ArrayList<>();
                BluetoothPanel.Host host = (BluetoothPanel.Host) Proxy.newProxyInstance(
                        BluetoothPanel.Host.class.getClassLoader(),
                        new Class<?>[] {BluetoothPanel.Host.class}, (proxy, method, args) -> {
                            if (method.getName().equals("toast")) toasts.add(String.valueOf(args[0]));
                            return method.getReturnType() == boolean.class ? false : null;
                        });
                Panel panel = new Panel(new BluetoothPanel(activity, host, 1f));
                panel.proxies().put(BluetoothProfile.HEADSET, new StandInProfile());
                panel.proxies().put(BluetoothProfile.A2DP, new StandInProfile());
                try {
                    body.run(panel, adapter.getRemoteDevice(ADDRESS), toasts);
                } catch (Exception error) {
                    throw new AssertionError(error);
                } finally {
                    panel.proxies().clear();
                    panel.real.destroy();
                }
            });
        }
    }

    private static Intent state(String action, BluetoothDevice device, int state) {
        return new Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, device)
                .putExtra(BluetoothProfile.EXTRA_STATE, state)
                .putExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, BluetoothProfile.STATE_CONNECTING);
    }

    /** Accepts connect() and then stays on its way, as a real profile does. */
    public static final class StandInProfile implements BluetoothProfile {
        int state = STATE_CONNECTING, connects, disconnects;
        public boolean connect(BluetoothDevice device) { connects++; return true; }
        public boolean disconnect(BluetoothDevice device) { disconnects++; return true; }
        @Override public List<BluetoothDevice> getConnectedDevices() { return Collections.emptyList(); }
        @Override public List<BluetoothDevice> getDevicesMatchingConnectionStates(int[] states) {
            return Collections.emptyList();
        }
        @Override public int getConnectionState(BluetoothDevice device) { return state; }
    }

    private static final class Panel {
        final BluetoothPanel real;
        Panel(BluetoothPanel real) { this.real = real; }

        /** Presses the device's row, which connects or disconnects it. */
        void press(BluetoothDevice device) throws Exception { call("toggleDevice", BluetoothDevice.class, device); }
        void send(Intent intent) throws Exception { call("onBroadcast", Intent.class, intent); }
        @SuppressWarnings("unchecked") Map<String, Integer> pending() { return (Map<String, Integer>) get("pendingAudio"); }
        @SuppressWarnings("unchecked") Set<String> links() { return (Set<String>) get("aclConnected"); }
        @SuppressWarnings("unchecked") Map<Integer, BluetoothProfile> proxies() {
            return (Map<Integer, BluetoothProfile>) get("proxies");
        }

        StandInProfile standIn(int profile) { return (StandInProfile) proxies().get(profile); }

        void prune() throws Exception {
            Method method = BluetoothPanel.class.getDeclaredMethod("prunePendingAudio");
            method.setAccessible(true);
            method.invoke(real);
        }

        private void call(String name, Class<?> type, Object argument) throws Exception {
            Method method = BluetoothPanel.class.getDeclaredMethod(name, type);
            method.setAccessible(true);
            method.invoke(real, argument);
        }

        private Object get(String name) {
            try {
                Field field = BluetoothPanel.class.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(real);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        }
    }
}
