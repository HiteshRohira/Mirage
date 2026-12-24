package tv.glass.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;

/** Control Center in a separate translucent task: dismissing it returns to the
 *  app beneath, never Home. Used when {@link ControlCenterOverlay} is not
 *  available, and for its pages that need Android's keyboard. */
public final class ControlCenterActivity extends Activity {
    /** The page to open right away. */
    private static final String EXTRA_PAGE = "page";
    private static WeakReference<ControlCenterActivity> showing = new WeakReference<>(null);
    private ControlCenterSheet sheet;
    private final ControlCenterShortcut.Matcher shortcut = new ControlCenterShortcut.Matcher();

    static Intent intent(android.content.Context context, String page) {
        return new Intent(context, ControlCenterActivity.class).putExtra(EXTRA_PAGE, page)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }
    /** Closes the one on screen, if there is one. */
    static boolean closeShowing() {
        ControlCenterActivity a = showing.get();
        if (a == null || a.isFinishing() || a.isDestroyed()) return false;
        a.finish();
        return true;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String page = getIntent().getStringExtra(EXTRA_PAGE);
        // Started by the phone's Controls button: whatever is showing answers it.
        if (page == null && (ControlCenterShortcut.toggleInLauncher() || ControlCenterOverlay.toggleShowing())) { finish(); return; }
        showing = new WeakReference<>(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        getWindow().setDimAmount(0f);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        FrameLayout root = new FrameLayout(this); setContentView(root);
        sheet = new ControlCenterSheet(this, root, new ControlCenterSheet.Window() {
            public void start(Intent intent) { startActivity(intent); }
            public void close() { finish(); }
        });
        sheet.show(page);
        // It takes the overlay's place once it is drawn, not before.
        if (page != null) android.view.Choreographer.getInstance().postFrameCallback(
                t -> root.postDelayed(ControlCenterOverlay::closeShowing, 50));
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (sheet.isCapturingShortcut()) return sheet.key(event) || super.dispatchKeyEvent(event);
        if (shortcut.dispatch(this, event, this::finish)) return true;
        return sheet.key(event) || super.dispatchKeyEvent(event);
    }
    @Override public void onBackPressed() {
        if (sheet == null || !sheet.back()) super.onBackPressed();
    }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); finish(); }
    @Override protected void onResume() { super.onResume(); if (sheet != null) sheet.resume(); }
    @Override protected void onPause() { if (sheet != null) sheet.pause(); super.onPause(); }
    @Override protected void onStop() { super.onStop(); if(!isChangingConfigurations())finish(); }
    @Override protected void onDestroy() { if (sheet != null) sheet.release(); super.onDestroy(); }
}
