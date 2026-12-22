package tv.glass.launcher;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Dropdown under the toolbar Bluetooth pill: paired devices with live
 *  connection state, a per-device view (audio connect/disconnect and the
 *  system device page), an in-panel scan-and-pair flow on Android 12+, and a
 *  way out to system settings. Built lazily on first open and driven by the
 *  activity's key dispatch while visible. */
@SuppressLint("MissingPermission")
final class BluetoothPanel {

    interface Host {
        FrameLayout root();
        View anchor();
        Interpolator menuIn();
        Interpolator menuOut();
        boolean isLetThroughKey(int keyCode);
        void onPanelShown();
        void onPanelHidden();
        void openBtSettings();
        void openBtPairing();
        void openSystemSettings();
        boolean hasBtSettingsScreen();
        boolean hasDeviceSettingsScreen();
        void openDeviceSettings(BluetoothDevice device, String name);
        void refreshPill();
        void toast(String text);
        /** Back returns to Control Center rather than Home. */
        boolean returnsToControlCenter();
        /** One-line summary under the sheet title. */
        String subtitle();
    }

    private static final int MAX_LISTED_DEVICES = 6;
    private static final int MAX_FOUND_DEVICES = 8;

    private static final int ROW_LABEL = 0;
    private static final int ROW_INFO = 1;
    private static final int ROW_DEVICE = 2;
    private static final int ROW_ACTION = 3;

    private static final int ACT_PAIR_NEW = 1;
    private static final int ACT_SETTINGS = 2;
    private static final int ACT_SEARCH_AGAIN = 3;
    private static final int ACT_PAIR_DEVICE = 4;
    private static final int ACT_AUDIO_TOGGLE = 5;
    private static final int ACT_OPEN_DEVICE = 6;
    private static final int ACT_DEVICE_SETTINGS = 7;
    private static final int ACT_OPEN_SETTINGS = 8;

    /** BluetoothProfile.HID_HOST (hidden), used by remotes and keyboards. */
    private static final int HID_HOST = 4;
    /** Android itself gives an audio connection 30 s; giving up sooner reported
     *  a failure for speakers that then connected. */
    private static final long AUDIO_TIMEOUT_MS = 32_000L;
    private static final String UUID_A2DP_SINK = "0000110b-0000-1000-8000-00805f9b34fb";

    private static final class Row {
        final int type;
        final int action;
        final int iconRes;
        final String text;
        final String status;
        /** Trailing status dot, or 0 for none. */
        final int statusColor;
        final BluetoothDevice device;

        Row(int type, int action, int iconRes, String text, String status,
            int statusColor, BluetoothDevice device) {
            this.type = type;
            this.action = action;
            this.iconRes = iconRes;
            this.text = text;
            this.status = status;
            this.statusColor = statusColor;
            this.device = device;
        }

        boolean selectable() { return type == ROW_ACTION; }
    }

    private final Activity activity;
    private final Host host;

    private FrameLayout overlay;
    private LinearLayout card;
    private LinearLayout column;
    private ScrollView scroll;
    private SheetUi.Header header;

    private final List<Row> rows = new ArrayList<>();
    private final List<Row> renderedRows = new ArrayList<>();
    private int paintedSelection = Integer.MIN_VALUE;
    private int selected = -1;
    /** Selection last spoken to a screen reader (the panel moves its own highlight, not focus). */
    private int announcedSelection = -1;
    private boolean scanMode;
    private boolean discovering;
    private BluetoothDevice pairing;
    private final Set<String> failedPairs = new HashSet<>();
    private final LinkedHashMap<String, BluetoothDevice> found = new LinkedHashMap<>();
    private final Set<String> aclConnected = new HashSet<>();
    private final Map<Integer, BluetoothProfile> proxies = new HashMap<>();
    /** Every proxy handed to us, also while its service is down: each one stays
     *  registered with Android until it is closed. */
    private final Map<Integer, BluetoothProfile> openedProxies = new HashMap<>();
    /** Profiles asked for; Android rebinds these itself after a Bluetooth crash. */
    private final Set<Integer> requestedProxies = new HashSet<>();
    private final Map<String, Integer> pendingAudio = new HashMap<>();
    /** Which profile each pending change is about; the others report too. */
    private final Map<String, Integer> pendingProfile = new HashMap<>();
    private final Map<String, Runnable> audioTimeouts = new HashMap<>();
    private final Map<String, Long> performanceAudioStarts =
            io.github.jqssun.airplay.diagnostics.PerfTrace.ENABLED ? new HashMap<>() : null;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean btSettingsScreen;
    private boolean deviceSettingsScreen;
    private BluetoothDevice detail;
    private BroadcastReceiver receiver;

    BluetoothPanel(Activity activity, Host host, float density) {
        this.activity = activity;
        this.host = host;
    }

    boolean isVisible() {
        return overlay != null && overlay.getVisibility() == View.VISIBLE;
    }

    void show() { show(true); }

    void show(boolean animate) {
        if(io.github.jqssun.airplay.diagnostics.PerfTrace.ENABLED && activity instanceof LauncherActivity)
            ((LauncherActivity)activity).measurePanel("bluetooth_panel",this::isVisible,
                    ()->isVisible() && card!=null && card.isLaidOut() && card.getAlpha()>=.999f
                            && Math.abs(card.getTranslationX())<.5f);
        if (overlay == null) build();
        FrameLayout ov = overlay;
        LinearLayout c = card;
        if (ov == null || c == null) return;
        scanMode = false;
        pairing = null;
        failedPairs.clear();
        found.clear();
        // A connect/disconnect started before the sheet was closed is
        // still running; keep showing it until it lands or times out.
        prunePendingAudio();
        detail = null;
        btSettingsScreen = host.hasBtSettingsScreen();
        deviceSettingsScreen = host.hasDeviceSettingsScreen();
        selected = -1;
        register();
        rebuild();
        anchorUnderPill(c);
        host.onPanelShown();
        ov.setVisibility(View.VISIBLE);
        ov.bringToFront();
        ov.requestFocus();
        c.animate().cancel();
        c.setTranslationX(0f);
        c.setAlpha(1f);
        if (animate) { GlassBackdrop.captureFor(activity, c); NativeTheme.sheetIn(c); }
        else GlassBackdrop.attach(c);
    }

    void showPairing() {
        if(canScanInPanel()) enterScanMode();
        else {hide();host.openBtPairing();}
    }

    void showDeviceDetails(BluetoothDevice device) {
        detail=device; selected=-1; rebuild();
    }

    void hide() {
        final FrameLayout ov = overlay;
        final LinearLayout c = card;
        if (ov == null || ov.getVisibility() != View.VISIBLE) return;
        stopDiscovery();
        // Profile binding is activity-scoped. Rebinding three system services
        // on every open blocks the first animation frame on slower TVs.
        if (c != null && !host.returnsToControlCenter()) {
            c.animate().cancel();
            c.animate().alpha(0f).translationX(NativeTheme.px(activity, 36))
                    .setDuration(140).setInterpolator(host.menuOut()).withLayer()
                    .withEndAction(() -> {
                        if (ov != overlay) return;
                        ov.setVisibility(View.GONE);
                        host.onPanelHidden();
                    })
                    .start();
        } else {
            ov.setVisibility(View.GONE);
            host.onPanelHidden();
        }
        View a = host.anchor();
        if (a != null) a.requestFocus();
    }

    void destroy() {
        stopDiscovery();
        clearPendingAudio();
        unregister();
        FrameLayout ov = overlay;
        if (ov != null) {
            FrameLayout r = host.root();
            if (r != null) r.removeView(ov);
        }
        overlay = null;
        card = null;
        column = null;
        scroll = null;
        header = null;
    }

    boolean handleKeyDown(int kc) {
        switch (kc) {
            case KeyEvent.KEYCODE_DPAD_UP:
                moveSelection(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                moveSelection(+1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                activate(selected);
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (scanMode) leaveScanMode();
                else if (detail != null) leaveDetail();
                else hide();
                return true;
            default:
                return !host.isLetThroughKey(kc);
        }
    }

    private void build() {
        FrameLayout r = host.root();
        if (r == null) return;
        FrameLayout ov = new FrameLayout(activity) {
            @Override public boolean onTouchEvent(MotionEvent ev) {
                if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                    LinearLayout c = card;
                    if (c != null) {
                        float x = ev.getX(), y = ev.getY();
                        if (x < c.getX() || x > c.getX() + c.getWidth()
                                || y < c.getY() || y > c.getY() + c.getHeight()) {
                            hide();
                            return true;
                        }
                    }
                }
                return super.onTouchEvent(ev);
            }
        };
        ov.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        ov.setVisibility(View.GONE);
        ov.setClickable(true);
        ov.setFocusable(true);

        LinearLayout c = new LinearLayout(activity);
        SheetUi.inset(c);
        c.setBackground(NativeTheme.glass(activity, NativeTheme.R_SHEET, true));
        c.setElevation(px(18));
        c.setClipToOutline(true);

        header = new SheetUi.Header(c, "Bluetooth", null, true);

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        // A long device list scrolls; the highlight pulls its row into view.
        ScrollView sv = new ScrollView(activity);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFocusable(false);
        sv.addView(col, new ScrollView.LayoutParams(-1, -2));
        c.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        c.setLayoutParams(NativeTheme.sheetParams(activity));
        ov.addView(c);
        r.addView(ov);
        overlay = ov;
        card = c;
        column = col;
        scroll = sv;
    }

    /** The sheet always docks to the right edge, like Control Center. */
    private void anchorUnderPill(View c) {
        FrameLayout.LayoutParams wanted=NativeTheme.sheetParams(activity);
        android.view.ViewGroup.LayoutParams existing=c.getLayoutParams();
        if(existing instanceof FrameLayout.LayoutParams){
            FrameLayout.LayoutParams have=(FrameLayout.LayoutParams)existing;
            if(have.width==wanted.width && have.height==wanted.height && have.gravity==wanted.gravity
                    && have.topMargin==wanted.topMargin && have.bottomMargin==wanted.bottomMargin
                    && have.getMarginEnd()==wanted.getMarginEnd())return;
        }
        c.setLayoutParams(wanted);
    }

    private void renderHeader() {
        if (header == null) return;
        boolean nested = scanMode || detail != null || host.returnsToControlCenter();
        header.setBack(nested);
        if (scanMode) {
            header.title.setText(str(R.string.bt_panel_pair_new));
            header.setCaption(str(R.string.bt_panel_scan_caption));
        } else if (detail != null) {
            header.title.setText(nameOf(detail));
            header.setCaption(deviceKind(detail));
        } else {
            header.title.setText("Bluetooth");
            header.setCaption(host.subtitle());
        }
    }

    private String deviceKind(BluetoothDevice d) {
        try {
            BluetoothClass bc = d.getBluetoothClass();
            if (bc != null) {
                switch (bc.getMajorDeviceClass()) {
                    case BluetoothClass.Device.Major.AUDIO_VIDEO: return "Audio device";
                    case BluetoothClass.Device.Major.PERIPHERAL: return "Remote or keyboard";
                    case BluetoothClass.Device.Major.PHONE: return "Phone";
                    case BluetoothClass.Device.Major.COMPUTER: return "Computer";
                    default: break;
                }
            }
        } catch (RuntimeException ignored) { }
        return "Bluetooth device";
    }

    private int px(float v) { return NativeTheme.px(activity, v); }

    // ── Row model ───────────────────────────────────────────────────────

    private void rebuild() {
        Row prev = (selected >= 0 && selected < rows.size()) ? rows.get(selected) : null;
        rows.clear();
        if (detail != null && !isBonded(detail)) detail = null;
        if (scanMode) buildScanRows();
        else if (detail != null) buildDetailRows(detail);
        else buildListRows();
        selected = -1;
        if (prev != null) {
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                if (r.selectable() && r.action == prev.action && sameDevice(r.device, prev.device)) {
                    selected = i;
                    break;
                }
            }
        }
        if (selected < 0) selected = firstSelectable();
        render();
    }

    private void buildListRows() {
        BluetoothAdapter a = adapter();
        if (!hasConnectPermission()) {
            rows.add(info(R.drawable.ic_bt_off, str(R.string.bt_panel_need_permission),
                    str(R.string.bt_panel_need_permission_caption)));
        } else if (a == null || !isEnabled(a)) {
            rows.add(info(R.drawable.ic_bt_off, str(R.string.bt_panel_off),
                    str(R.string.bt_panel_off_caption)));
        } else {
            List<BluetoothDevice> connected = new ArrayList<>();
            List<BluetoothDevice> idle = new ArrayList<>();
            Set<String> live = connectedAddresses(a);
            for (BluetoothDevice d : bonded(a)) {
                if (live.contains(d.getAddress())) connected.add(d);
                else idle.add(d);
            }
            int shown = 0;
            int total = connected.size() + idle.size();
            if (!connected.isEmpty()) {
                rows.add(label(str(R.string.bt_panel_connected)));
                for (BluetoothDevice d : connected) {
                    if (shown++ >= MAX_LISTED_DEVICES) break;
                    rows.add(pairedRow(d, true));
                }
            }
            if (!idle.isEmpty() && shown < MAX_LISTED_DEVICES) {
                rows.add(label(str(R.string.bt_panel_paired)));
                for (BluetoothDevice d : idle) {
                    if (shown++ >= MAX_LISTED_DEVICES) break;
                    rows.add(pairedRow(d, false));
                }
            }
            if (total == 0) rows.add(info(R.drawable.ic_bt, str(R.string.bt_panel_no_devices),
                    str(R.string.bt_panel_no_devices_caption)));
            else if (total > MAX_LISTED_DEVICES) {
                rows.add(label(activity.getString(R.string.bt_panel_more,
                        total - MAX_LISTED_DEVICES)));
            }
            rows.add(action(ACT_PAIR_NEW, R.drawable.ic_btp_add, str(R.string.bt_panel_pair_new)));
        }
        rows.add(settingsRow());
    }

    private Row settingsRow() {
        return btSettingsScreen
                ? action(ACT_SETTINGS, R.drawable.ic_btp_settings, str(R.string.bt_panel_settings))
                : action(ACT_OPEN_SETTINGS, R.drawable.ic_btp_settings,
                        str(R.string.bt_panel_open_settings));
    }

    private Row pairedRow(BluetoothDevice d, boolean connected) {
        Integer target = pendingAudio.get(d.getAddress());
        if (target != null) {
            return device(d, str(target == BluetoothProfile.STATE_CONNECTED
                    ? R.string.bt_status_connecting : R.string.bt_status_disconnecting),
                    NativeTheme.BUSY, ROW_ACTION, ACT_OPEN_DEVICE);
        }
        return device(d, str(connected ? R.string.bt_status_connected : R.string.bt_status_not_connected),
                connected ? NativeTheme.OK : 0, ROW_ACTION, ACT_OPEN_DEVICE);
    }

    private void buildDetailRows(BluetoothDevice d) {
        BluetoothAdapter a = adapter();
        boolean connected = a != null && connectedAddresses(a).contains(d.getAddress());
        Row header = pairedRow(d, connected);
        rows.add(new Row(ROW_DEVICE, 0, header.iconRes, header.text, header.status,
                header.statusColor, d));
        boolean any = false;
        Integer target = pendingAudio.get(d.getAddress());
        boolean a2dpUp = a2dpState(d) == BluetoothProfile.STATE_CONNECTED;
        if (target != null) {
            rows.add(action(ACT_AUDIO_TOGGLE, R.drawable.ic_btp_searching,
                    str(target == BluetoothProfile.STATE_CONNECTED
                            ? R.string.bt_status_connecting : R.string.bt_status_disconnecting)));
            any = true;
        } else if (proxies.containsKey(BluetoothProfile.A2DP)
                && (a2dpUp || (!connected && isAudioSink(d)))) {
            rows.add(action(ACT_AUDIO_TOGGLE, a2dpUp ? R.drawable.ic_bt_off : R.drawable.ic_bt_connected,
                    str(a2dpUp ? R.string.bt_action_disconnect : R.string.bt_action_connect)));
            any = true;
        } else if (!connected && isInputDevice(d)) {
            rows.add(info(R.drawable.ic_btp_remote,
                    activity.getString(R.string.bt_detail_press_button, nameOf(d)), null));
        }
        if (deviceSettingsScreen) {
            rows.add(action(ACT_DEVICE_SETTINGS, R.drawable.ic_btp_settings,
                    str(R.string.bt_detail_rename_unpair)));
            any = true;
        }
        if (!any) rows.add(settingsRow());
    }

    private void buildScanRows() {
        if (discovering) {
            rows.add(info(R.drawable.ic_btp_searching, str(R.string.bt_panel_searching),
                    str(R.string.bt_panel_searching_caption)));
        } else if (found.isEmpty()) {
            rows.add(info(R.drawable.ic_bt, str(R.string.bt_panel_none_found),
                    str(R.string.bt_panel_none_found_caption)));
        }
        if (!found.isEmpty()) rows.add(label(str(R.string.bt_panel_available)));
        for (BluetoothDevice d : found.values()) {
            String status;
            int color = 0;
            if (sameDevice(d, pairing)) {
                status = str(R.string.bt_status_pairing);
                color = NativeTheme.BUSY;
            } else if (failedPairs.contains(d.getAddress())) {
                status = str(R.string.bt_status_pair_failed);
                color = NativeTheme.ERROR;
            } else status = str(R.string.bt_status_pair);
            rows.add(device(d, status, color, ROW_ACTION, ACT_PAIR_DEVICE));
        }
        if (!discovering) {
            rows.add(action(ACT_SEARCH_AGAIN, R.drawable.ic_btp_searching,
                    str(R.string.bt_panel_search_again)));
        }
    }

    private Row label(String t) { return new Row(ROW_LABEL, 0, 0, t, null, 0, null); }

    /** An empty or waiting state: icon, what is going on, what to do. */
    private Row info(int icon, String t, String caption) {
        return new Row(ROW_INFO, 0, icon, t, caption, 0, null);
    }

    private Row action(int act, int icon, String t) {
        return new Row(ROW_ACTION, act, icon, t, null, 0, null);
    }

    private Row device(BluetoothDevice d, String status, int color, int type, int act) {
        return new Row(type, act, iconFor(d), nameOf(d), status, color, d);
    }

    // ── Rendering ───────────────────────────────────────────────────────

    private void render() {
        LinearLayout col = column;
        if (col == null) return;
        renderHeader();
        if(sameRenderedRows()) {paintSelection();return;}
        col.removeAllViews();
        renderedRows.clear();renderedRows.addAll(rows);
        paintedSelection=Integer.MIN_VALUE;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            View v = r.type == ROW_LABEL ? SheetUi.section(activity, r.text) : rowView(r);
            if (r.selectable()) {
                final int idx = i;
                v.setClickable(true);
                v.setOnClickListener(x -> {
                    x.playSoundEffect(SoundEffectConstants.CLICK);
                    selected = idx;
                    paintSelection();
                    activate(idx);
                });
            }
            SheetUi.add(col, v);
        }
        paintSelection();
    }

    private boolean sameRenderedRows(){
        if(renderedRows.size()!=rows.size())return false;
        for(int i=0;i<rows.size();i++){
            Row a=rows.get(i),b=renderedRows.get(i);
            if(a.type!=b.type || a.action!=b.action || a.iconRes!=b.iconRes
                    || a.statusColor!=b.statusColor || !sameDevice(a.device,b.device)
                    || !java.util.Objects.equals(a.text,b.text)
                    || !java.util.Objects.equals(a.status,b.status))return false;
        }
        return true;
    }

    /** The shared sheet row. This panel moves its own highlight, so rows are
     *  never focusable themselves. */
    private View rowView(Row r) {
        if (!r.selectable()) return SheetUi.info(activity, r.iconRes, r.text, r.status);
        View dot = null;
        if (r.statusColor != 0) {
            dot = new SheetUi.Dot(activity, r.statusColor);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(12), px(12));
            lp.setMarginStart(px(12));
            dot.setLayoutParams(lp);
        } else if (r.action == ACT_SETTINGS || r.action == ACT_OPEN_SETTINGS || r.action == ACT_DEVICE_SETTINGS) {
            dot = SheetUi.chevron(activity);
        }
        LinearLayout row = SheetUi.plate(activity, r.iconRes, r.text, r.status, dot);
        // A screen reader hears the device, its state and what selecting does.
        row.setContentDescription(r.text + (r.status != null ? ", " + r.status : "")
                + (r.device == null ? "" : r.action == ACT_PAIR_DEVICE ? ", double-tap to pair"
                : ", double-tap to connect or disconnect"));
        return row;
    }

    private void paintSelection() {
        LinearLayout col = column;
        if (col == null) return;
        if (paintedSelection == selected) return;
        for (int i = 0; i < col.getChildCount() && i < rows.size(); i++) {
            if (!rows.get(i).selectable()) continue;
            View row = col.getChildAt(i);
            boolean sel = i == selected;
            if (sel && i != announcedSelection) {
                announcedSelection = i;
                CharSequence d = row.getContentDescription();
                if (d != null) NativeTheme.announce(row, d);
            }
            SheetUi.select(row, sel);
            // The first row also brings back the headings above it.
            if (sel) SheetUi.reveal(scroll, i == firstSelectable() ? col.getChildAt(0) : row);
        }
        paintedSelection = selected;
    }

    private void moveSelection(int dir) {
        int n = rows.size();
        if (n == 0 || selected < 0) return;
        int i = selected;
        for (int step = 0; step < n; step++) {
            i = (i + dir + n) % n;
            if (rows.get(i).selectable()) {
                selected = i;
                paintSelection();
                return;
            }
        }
    }

    private int firstSelectable() {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).selectable()) return i;
        return -1;
    }

    // ── Actions ─────────────────────────────────────────────────────────

    private void activate(int idx) {
        if (idx < 0 || idx >= rows.size()) return;
        Row r = rows.get(idx);
        if (!r.selectable()) return;
        switch (r.action) {
            case ACT_PAIR_NEW:
                if (canScanInPanel()) enterScanMode();
                else {
                    hide();
                    host.openBtPairing();
                }
                break;
            case ACT_SETTINGS:
                hide();
                host.openBtSettings();
                break;
            case ACT_SEARCH_AGAIN:
                found.clear();
                failedPairs.clear();
                startDiscovery();
                break;
            case ACT_PAIR_DEVICE:
                pair(r.device);
                break;
            case ACT_AUDIO_TOGGLE:
                toggleDevice(detail);
                break;
            case ACT_OPEN_DEVICE:
                toggleDevice(r.device);
                break;
            case ACT_DEVICE_SETTINGS: {
                BluetoothDevice d = detail;
                if (d == null) break;
                String name = nameOf(d);
                hide();
                host.openDeviceSettings(d, name);
                break;
            }
            case ACT_OPEN_SETTINGS:
                hide();
                host.openSystemSettings();
                break;
            default:
                break;
        }
    }

    private void leaveDetail() {
        BluetoothDevice d = detail;
        detail = null;
        selected = -1;
        rebuild();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.action == ACT_OPEN_DEVICE && sameDevice(r.device, d)) {
                selected = i;
                paintSelection();
                break;
            }
        }
    }

    private void toggleDevice(BluetoothDevice d) {
        if (d == null) return;
        final String addr = d.getAddress();
        if (pendingAudio.containsKey(addr)) return;
        final BluetoothProfile profile=controlProfile(d);
        final boolean connect = profileState(profile,d) != BluetoothProfile.STATE_CONNECTED;
        // A scan still running, ours or the system pairing screen's, takes the
        // radio time the connection needs.
        if (connect) cancelScan();
        long performanceStart=io.github.jqssun.airplay.diagnostics.PerfTrace.begin();
        if (!invokeProfile(profile, connect, d)) {
            io.github.jqssun.airplay.diagnostics.PerfTrace.end(connect?"bluetooth_connect_rejected":"bluetooth_disconnect_rejected",performanceStart,0,1);
            // Remotes and keyboards connect themselves; Android rarely lets an
            // app do it, so say what works.
            host.toast(activity.getString(!connect ? R.string.toast_bt_disconnect_failed
                    : isInputDevice(d) ? R.string.bt_detail_press_button
                    : R.string.toast_bt_connect_failed, nameOf(d)));
            return;
        }
        // A speaker that also takes calls is linked twice. Dropping only its
        // sound left it "Connected", and the next press connected it again.
        if (!connect) for (BluetoothProfile other : new ArrayList<>(proxies.values())) {
            if (other != profile && profileState(other, d) == BluetoothProfile.STATE_CONNECTED)
                invokeProfile(other, false, d);
        }
        final int target = connect ? BluetoothProfile.STATE_CONNECTED
                : BluetoothProfile.STATE_DISCONNECTED;
        pendingAudio.put(addr, target);
        for (Map.Entry<Integer, BluetoothProfile> e : proxies.entrySet()) {
            if (e.getValue() == profile) pendingProfile.put(addr, e.getKey());
        }
        if(performanceAudioStarts!=null)performanceAudioStarts.put(addr,performanceStart);
        Runnable timeout = () -> {
            finishAudioMeasurement(addr,"timeout",2);
            audioTimeouts.remove(addr);
            Integer id = pendingProfile.remove(addr);
            // Bluetooth may have restarted meanwhile and handed out a new proxy.
            BluetoothProfile current = id == null ? profile : proxies.get(id);
            if (pendingAudio.remove(addr) == null || !isVisible()) return;
            if (profileState(current,d) != target) {
                host.toast(activity.getString(connect ? R.string.toast_bt_connect_failed
                        : R.string.toast_bt_disconnect_failed, nameOf(d)));
            }
            host.refreshPill();
            rebuild();
        };
        audioTimeouts.put(addr, timeout);
        handler.postDelayed(timeout, AUDIO_TIMEOUT_MS);
        rebuild();
    }

    private void onProfileState(int profile, BluetoothDevice d, int state, int prev) {
        if (d == null) return;
        String addr = d.getAddress();
        Integer target = pendingAudio.get(addr);
        if (target == null) return;
        // A headset profile failing says nothing about the speaker connection
        // still being set up next to it.
        Integer waitingFor = pendingProfile.get(addr);
        if (waitingFor != null && waitingFor != profile) return;
        if (state == target) {
            finishAudioMeasurement(addr,"confirmed",0);
            clearPendingAudio(addr);
        } else if (target == BluetoothProfile.STATE_CONNECTED
                && state == BluetoothProfile.STATE_DISCONNECTED
                && prev == BluetoothProfile.STATE_CONNECTING) {
            finishAudioMeasurement(addr,"failed",1);
            clearPendingAudio(addr);
            host.toast(activity.getString(R.string.toast_bt_connect_failed, nameOf(d)));
        }
    }

    private void clearPendingAudio(String addr) {
        finishAudioMeasurement(addr,"canceled",3);
        pendingAudio.remove(addr);
        pendingProfile.remove(addr);
        Runnable t = audioTimeouts.remove(addr);
        if (t != null) handler.removeCallbacks(t);
    }

    /** Drop pending entries whose device already reached its target while
     *  the sheet was closed (profile events are not received then). */
    private void prunePendingAudio() {
        BluetoothAdapter a = adapter();
        if (a == null) { clearPendingAudio(); return; }
        for (String addr : new java.util.ArrayList<>(pendingAudio.keySet())) {
            try {
                BluetoothDevice d = a.getRemoteDevice(addr);
                Integer target = pendingAudio.get(addr);
                Integer id = pendingProfile.get(addr);
                BluetoothProfile profile = id == null ? controlProfile(d) : proxies.get(id);
                // No proxy means Bluetooth is restarting, not that it is disconnected.
                if (target != null && profile != null && profileState(profile, d) == target) {
                    finishAudioMeasurement(addr,"observed_after_reopen",0);clearPendingAudio(addr);
                }
            } catch (RuntimeException e) { clearPendingAudio(addr); }
        }
    }

    private void clearPendingAudio() {
        if(performanceAudioStarts!=null)for(String addr:new java.util.ArrayList<>(performanceAudioStarts.keySet()))
            finishAudioMeasurement(addr,"canceled",3);
        for (Runnable t : audioTimeouts.values()) handler.removeCallbacks(t);
        audioTimeouts.clear();
        pendingAudio.clear();
        pendingProfile.clear();
    }

    private void finishAudioMeasurement(String addr,String outcome,int result){
        if(performanceAudioStarts==null)return;
        Long started=performanceAudioStarts.remove(addr);if(started==null)return;
        Integer target=pendingAudio.get(addr);
        String action=target!=null && target==BluetoothProfile.STATE_CONNECTED?"connect":"disconnect";
        io.github.jqssun.airplay.diagnostics.PerfTrace.end("bluetooth_"+action+"_"+outcome,started,0,result);
    }

    /** BluetoothA2dp.connect/disconnect are hidden but on the unrestricted
     *  hidden-API list through Android 14, gated only by the normal Bluetooth
     *  permission. Any failure just reports false. */
    @SuppressLint({"DiscouragedPrivateApi", "PrivateApi"})
    private static boolean invokeProfile(BluetoothProfile proxy, boolean connect, BluetoothDevice d) {
        if (proxy==null) return false;
        try {
            Object r = proxy.getClass()
                    .getMethod(connect ? "connect" : "disconnect", BluetoothDevice.class)
                    .invoke(proxy, d);
            return Boolean.TRUE.equals(r);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private boolean canScanInPanel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        return activity.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN)
                        == PackageManager.PERMISSION_GRANTED
                && hasConnectPermission();
    }

    private void enterScanMode() {
        scanMode = true;
        found.clear();
        failedPairs.clear();
        pairing = null;
        selected = -1;
        startDiscovery();
    }

    private void leaveScanMode() {
        stopDiscovery();
        scanMode = false;
        pairing = null;
        selected = -1;
        rebuild();
    }

    private void startDiscovery() {
        BluetoothAdapter a = adapter();
        boolean started = false;
        if (a != null) {
            try {
                if (a.isDiscovering()) a.cancelDiscovery();
                started = a.startDiscovery();
            } catch (SecurityException ignored) {
            }
        }
        discovering = started;
        rebuild();
    }

    private void stopDiscovery() {
        if (!discovering) return;
        discovering = false;
        cancelScan();
    }

    private void cancelScan() {
        BluetoothAdapter a = adapter();
        if (a == null) return;
        try {
            if (a.isDiscovering()) a.cancelDiscovery();
        } catch (SecurityException ignored) {
        }
    }

    private void pair(BluetoothDevice d) {
        if (d == null || pairing != null) return;
        discovering = false;
        cancelScan();
        failedPairs.remove(d.getAddress());
        boolean ok;
        try {
            ok = d.createBond();
        } catch (SecurityException e) {
            ok = false;
        }
        if (ok) pairing = d;
        else failedPairs.add(d.getAddress());
        rebuild();
    }

    // ── Broadcasts and profile proxies ──────────────────────────────────

    private void register() {
        if (receiver != null) { openProxies(); return; }
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                onBroadcast(intent);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED");
        f.addAction("android.bluetooth.input.profile.action.CONNECTION_STATE_CHANGED");
        try {
            activity.registerReceiver(receiver, f);
        } catch (RuntimeException e) {
            receiver = null;
            return;
        }
        openProxies();
    }

    private void unregister() {
        BroadcastReceiver r = receiver;
        receiver = null;
        if (r != null) {
            try { activity.unregisterReceiver(r); } catch (RuntimeException ignored) { }
        }
        BluetoothAdapter a = adapter();
        // closeProfileProxy can call onServiceDisconnected synchronously
        // (BluetoothHeadset does on Android 14), which removes from proxies.
        java.util.List<Map.Entry<Integer, BluetoothProfile>> open =
                new java.util.ArrayList<>(openedProxies.entrySet());
        openedProxies.clear();
        proxies.clear();
        requestedProxies.clear();
        aclConnected.clear();
        if (a == null) return;
        for (Map.Entry<Integer, BluetoothProfile> e : open) {
            try { a.closeProfileProxy(e.getKey(), e.getValue()); } catch (RuntimeException ignored) { }
        }
    }

    private void openProxies() {
        BluetoothAdapter a = adapter();
        if (a == null || !hasConnectPermission()) return;
        int[] profiles = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                ? new int[] { BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.LE_AUDIO, HID_HOST }
                : new int[] { BluetoothProfile.A2DP, BluetoothProfile.HEADSET, HID_HOST };
        BluetoothProfile.ServiceListener l = new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (receiver == null) {
                    try { a.closeProfileProxy(profile, proxy); } catch (RuntimeException ignored) { }
                    return;
                }
                proxies.put(profile, proxy);
                openedProxies.put(profile, proxy);
                if (isVisible() && !scanMode) rebuild();
            }
            @Override public void onServiceDisconnected(int profile) {
                if (proxies.remove(profile) != null && isVisible() && !scanMode) rebuild();
            }
        };
        for (int p : profiles) {
            if (requestedProxies.contains(p)) continue;
            try {
                if (a.getProfileProxy(activity.getApplicationContext(), l, p)) requestedProxies.add(p);
            } catch (RuntimeException ignored) { }
        }
    }

    private void onBroadcast(Intent intent) {
        String act = intent.getAction();
        if (act == null) return;
        BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        switch (act) {
            case BluetoothDevice.ACTION_ACL_CONNECTED:
                if (d != null) aclConnected.add(d.getAddress());
                break;
            case BluetoothDevice.ACTION_ACL_DISCONNECTED:
                if (d != null) aclConnected.remove(d.getAddress());
                break;
            case BluetoothAdapter.ACTION_DISCOVERY_STARTED:
                discovering = true;
                break;
            case BluetoothAdapter.ACTION_DISCOVERY_FINISHED:
                discovering = false;
                break;
            case BluetoothDevice.ACTION_FOUND:
            case BluetoothDevice.ACTION_NAME_CHANGED:
                if (d != null && scanMode && !found.containsKey(d.getAddress())
                        && found.size() < MAX_FOUND_DEVICES
                        && !TextUtils.isEmpty(safeName(d)) && !isBonded(d)) {
                    found.put(d.getAddress(), d);
                }
                break;
            case BluetoothDevice.ACTION_BOND_STATE_CHANGED:
                onBondChanged(d, intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,
                        BluetoothDevice.BOND_NONE));
                break;
            case "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED":
            case "android.bluetooth.input.profile.action.CONNECTION_STATE_CHANGED":
            case BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED:
                onProfileState(act.equals(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                        ? BluetoothProfile.A2DP
                        : act.contains(".headset.") ? BluetoothProfile.HEADSET : HID_HOST,
                        d, intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1),
                        intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1));
                break;
            case BluetoothAdapter.ACTION_STATE_CHANGED:
                if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                        != BluetoothAdapter.STATE_ON) {
                    scanMode = false;
                    discovering = false;
                    detail = null;
                    // Going off, or crashing, drops every link without telling
                    // us one by one; keeping them showed "Connected" for good.
                    aclConnected.clear();
                    clearPendingAudio();
                }
                break;
            default:
                break;
        }
        // The launcher follows Bluetooth itself while this sheet is closed.
        if(isVisible()){host.refreshPill();rebuild();}
    }

    private void onBondChanged(BluetoothDevice d, int state) {
        if (d == null || !sameDevice(d, pairing)) return;
        if (state == BluetoothDevice.BOND_BONDED) {
            pairing = null;
            scanMode = false;
            host.toast(activity.getString(R.string.toast_bt_paired, nameOf(d)));
        } else if (state == BluetoothDevice.BOND_NONE) {
            pairing = null;
            failedPairs.add(d.getAddress());
        }
    }

    // ── Bluetooth reads ─────────────────────────────────────────────────

    private BluetoothAdapter adapter() {
        BluetoothManager bm = activity.getSystemService(BluetoothManager.class);
        return bm != null ? bm.getAdapter() : null;
    }

    private boolean hasConnectPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || activity.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                        == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isEnabled(BluetoothAdapter a) {
        try {
            return a.isEnabled();
        } catch (SecurityException e) {
            return false;
        }
    }

    private List<BluetoothDevice> bonded(BluetoothAdapter a) {
        List<BluetoothDevice> out = new ArrayList<>();
        try {
            Set<BluetoothDevice> s = a.getBondedDevices();
            if (s != null) out.addAll(s);
        } catch (SecurityException ignored) {
        }
        return out;
    }

    private boolean isBonded(BluetoothDevice d) {
        try {
            return d.getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (SecurityException e) {
            return false;
        }
    }

    private BluetoothProfile controlProfile(BluetoothDevice device) {
        if(isInputDevice(device))return proxies.get(HID_HOST);
        BluetoothProfile audio=proxies.get(BluetoothProfile.A2DP);
        if(isAudioSink(device)||profileState(audio,device)==BluetoothProfile.STATE_CONNECTED)return audio;
        for(BluetoothProfile profile:proxies.values())if(profileState(profile,device)==BluetoothProfile.STATE_CONNECTED)return profile;
        return proxies.get(BluetoothProfile.HEADSET);
    }
    private static int profileState(BluetoothProfile profile,BluetoothDevice device) {
        if(profile==null)return BluetoothProfile.STATE_DISCONNECTED;
        try{return profile.getConnectionState(device);}catch(RuntimeException e){return BluetoothProfile.STATE_DISCONNECTED;}
    }

    private int a2dpState(BluetoothDevice d) {
        BluetoothProfile p = proxies.get(BluetoothProfile.A2DP);
        if (p == null || d == null) return BluetoothProfile.STATE_DISCONNECTED;
        try {
            return p.getConnectionState(d);
        } catch (RuntimeException e) {
            return BluetoothProfile.STATE_DISCONNECTED;
        }
    }

    private boolean isAudioSink(BluetoothDevice d) {
        ParcelUuid[] uuids;
        try {
            uuids = d.getUuids();
        } catch (SecurityException e) {
            uuids = null;
        }
        if (uuids != null && uuids.length > 0) {
            for (ParcelUuid u : uuids) {
                if (u != null && UUID_A2DP_SINK.equalsIgnoreCase(u.toString())) return true;
            }
            return false;
        }
        BluetoothClass c = bluetoothClass(d);
        return c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
    }

    private boolean isInputDevice(BluetoothDevice d) {
        BluetoothClass c = bluetoothClass(d);
        return c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.PERIPHERAL;
    }

    private static BluetoothClass bluetoothClass(BluetoothDevice d) {
        try {
            return d.getBluetoothClass();
        } catch (SecurityException e) {
            return null;
        }
    }

    private Set<String> connectedAddresses(BluetoothAdapter a) {
        Set<String> out = new HashSet<>(aclConnected);
        for (BluetoothProfile p : proxies.values()) {
            try {
                for (BluetoothDevice d : p.getConnectedDevices()) out.add(d.getAddress());
            } catch (RuntimeException ignored) {
            }
        }
        BluetoothManager bm = activity.getSystemService(BluetoothManager.class);
        if (bm != null) {
            try {
                for (BluetoothDevice d : bm.getConnectedDevices(BluetoothProfile.GATT)) {
                    out.add(d.getAddress());
                }
            } catch (RuntimeException ignored) {
            }
        }
        for (BluetoothDevice d : bonded(a)) {
            if (out.contains(d.getAddress())) continue;
            try {
                Object r = d.getClass().getMethod("isConnected").invoke(d);
                if (Boolean.TRUE.equals(r)) out.add(d.getAddress());
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
        }
        return out;
    }

    private String safeName(BluetoothDevice d) {
        try {
            return d.getName();
        } catch (SecurityException e) {
            return null;
        }
    }

    private String nameOf(BluetoothDevice d) {
        String n = safeName(d);
        return TextUtils.isEmpty(n) ? str(R.string.bt_unknown_device) : n;
    }

    static int iconFor(BluetoothDevice d) {
        BluetoothClass c = bluetoothClass(d);
        if (c == null) return R.drawable.ic_bt;
        int major = c.getMajorDeviceClass();
        int dev = c.getDeviceClass();
        if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) {
            if (dev == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER
                    || dev == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO
                    || dev == BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO
                    || dev == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO) {
                return R.drawable.ic_btp_speaker;
            }
            return R.drawable.ic_btp_headphones;
        }
        if (major == BluetoothClass.Device.Major.PERIPHERAL) {
            int minor = dev & 0x3C;
            if ((dev & 0x40) != 0) return R.drawable.ic_btp_keyboard;
            if (minor == 0x08 || minor == 0x04) return R.drawable.ic_btp_gamepad;
            return R.drawable.ic_btp_remote;
        }
        return R.drawable.ic_bt;
    }

    private static boolean sameDevice(BluetoothDevice a, BluetoothDevice b) {
        if (a == null || b == null) return a == b;
        return a.getAddress().equals(b.getAddress());
    }

    private String str(int res) { return activity.getString(res); }

}
