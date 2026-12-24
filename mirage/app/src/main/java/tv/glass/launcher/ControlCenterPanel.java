package tv.glass.launcher;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Control Center: a full-height glass sheet on the right edge. The main page
 *  is a grid of large status tiles; AirPlay, Phone remote and Launcher settings slide
 *  in as pages of the same sheet. Bluetooth uses {@link BluetoothPanel}, which
 *  draws the identical sheet so moving between them reads as one surface. */
final class ControlCenterPanel extends FrameLayout {
    interface Host {
        String deviceName(); String networkName(); String networkStatus();
        AirPlayMonitorService.Snapshot air(); boolean airLegacyInstalled();
        String bluetoothSummary(); String remoteSummary();
        void network(); void inputs(); void bluetooth(); void settings();
        /** False where Android's keyboard cannot be used: Wi-Fi then opens elsewhere. */
        default boolean showsKeyboard(){return true;}
        default boolean hasPictureControl(){return false;}
        default void picture(){}
        void setAirEnabled(boolean on); void restartAir(); void showAirPlayer(); void setAirDebug(boolean on);
        View appearance(); View remote(); void shown(boolean visible);
        default void openLauncherAppearance() {}
        default boolean backFromAppearance() { return false; }
        /** The Appearance page opened: its sub-pages retitle this header. */
        default void appearanceHeader(SheetUi.Header header) {}
    }
    static final int SHEET_W = 464;
    private final Host host;
    private final SystemControlPages systemPages;
    private final List<List<View>> groups=new ArrayList<>();
    private final List<View> actions=new ArrayList<>();
    /** key -> {title, status, dot or null, tile} for in-place updates. */
    private final java.util.Map<String,View[]> tileParts=new java.util.HashMap<>();
    private FrameLayout card;
    private LinearLayout controls, detail;
    private View returnFocus;
    private SheetUi.Header mainHeader, detailHeader;
    /** What the AirPlay page shows now; an unchanged ping leaves it alone. */
    private String airShown;
    private android.animation.ValueAnimator scrimMotion;
    private String focusKey="network", detailKey;
    private static final String LAUNCHER_SETTINGS = "launcher-settings";
    private String settingsChild;
    private TextView shortcutPrompt;
    private boolean capturingShortcut, captureForHold;
    private ControlCenterShortcut.Press capturePress;
    private boolean sliding;
    private Runnable pendingBack;
    /** Last AirPlay headline spoken to a screen reader. */
    private String lastAnnounced;
    ControlCenterPanel(Context c,Host host) {
        super(c);this.host=host;systemPages=new SystemControlPages(c);
        NavigationMotion.load(c);
        systemPages.onStatus(status->{if("network".equals(detailKey))detailHeader.setCaption(status);});
        setLayoutParams(new FrameLayout.LayoutParams(-1,-1));
        setClickable(true);put(false);
        setContentDescription("Control Center");setOnClickListener(v->hide());
        setBackground(scrim);
    }
    /** Darkens what the sheet does not hide: everything, or only {@link #scrimArea}
     *  where Home draws the rest darker itself. */
    private final android.graphics.drawable.ColorDrawable scrim =
            new android.graphics.drawable.ColorDrawable(AmbientBackgroundView.SCRIM << 24) {
        @Override public void draw(android.graphics.Canvas canvas) {
            if(scrimArea==null){super.draw(canvas);return;}
            int save=canvas.save();
            canvas.clipRect(scrimArea);super.draw(canvas);
            canvas.restoreToCount(save);
        }
    };
    private android.graphics.Rect scrimArea;
    void scrimOnly(android.graphics.Rect area){scrimArea=area;scrim.invalidateSelf();}
    void prepare(){if(card==null)rebuild();}
    private boolean open;
    boolean isVisible(){return open;}
    /** Closed, the sheet stays drawn beside the screen: Android forgets the
     *  picture of a view that is gone, and drawing it again takes most of the
     *  time it takes to open. There it gets no keys and is not read out. */
    private void put(boolean open){
        this.open=open;
        setTranslationX(open?0:100_000);
        setFocusable(open);
        setDescendantFocusability(open?FOCUS_BEFORE_DESCENDANTS:FOCUS_BLOCK_DESCENDANTS);
        setImportantForAccessibility(open?IMPORTANT_FOR_ACCESSIBILITY_AUTO:IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if(!open && hasFocus())clearFocus();
    }
    boolean isTransitioning(){return sliding;}
    /** Coalesce Back taps while a page moves, then use the caller's real navigator. */
    boolean deferBack(Runnable action){
        if(!sliding)return false;
        pendingBack=action;return true;
    }
    private void finishTransition(Runnable finish){
        sliding=false;
        Runnable back=pendingBack;pendingBack=null;
        finish.run();
        if(back!=null && isVisible())back.run();
    }
    boolean isDetailVisible(String key){return isVisible() && key.equals(detailKey);}
    void show(View anchor,String key){ show(anchor,key,true); }
    /** {@code animate=false} when returning from the Bluetooth sheet, which
     *  occupies the same place, so the switch reads as a page change. */
    void show(View anchor,String key,boolean animate){
        if(io.github.jqssun.airplay.diagnostics.PerfTrace.ENABLED && getContext() instanceof LauncherActivity)
            ((LauncherActivity)getContext()).measurePanel("control_center",this::isVisible,
                    ()->isVisible() && !sliding && card!=null && card.isLaidOut()
                            && card.getAlpha()>=.999f && Math.abs(card.getTranslationX())<.5f && findFocus()!=null);
        // Reopened before the page it was closed on had been put away.
        if(!open && detail!=null)toMain();
        returnFocus=anchor;if(key!=null)focusKey=key;
        prepareControls();
        if(animate)GlassBackdrop.captureFor(getContext(),card);
        else GlassBackdrop.attach(card);
        put(true);
        ViewGroup in=(ViewGroup)getParent();
        if(in!=null && in.getChildAt(in.getChildCount()-1)!=this)bringToFront();
        host.shown(true);
        setAlpha(1f);
        getBackground().setAlpha(255);
        if(animate && !NavigationMotion.instant())slideIn();
        restoreFocus();
        if("airplay".equals(key))post(this::openAirPlay);
    }
    private void slideIn(){
        NativeTheme.sheetIn(card);
        // Fade the drawable without compositing the entire full-screen group.
        getBackground().setAlpha(0);
        scrimMotion=android.animation.ValueAnimator.ofInt(0,255);
        scrimMotion.setDuration(NavigationMotion.ms(160));
        scrimMotion.addUpdateListener(a->getBackground().setAlpha((Integer)a.getAnimatedValue()));
        scrimMotion.start();
    }
    /** Open in a window nobody sees yet, as the first picture of the entrance:
     *  what the window holds then is what appears when it is shown. */
    void arm(){
        show(null,"network",false);
        waiting=!NavigationMotion.instant();
        if(waiting){card.setAlpha(0f);getBackground().setAlpha(0);}
    }
    private boolean waiting;
    /** The window is being shown: come in from where {@link #arm} left off. */
    void enter(){
        if(!waiting)return;
        waiting=false;
        slideIn();
    }
    void hide(){ hide(true); }
    void hide(boolean restoreReturnFocus){
        if(!isVisible())return;
        stopShortcutCapture();
        cancelMotion();systemPages.cancel();
        open=false;host.shown(false);
        if(restoreReturnFocus && returnFocus!=null && returnFocus.isShown())returnFocus.requestFocus();
        put(false);
        // The next opening starts on the main page; have it ready by then.
        if(detail!=null)post(()->{if(!open && !sliding && detail!=null)toMain();});
    }
    private void toMain(){
        if(detail!=null)card.removeView(detail);
        detail=null;detailKey=null;settingsChild=null;
        card.setAlpha(1f);card.setTranslationX(0f);
        controls.setAlpha(1f);controls.setTranslationX(0f);
        controls.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
    }
    void refresh(){
        if(card==null || sliding)return;
        if(detailKey==null)updateTiles();
        else if(!isVisible())return;
        else if("airplay".equals(detailKey))fillAirPlay();
    }
    /** Status pings update tile text and dots in place; rebuilding the
     *  whole sheet on each ping flickered focus and restarted animations. */
    private void updateTiles(){
        AirPlayMonitorService.Snapshot air=host.air();
        boolean netOk="Connected".equals(host.networkStatus());
        setTile("network",host.networkName(),host.networkStatus(),netOk?NativeTheme.OK:NativeTheme.ERROR);
        setTile("bluetooth","Bluetooth",host.bluetoothSummary(),0);
        setTile("airplay","AirPlay",airHeadline(air),airColor(air));
        setTile("remote","Phone remote",host.remoteSummary(),0);
    }
    private void setTile(String key,String title,String status,int dotColor){
        View[] parts=tileParts.get(key);if(parts==null)return;
        if(!android.text.TextUtils.equals(((TextView)parts[0]).getText(),title))((TextView)parts[0]).setText(title);
        if(!android.text.TextUtils.equals(((TextView)parts[1]).getText(),status))((TextView)parts[1]).setText(status);
        if(parts[2]!=null&&dotColor!=0)((SheetUi.Dot)parts[2]).setColor(dotColor);
        parts[3].setContentDescription(title+", "+status);
    }
    void restoreFocus(){
        if(detail!=null){
            if(detail.findFocus()==null){View first=firstFocusable(detail);if(first!=null)first.requestFocus();}
            return;
        }
        for(View v:actions)if(focusKey.equals(v.getTag())){v.requestFocus();return;}
        if(!actions.isEmpty())actions.get(0).requestFocus();
    }
    void openAppearance(){ openAppearance(true); }
    void openAppearance(boolean animate){
        if (sliding || (detailKey != null && !LAUNCHER_SETTINGS.equals(detailKey))) return;
        View appearance = host.appearance();
        if (appearance == null) host.openLauncherAppearance();
        else {
            openDetail("appearance", getContext().getString(R.string.settings_title_main), appearance, animate);
            host.appearanceHeader(detailHeader);
        }
    }
    void openAppearanceFromLauncherSettings() { openAppearanceFromLauncherSettings(true); }
    void openAppearanceFromLauncherSettings(boolean animate) {
        openAppearance(animate);
        if ("appearance".equals(detailKey)) settingsChild = "appearance";
    }
    private void openLauncherSettings() { openLauncherSettings(null); }
    private void openLauncherSettings(String selected) {
        Context context = getContext();
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        SheetUi.add(page, row("appearance", context.getString(R.string.settings_title_main),
                context.getString(R.string.panel_appearance_subtitle),
                R.drawable.ic_feather_sliders, this::openAppearance, true));
        SheetUi.add(page, row("motion", context.getString(R.string.panel_motion_title),
                context.getString(motionName(NavigationMotion.level())),
                R.drawable.ic_feather_wind, this::openMotion, true));
        SheetUi.add(page, row("shortcut", context.getString(R.string.panel_shortcut_title),
                context.getString(R.string.panel_shortcut_subtitle),
                R.drawable.ic_feather_remote, this::openShortcut, true));
        openDetail(LAUNCHER_SETTINGS, context.getString(R.string.panel_launcher_settings), page);
        if (selected != null) page.findViewWithTag(selected).requestFocus();
    }
    private static int motionName(NavigationMotion.Level level) {
        switch (level) {
            case QUICK: return R.string.panel_motion_quick;
            case INSTANT: return R.string.panel_motion_instant;
            default: return R.string.panel_motion_smooth;
        }
    }
    private static int motionDescription(NavigationMotion.Level level) {
        switch (level) {
            case QUICK: return R.string.panel_motion_quick_description;
            case INSTANT: return R.string.panel_motion_instant_description;
            default: return R.string.panel_motion_smooth_description;
        }
    }
    private void openMotion() {
        if (sliding || !LAUNCHER_SETTINGS.equals(detailKey)) return;
        Context context = getContext();
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        for (NavigationMotion.Level level : NavigationMotion.Level.values()) {
            SheetUi.add(page, SheetUi.row(context, "motion-" + level.key, 0,
                    context.getString(motionName(level)), context.getString(motionDescription(level)),
                    SheetUi.check(context), () -> {
                        NavigationMotion.save(context, level);
                        ControlCenterOverlay.motionChanged();
                        showMotionChoice(page);
                    }));
        }
        showMotionChoice(page);
        openDetail("motion", context.getString(R.string.panel_motion_title), page);
        page.findViewWithTag("motion-" + NavigationMotion.level().key).requestFocus();
    }
    /** Tick the level in use. */
    private static void showMotionChoice(LinearLayout page) {
        for (NavigationMotion.Level level : NavigationMotion.Level.values()) {
            LinearLayout row = page.findViewWithTag("motion-" + level.key);
            boolean on = level == NavigationMotion.level();
            row.getChildAt(row.getChildCount() - 1).setVisibility(on ? VISIBLE : INVISIBLE);
            NativeTheme.choiceSemantics(row, on);
        }
    }
    private void openShortcut() {
        if (sliding || !LAUNCHER_SETTINGS.equals(detailKey)) return;
        Context context = getContext();
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        shortcutPrompt = SheetUi.note(context, context.getString(R.string.panel_shortcut_hint));
        shortcutPrompt.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        SheetUi.add(page, shortcutPrompt);
        SheetUi.add(page, row("shortcut-tap", context.getString(R.string.panel_shortcut_tap),
                context.getString(R.string.panel_shortcut_tap_description), 0,
                () -> startShortcutCapture(false), false));
        SheetUi.add(page, row("shortcut-hold", context.getString(R.string.panel_shortcut_hold),
                context.getString(R.string.panel_shortcut_hold_description), 0,
                () -> startShortcutCapture(true), false));
        SheetUi.add(page, row("shortcut-reset", context.getString(R.string.panel_shortcut_reset),
                null, 0, () -> {
                    stopShortcutCapture();
                    ControlCenterShortcut.reset(context);
                    shortcutPrompt.setText(R.string.panel_shortcut_restored);
                }, false));

        AccessibilityManager manager = context.getSystemService(AccessibilityManager.class);
        boolean serviceEnabled = manager != null && manager.getEnabledAccessibilityServiceList(-1)
                .stream().anyMatch(info -> info.getResolveInfo().serviceInfo.name
                        .equals(SettingsKeyService.class.getName()));
        if (!serviceEnabled) {
            SheetUi.add(page, row("shortcut-accessibility",
                    context.getString(R.string.panel_shortcut_accessibility),
                    context.getString(R.string.panel_shortcut_home_only),
                    0, this::openShortcutAccessibility, true));
        }
        openDetail("shortcut", context.getString(R.string.panel_shortcut_title), page);
    }
    private void openShortcutAccessibility() {
        try {
            getContext().startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            hide();
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(getContext(), R.string.panel_shortcut_accessibility_unavailable,
                    Toast.LENGTH_SHORT).show();
        }
    }
    private void startShortcutCapture(boolean hold) {
        capturingShortcut = true;
        captureForHold = hold;
        capturePress = null;
        showShortcutCapturePrompt();
        ControlCenterShortcut.startCapture(this);
    }
    private void showShortcutCapturePrompt() {
        shortcutPrompt.setText(captureForHold
                ? R.string.panel_shortcut_capture_hold : R.string.panel_shortcut_capture_tap);
    }
    private void stopShortcutCapture() {
        if (!capturingShortcut) return;
        capturingShortcut = false;
        capturePress = null;
        shortcutPrompt.setText(R.string.panel_shortcut_hint);
        ControlCenterShortcut.stopCapture(this);
    }
    boolean isCapturingShortcut() {
        return capturingShortcut && isVisible();
    }
    boolean dispatchShortcutCapture(KeyEvent event) {
        if (!isCapturingShortcut() || ControlCenterShortcut.isDeviceKey(event.getKeyCode())) {
            return false;
        }
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) stopShortcutCapture();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0 && !event.isCanceled()) {
                if (ControlCenterShortcut.canAssign(code)) {
                    capturePress = new ControlCenterShortcut.Press(event);
                    shortcutPrompt.setText(R.string.panel_shortcut_release);
                } else {
                    shortcutPrompt.setText(R.string.panel_shortcut_reserved);
                }
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP
                && capturePress != null && capturePress.matches(event)) {
            if (event.isCanceled()) {
                capturePress = null;
                showShortcutCapturePrompt();
            } else {
                ControlCenterShortcut.save(getContext(), code, captureForHold);
                stopShortcutCapture();
                shortcutPrompt.setText(R.string.panel_shortcut_saved);
            }
        }
        return true;
    }
    void openAirPlay(){
        if(sliding || detailKey!=null)return;
        LinearLayout page=new LinearLayout(getContext());page.setOrientation(LinearLayout.VERTICAL);
        airPage=page;airShown=null;
        openDetail("airplay","AirPlay",page);fillAirPlay();
    }
    private LinearLayout airPage;
    /** (Re)fill the AirPlay page in place, keeping the focused action. */
    private void fillAirPlay(){
        LinearLayout page=airPage;if(page==null || !"airplay".equals(detailKey))return;
        Context c=getContext();
        AirPlayMonitorService.Snapshot s=host.air();
        boolean on=s.state!=AirPlayStatus.State.OFF, legacy=host.airLegacyInstalled();
        String headline=airHeadline(s), name=s.name.isEmpty()?host.deviceName():s.name;
        String shown=s.state+"|"+s.session+"|"+name+"|"+s.debug+"|"+legacy+"|"+(s.debug?s.diagnostics:"");
        if(shown.equals(airShown))return;
        airShown=shown;
        View f=page.findFocus();String keep=f!=null&&f.getTag()!=null?f.getTag().toString():null;
        boolean hadFocus=f!=null;
        if(hadFocus)SheetUi.holdFocus(page);
        page.removeAllViews();
        if(lastAnnounced!=null&&!headline.equals(lastAnnounced))NativeTheme.announce(page,"AirPlay "+headline);
        lastAnnounced=headline;

        LinearLayout status=new LinearLayout(c);status.setOrientation(LinearLayout.VERTICAL);
        int pad=px(SheetUi.PLATE_PAD);status.setPadding(pad,pad,pad,pad);NativeTheme.setRow(status,false,NativeTheme.R_ROW);
        LinearLayout top=new LinearLayout(c);top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(new SheetUi.Dot(c,airColor(s)),new LinearLayout.LayoutParams(px(12),px(12)));
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-2,-2);sp.setMarginStart(px(10));
        top.addView(SheetUi.text(c,headline,NativeTheme.BODY,true),sp);
        status.addView(top);
        TextView title=SheetUi.text(c,name,NativeTheme.TITLE,false);
        title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(-1,-2);np.topMargin=px(10);status.addView(title,np);
        TextView how=SheetUi.text(c,airExplain(s),NativeTheme.BODY,true);how.setLineSpacing(px(3),1f);
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,-2);hp.topMargin=px(8);status.addView(how,hp);
        SheetUi.add(page,status);

        if(s.inSession())SheetUi.add(page,row("air-show","Show on TV","Bring the AirPlay screen back",R.drawable.ic_feather_tv,host::showAirPlayer,false));
        SheetUi.add(page,SheetUi.toggleRow(c,"air-toggle",R.drawable.ic_airplay,"AirPlay receiver",on?"Visible to Apple devices":"Hidden from Apple devices",on,()->host.setAirEnabled(!on)));
        if(on)SheetUi.add(page,row("air-restart","Restart receiver",s.inSession()?"Ends the current session":"Try this if your iPhone can’t find the TV",R.drawable.ic_feather_refresh,host::restartAir,false));
        if(legacy)SheetUi.add(page,row("air-legacy","Remove the old AirPlay app","It lists this TV twice",R.drawable.ic_feather_warning,()->{
            try{c.startActivity(new Intent(Intent.ACTION_DELETE,
                    android.net.Uri.parse("package:"+AirPlayMonitorService.LEGACY_RECEIVER_PKG)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
            catch(RuntimeException ignored){}
        },false));
        if(on)SheetUi.add(page,SheetUi.toggleRow(c,"air-debug",R.drawable.ic_feather_file,"Detailed logging",s.debug?"Turn off when you’re done":"Only for tracking down a problem",s.debug,()->host.setAirDebug(!s.debug)));
        if(on&&s.debug&&!s.diagnostics.isEmpty()){
            TextView diag=SheetUi.text(c,s.diagnostics,NativeTheme.CAPTION,true);diag.setLineSpacing(px(3),1f);diag.setPadding(0,px(6),0,0);
            SheetUi.add(page,diag);
        }
        if(hadFocus){
            View target=keep==null?null:page.findViewWithTag(keep);
            if(target==null)target=firstFocusable(page);
            if(target!=null)target.requestFocus();
            SheetUi.releaseFocus(page);
        }
    }
    private static String airHeadline(AirPlayMonitorService.Snapshot s){
        if(s.state==AirPlayStatus.State.OFF)return "Off";
        switch(s.session){
            case "mirroring":return "Mirroring now";
            case "video":return "Playing video";
            case "audio":return "Playing audio";
            case "connecting":return "Connecting";
            default:return s.state==AirPlayStatus.State.READY?"Ready":s.state==AirPlayStatus.State.FAILED?"Not visible":"Starting";
        }
    }
    private String airExplain(AirPlayMonitorService.Snapshot s){
        String name=s.name.isEmpty()?host.deviceName():s.name;
        if(s.state==AirPlayStatus.State.OFF)return "Turn AirPlay on to mirror or play from an iPhone, iPad or Mac.";
        switch(s.session){
            case "mirroring":return "On the AirPlay screen, press Back twice to stop mirroring. Your iPhone controls what is shown.";
            case "video":return "On the AirPlay screen, Back stops the video. Your iPhone controls playback.";
            case "audio":return "Back leaves the music screen; the music keeps playing. Your iPhone controls playback.";
            case "connecting":return "An Apple device is connecting.";
            default:break;
        }
        if(s.state==AirPlayStatus.State.FAILED)return "Your devices can’t see this TV right now. Mirage keeps retrying; Restart usually fixes it.";
        return "On your iPhone, open Control Center → Screen Mirroring and choose “"+name+"”.";
    }
    static int airColor(AirPlayMonitorService.Snapshot s){
        if(s.state==AirPlayStatus.State.OFF)return NativeTheme.OFF;
        if(s.inSession())return NativeTheme.ACTIVE;
        return s.state==AirPlayStatus.State.READY?NativeTheme.OK:s.state==AirPlayStatus.State.FAILED?NativeTheme.ERROR:NativeTheme.BUSY;
    }
    void openNetwork(){if(host.showsKeyboard())openDetail("network","Wi-Fi",systemPages.wifi(host::network));else host.network();}
    void openInputs(){openDetail("input","Inputs",systemPages.inputs(host::inputs,this::hide));}
    void openPicture(){host.picture();}
    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (!hasWindowFocus) stopShortcutCapture();
    }
    @Override protected void onDetachedFromWindow(){stopShortcutCapture();systemPages.close();super.onDetachedFromWindow();}
    private void openDetail(String key,String title,View content){ openDetail(key,title,content,true); }
    private void openDetail(String key,String title,View content,boolean animate){
        if (sliding) return;
        boolean enteringSettingsChild = LAUNCHER_SETTINGS.equals(detailKey);
        boolean returningToSettings = LAUNCHER_SETTINGS.equals(key) && settingsChild != null;
        if (detailKey != null && !enteringSettingsChild && !returningToSettings) return;
        boolean replacingDetail = detail != null;
        if (replacingDetail) card.removeView(detail);
        if (enteringSettingsChild) settingsChild = key;
        if (returningToSettings) settingsChild = null;
        detailKey = key;
        focusKey = replacingDetail || "appearance".equals(key) ? LAUNCHER_SETTINGS : key;
        detail=new LinearLayout(getContext());SheetUi.inset(detail);
        detailHeader=new SheetUi.Header(detail,title,detailCaption(key),true);
        View back=backRow(detailHeader.bar);
        if ("appearance".equals(key)) back.setOnClickListener(v -> {
            if (!host.backFromAppearance()) backToControls();
        });
        if(content.getParent() instanceof ViewGroup)((ViewGroup)content.getParent()).removeView(content);
        SheetUi.scroll(detail,content);
        if("appearance".equals(key)){content.setFocusable(true);content.setFocusableInTouchMode(true);}
        card.addView(detail,new FrameLayout.LayoutParams(-1,-1));
        controls.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if (replacingDetail) {
            focusDetail(key, content, back);
            return;
        }
        int distance=px(SHEET_W);
        if (!animate || NavigationMotion.instant()) {
            controls.setTranslationX(-distance);controls.setAlpha(0f);
            focusDetail(key, content, back);
            return;
        }
        detail.setTranslationX(distance);sliding=true;
        controls.animate().translationX(-distance).alpha(0).setDuration(NavigationMotion.ms(260)).setInterpolator(new DecelerateInterpolator()).start();
        detail.animate().translationX(0).setDuration(NavigationMotion.ms(260)).setInterpolator(new DecelerateInterpolator())
            .withEndAction(()->finishTransition(()->focusDetail(key, content, back))).start();
    }
    private void focusDetail(String key, View content, View back) {
        View first = "appearance".equals(key) ? content : firstFocusable(content);
        // A page that is still loading keeps focus without lighting up Back.
        if (first != null) first.requestFocus(); else SheetUi.holdFocus(content);
    }
    private String detailCaption(String key) {
        switch (key) {
            case "network": return host.networkStatus();
            case "airplay": return getContext().getString(R.string.panel_airplay_caption);
            case "remote": return getContext().getString(R.string.panel_remote_caption);
            case "input": return getContext().getString(R.string.panel_inputs_caption);
            case "motion": return getContext().getString(R.string.panel_motion_caption);
            case "shortcut": return getContext().getString(R.string.panel_shortcut_caption);
            case LAUNCHER_SETTINGS: return getContext().getString(R.string.panel_launcher_settings_caption);
            default: return null;
        }
    }
    private static View firstFocusable(View v){
        if(v.isFocusable() && v.getVisibility()==VISIBLE && !(v instanceof ViewGroup && ((ViewGroup)v).getChildCount()>0 && !v.isClickable()))return v;
        if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){View f=firstFocusable(((ViewGroup)v).getChildAt(i));if(f!=null)return f;}
        return null;
    }
    void backToControls(){
        if(detailKey==null || sliding)return;
        if(capturingShortcut){stopShortcutCapture();return;}
        if (settingsChild != null) { openLauncherSettings(settingsChild); return; }
        systemPages.cancel();
        final LinearLayout old=detail;
        if(NavigationMotion.instant()){
            controls.setTranslationX(0f);controls.setAlpha(1f);
            showControls(old);return;
        }
        sliding=true;
        controls.animate().translationX(0).alpha(1).setDuration(NavigationMotion.ms(260)).setInterpolator(new DecelerateInterpolator()).start();
        old.animate().translationX(px(SHEET_W)).setDuration(NavigationMotion.ms(260)).setInterpolator(new DecelerateInterpolator()).withEndAction(()->finishTransition(()->showControls(old))).start();
    }
    private void showControls(View old){
        controls.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        detail=null;detailKey=null;settingsChild=null;
        updateTiles();restoreFocus();
        card.removeView(old);
    }
    /** Dispatch both edges to native Appearance widgets without letting the
     *  window's fallback focus search reach the home screen at a slider edge. */
    boolean dispatchAppearanceWidgetKey(KeyEvent event){
        if(isDetailVisible("network") && findFocus() instanceof android.widget.EditText
                && event.getKeyCode()!=KeyEvent.KEYCODE_BACK && event.getKeyCode()!=KeyEvent.KEYCODE_ESCAPE
                && event.getKeyCode()!=KeyEvent.KEYCODE_DPAD_UP && event.getKeyCode()!=KeyEvent.KEYCODE_DPAD_DOWN){
            super.dispatchKeyEvent(event);return true;
        }
        if(!isDetailVisible("appearance") || sliding)return false;
        switch(event.getKeyCode()){
            case KeyEvent.KEYCODE_DPAD_LEFT:case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:case KeyEvent.KEYCODE_BUTTON_A:
                super.dispatchKeyEvent(event);return true;
            default:return false;
        }
    }
    boolean key(int key){
        if(sliding){
            if(key==KeyEvent.KEYCODE_BACK || key==KeyEvent.KEYCODE_ESCAPE)deferBack(()->key(key));
            return true;
        }
        if(key==KeyEvent.KEYCODE_BACK || key==KeyEvent.KEYCODE_ESCAPE){if(systemPages.back())return true;if(detailKey!=null)backToControls();else hide();return true;}
        if(detailKey!=null){
            if(key==KeyEvent.KEYCODE_DPAD_UP || key==KeyEvent.KEYCODE_DPAD_DOWN){
                int direction=key==KeyEvent.KEYCODE_DPAD_UP?View.FOCUS_UP:View.FOCUS_DOWN;
                View focused=detail.findFocus();
                View next=focused==null?firstFocusable(detail)
                        :FocusFinder.getInstance().findNextFocus(detail,focused,direction);
                if(next!=null)next.requestFocus(direction);
                // At either edge, keep focus on the current row. Falling through
                // to the activity lets Android search the apps behind the sheet.
                return true;
            }
            if(!"appearance".equals(detailKey) && (key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_BUTTON_A)){
                View selected=findFocus();if(selected!=null && selected.isClickable())selected.performClick();return true;
            }
            // Keep focus inside the sheet: LEFT/RIGHT never escape to the home row.
            return key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT
                    ? !"appearance".equals(detailKey) : false;
        }
        int row=0,col=0;
        for(int r=0;r<groups.size();r++)for(int c=0;c<groups.get(r).size();c++)if(groups.get(r).get(c).hasFocus()){row=r;col=c;}
        switch(key){
            case KeyEvent.KEYCODE_DPAD_UP:row=Math.max(0,row-1);break;
            case KeyEvent.KEYCODE_DPAD_DOWN:row=Math.min(groups.size()-1,row+1);break;
            case KeyEvent.KEYCODE_DPAD_LEFT:col=Math.max(0,col-1);break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:col=Math.min(groups.get(row).size()-1,col+1);break;
            case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:case KeyEvent.KEYCODE_BUTTON_A:
                View selected=findFocus();if(selected!=null)selected.performClick();return true;
            default:return false;
        }
        groups.get(row).get(Math.min(col,groups.get(row).size()-1)).requestFocus();return true;
    }
    private void cancelMotion(){pendingBack=null;if(scrimMotion!=null){scrimMotion.cancel();scrimMotion=null;}if(card!=null)card.animate().cancel();if(controls!=null)controls.animate().cancel();if(detail!=null)detail.animate().cancel();animate().cancel();sliding=false;}
    private void prepareControls(){
        stopShortcutCapture();
        cancelMotion();
        if(card==null){rebuild();return;}
        toMain();
        // Whatever changed since the last look comes right after the first picture.
        removeCallbacks(lookAgain);post(lookAgain);
    }
    private final Runnable lookAgain=this::lookAgain;
    private void lookAgain(){
        if(!isVisible())return;
        mainHeader.setCaption(host.deviceName());
        if(detailKey==null && !sliding)updateTiles();
    }
    private void rebuild(){
        cancelMotion();removeAllViews();groups.clear();actions.clear();tileParts.clear();detailKey=null;detail=null;settingsChild=null;
        card=NativeTheme.sheet(getContext());card.setOnClickListener(v->{});
        if(isVisible())GlassBackdrop.attach(card);
        addView(card,NativeTheme.sheetParams(getContext()));
        controls=new LinearLayout(getContext());SheetUi.inset(controls);
        card.addView(controls,new FrameLayout.LayoutParams(-1,-1));
        mainHeader=new SheetUi.Header(controls,"Control Center",host.deviceName(),false);

        AirPlayMonitorService.Snapshot air=host.air();
        View net=tile("network",R.drawable.ic_feather_wifi,host.networkName(),host.networkStatus(),"Connected".equals(host.networkStatus())?NativeTheme.OK:NativeTheme.ERROR,this::openNetwork);
        View bt=tile("bluetooth",R.drawable.ic_bt,"Bluetooth",host.bluetoothSummary(),0,()->{focusKey="bluetooth";host.bluetooth();});
        View ap=tile("airplay",R.drawable.ic_airplay,"AirPlay",airHeadline(air),airColor(air),this::openAirPlay);
        View remote=tile("remote",R.drawable.ic_btp_remote,"Phone remote",host.remoteSummary(),0,()->openDetail("remote","Phone remote",host.remote()));
        View input=tile("input",R.drawable.ic_feather_input,"Inputs","HDMI & sources",0,this::openInputs);
        String launcherSettings = getContext().getString(R.string.panel_launcher_settings);
        View launcher = tile(LAUNCHER_SETTINGS, R.drawable.ic_feather_sliders, launcherSettings,
                getContext().getString(R.string.panel_launcher_settings_subtitle), 0, this::openLauncherSettings);
        addTiles(net,bt);addTiles(ap,remote);addTiles(input,launcher);

        View settings = SheetUi.row(getContext(), "settings", R.drawable.ic_feather_settings,
                host.hasPictureControl() ? "Settings" : "System settings",
                host.hasPictureControl() ? null : "Network, display, sound and more",
                host.hasPictureControl() ? null : SheetUi.chevron(getContext()), host::settings);
        track(settings);
        if (host.hasPictureControl()) {
            settings.setContentDescription("System settings");
            View picture = row("picture", "Picture", null, R.drawable.ic_feather_tv, this::openPicture, false);
            track(picture);
            LinearLayout footer = new LinearLayout(getContext());
            LinearLayout.LayoutParams pictureParams = new LinearLayout.LayoutParams(0, -1, 1);
            pictureParams.setMarginEnd(px(SheetUi.GAP));
            footer.addView(picture, pictureParams);
            footer.addView(settings, new LinearLayout.LayoutParams(0, -1, 1));
            controls.addView(footer, new LinearLayout.LayoutParams(-1, -2));
            groups.add(Arrays.asList(picture, settings));
        } else {
            controls.addView(settings, new LinearLayout.LayoutParams(-1, -2));
            groups.add(Arrays.asList(settings));
        }
    }
    /** Tile rows share the height the header and System settings leave over, so
     *  the sheet is always filled evenly. */
    private void addTiles(View a,View b){
        LinearLayout line=new LinearLayout(getContext());
        LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(0,-1,1);ap.setMarginEnd(px(SheetUi.GAP));
        line.addView(a,ap);line.addView(b,new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1);lp.bottomMargin=px(SheetUi.GAP);
        controls.addView(line,lp);groups.add(Arrays.asList(a,b));
    }
    /** Large Control Center tile: icon and status dot on top, title and live
     *  status beneath. Focus turns it into the light plate. */
    private View tile(String key,int resource,String title,String status,int dotColor,Runnable action){
        Context c=getContext();
        LinearLayout t=new LinearLayout(c);t.setOrientation(LinearLayout.VERTICAL);
        // Large system text needs the room for a two-line title.
        boolean largeText=c.getResources().getConfiguration().fontScale>1.15f;
        int side=px(SheetUi.PLATE_PAD), pad=px(largeText?12:SheetUi.PLATE_PAD), glyph=px(largeText?22:28);
        t.setPadding(side,pad,side,pad);
        t.setFocusable(true);t.setFocusableInTouchMode(true);t.setClickable(true);t.setTag(key);
        t.setContentDescription(title+", "+status);
        LinearLayout top=new LinearLayout(c);top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(SheetUi.icon(c,resource),new LinearLayout.LayoutParams(glyph,glyph));
        top.addView(new View(c),new LinearLayout.LayoutParams(0,1,1));
        View dotView=dotColor!=0?new SheetUi.Dot(c,dotColor):null;
        if(dotView!=null)top.addView(dotView,new LinearLayout.LayoutParams(px(12),px(12)));
        t.addView(top,new LinearLayout.LayoutParams(-1,-2));
        t.addView(new View(c),new LinearLayout.LayoutParams(-1,0,1));
        TextView titleView=SheetUi.text(c,title,NativeTheme.ROW,false);
        titleView.setMaxLines(2);titleView.setEllipsize(TextUtils.TruncateAt.END);t.addView(titleView);
        TextView sub=SheetUi.text(c,status,NativeTheme.CAPTION,true);sub.setSingleLine(true);sub.setEllipsize(TextUtils.TruncateAt.END);
        tileParts.put(key,new View[]{titleView,sub,dotView,t});
        LinearLayout.LayoutParams sl=new LinearLayout.LayoutParams(-1,-2);sl.topMargin=px(3);t.addView(sub,sl);
        NativeTheme.setRow(t,false,NativeTheme.R_ROW);
        t.setOnClickListener(v->{v.requestFocus();focusKey=key;action.run();});
        t.setOnFocusChangeListener((v,f)->{if(f)focusKey=key;SheetUi.select(t,f);});
        actions.add(t);return t;
    }
    /** Make the shared title bar this page's Back button. */
    private View backRow(LinearLayout bar){
        bar.setFocusable(true);bar.setFocusableInTouchMode(true);bar.setClickable(true);bar.setTag("detail-back");bar.setContentDescription("Back");
        NativeTheme.setRow(bar,false,NativeTheme.R_ROW);bar.getBackground().setAlpha(0);
        bar.setOnClickListener(v->backToControls());
        bar.setOnFocusChangeListener((v,f)->{SheetUi.select(bar,f);if(!f)bar.getBackground().setAlpha(0);});
        return bar;
    }
    private View row(String key,String title,String subtitle,int resource,Runnable action,boolean chevron){
        return SheetUi.row(getContext(),key,resource,title,subtitle,chevron?SheetUi.chevron(getContext()):null,action);
    }
    /** A main-page row: remember it as the place to return to. */
    private void track(View row){
        String key=(String)row.getTag();
        row.setOnFocusChangeListener((v,f)->{if(f)focusKey=key;SheetUi.select(v,f);});
        actions.add(row);
    }
    private int px(float n){return NativeTheme.px(getContext(),n);}
}
