package tv.glass.launcher;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.Toast;

/** Control Center over another app: the panel, its Bluetooth page and the keys
 *  that drive them, whichever kind of window they are in. */
final class ControlCenterSheet {
    /** The window the sheet is in. */
    interface Window {
        void start(Intent intent);
        /** The sheet closed, or something it opened takes its place. */
        void close();
        /** False where Android's keyboard would be hidden behind this window;
         *  pages that need it are then opened with {@link #openPage}. */
        default boolean showsKeyboard() { return true; }
        default void openPage(String page) { }
    }

    private final Context context;
    private final FrameLayout root;
    private final Window window;
    private final ControlCenterPanel controls;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothPanel bluetooth;
    private boolean swapping, closing;
    private final Runnable refresh = new Runnable() {
        public void run() { controls.refresh(); handler.postDelayed(this, 2000); }
    };

    ControlCenterSheet(Context context, FrameLayout root, Window window) {
        this.context = context; this.root = root; this.window = window;
        controls = new ControlCenterPanel(context, new Host());
        root.addView(controls);
    }

    ControlCenterPanel controls() { return controls; }
    void prepare() { controls.prepare(); }
    /** Lay out and draw the main page without keeping it up to date. */
    void arm() { controls.arm(); }
    /** The armed page is on screen from now on. */
    void enter() { controls.enter(); resume(); }

    /** Show the main page, or go straight to {@code page}. */
    void show(String page) {
        controls.show(null, page == null ? "network" : page, page == null);
        if ("network".equals(page)) controls.openNetwork();
        resume();
    }
    void resume() { handler.removeCallbacks(refresh); handler.post(refresh); }
    void pause() { handler.removeCallbacks(refresh); }

    /** Close every page and let go of Bluetooth. */
    void release() {
        pause();
        closing = true;
        controls.hide(false);
        if (bluetooth != null) { bluetooth.destroy(); bluetooth = null; }
        closing = false;
    }

    /** True if the sheet used the key; otherwise it belongs to the window. */
    boolean key(KeyEvent event) {
        if (controls.isCapturingShortcut()) return controls.dispatchShortcutCapture(event);
        int code = event.getKeyCode();
        if (deviceKey(code)) return false;
        if (controls.dispatchAppearanceWidgetKey(event)) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (bluetooth != null && bluetooth.isVisible()) bluetooth.handleKeyDown(code);
            else controls.key(code);
        }
        return true;
    }
    boolean isCapturingShortcut() { return controls.isCapturingShortcut(); }

    /** True if there was a page to go back from. */
    boolean back() {
        if (bluetooth != null && bluetooth.isVisible()) return bluetooth.handleKeyDown(KeyEvent.KEYCODE_BACK);
        return controls.isVisible() && controls.key(KeyEvent.KEYCODE_BACK);
    }

    private static boolean deviceKey(int code) {
        switch(code) {
            case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_SLEEP: case KeyEvent.KEYCODE_WAKEUP: case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP: case KeyEvent.KEYCODE_MEDIA_NEXT: case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: return true;
            default:return false;
        }
    }

    /** Opens the first of these screens this TV has. */
    private void open(String... actions) {
        for (String action : actions) {
            try { window.start(new Intent(action)); window.close(); return; }
            catch (RuntimeException ignored) { }
        }
        toast("This control is unavailable on this TV");
    }
    private void toast(String text) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show(); }

    private void showBluetooth() {
        if (bluetooth == null) bluetooth = new BluetoothPanel(context, new BluetoothHost(),
                context.getResources().getDisplayMetrics().density);
        swapping = true; controls.hide(false); swapping = false;
        bluetooth.show(false);
    }

    private final class Host implements ControlCenterPanel.Host {
        public String deviceName() { String n=Settings.Global.getString(context.getContentResolver(),Settings.Global.DEVICE_NAME); return n==null?"This TV":n; }
        public String networkName() { return "Network"; }
        public String networkStatus() {
            ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps=cm==null?null:cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps!=null?"Connected":"Not connected";
        }
        public AirPlayMonitorService.Snapshot air() { return AirPlayMonitorService.read(context); }
        public boolean airLegacyInstalled() { return AirPlayMonitorService.legacyReceiverInstalled(context); }
        public String bluetoothSummary() { return "Devices & audio"; }
        public String remoteSummary() { return GlassRemoteAccess.enabled(context)?"Use your iPhone":"Off"; }
        public boolean showsKeyboard() { return window.showsKeyboard(); }
        public void network() {
            if (window.showsKeyboard()) open(Settings.ACTION_WIFI_SETTINGS);
            else window.openPage("network");
        }
        public void inputs() { open("android.settings.TV_INPUT_SETTINGS"); }
        public void settings() { open(Settings.ACTION_SETTINGS); }
        public boolean hasPictureControl() { return true; }
        public void picture() { open(Settings.ACTION_DISPLAY_SETTINGS); }
        public void bluetooth() { showBluetooth(); }
        public void setAirEnabled(boolean on) { AirPlayMonitorService.setEnabled(context,on); }
        public void setAirDebug(boolean on) { AirPlayMonitorService.setDebug(context,on); }
        public void restartAir() { AirPlayMonitorService.start(context,AirPlayMonitorService.ACTION_RESTART); }
        public void showAirPlayer() { window.start(new Intent(context,tv.glass.airplay.AirPlayPlayerActivity.class)); window.close(); }
        public View appearance() { return null; }
        public void openLauncherAppearance() {
            window.start(new Intent(context, LauncherActivity.class)
                    .putExtra(LauncherActivity.EXTRA_OPEN_APPEARANCE, true));
            window.close();
        }
        public View remote() { return GlassRemotePanel.create(context); }
        public void shown(boolean visible) { if (!visible && !swapping && !closing) window.close(); }
    }

    private final class BluetoothHost implements BluetoothPanel.Host {
        public FrameLayout root() { return root; }
        public View anchor() { return controls.findFocus(); }
        public Interpolator menuIn() { return new DecelerateInterpolator(); }
        public Interpolator menuOut() { return new DecelerateInterpolator(); }
        public boolean isLetThroughKey(int code) { return deviceKey(code); }
        public void onPanelShown() { }
        public void onPanelHidden() { if (!closing) controls.show(null,"bluetooth",false); }
        public void openBtSettings() { open(Settings.ACTION_BLUETOOTH_SETTINGS, LauncherActivity.ACTION_TV_CONNECT_INPUT, Settings.ACTION_SETTINGS); }
        public void openBtPairing() { open("com.tcl.settings.action.BT_PAIR", LauncherActivity.ACTION_TV_CONNECT_INPUT,
                Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS); }
        public void openSystemSettings() { open(Settings.ACTION_SETTINGS); }
        public boolean hasBtSettingsScreen() { return new Intent(Settings.ACTION_BLUETOOTH_SETTINGS).resolveActivity(context.getPackageManager())!=null; }
        public boolean hasDeviceSettingsScreen() { return false; }
        public void openDeviceSettings(BluetoothDevice device,String name) { openBtSettings(); }
        public void refreshPill() { controls.refresh(); }
        public void toast(String text) { ControlCenterSheet.this.toast(text); }
        public boolean returnsToControlCenter() { return true; }
        public String subtitle() { return "Devices & audio"; }
    }
}
