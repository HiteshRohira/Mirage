package tv.glass.launcher;

import static org.junit.Assert.*;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import android.content.Context;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class SettingsKeyTest {
    @Test public void keyFilterLeavesNavigationAndMediaAloneAndConsumesHolds() {
        Context context=getInstrumentation().getTargetContext();
        ControlCenterShortcut.reset(context);
        ControlCenterShortcut.Matcher matcher=new ControlCenterShortcut.Matcher();
        int[] opens={0};
        Runnable open=()->opens[0]++;
        for(int code:new int[]{KeyEvent.KEYCODE_HOME,KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_VOLUME_UP,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_MENU}) {
            assertFalse(matcher.dispatch(context,new KeyEvent(KeyEvent.ACTION_DOWN,code),open));
        }
        for(int code:new int[]{4077,KeyEvent.KEYCODE_SETTINGS}) {
            assertTrue(matcher.dispatch(context,new KeyEvent(0,0,KeyEvent.ACTION_DOWN,code,0),open));
            assertTrue(matcher.dispatch(context,new KeyEvent(0,500,KeyEvent.ACTION_DOWN,code,1),open));
            assertTrue(matcher.dispatch(context,new KeyEvent(0,700,KeyEvent.ACTION_UP,code,0),open));
        }
        assertEquals(2,opens[0]);
    }
    @Test public void customBindingMatchesOnlyItsGestureAndResetRestoresDefaults() {
        Context context=getInstrumentation().getTargetContext();
        ControlCenterShortcut.Matcher matcher=new ControlCenterShortcut.Matcher();
        int code=KeyEvent.KEYCODE_INFO;
        long timeout=ViewConfiguration.getLongPressTimeout();
        int[] opens={0};
        Runnable open=()->opens[0]++;
        try {
            ControlCenterShortcut.save(context,code,true);
            assertFalse(matcher.dispatch(context,new KeyEvent(KeyEvent.ACTION_DOWN,4077),open));
            assertFalse(matcher.dispatch(context,new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_SETTINGS),open));
            assertTrue(matcher.dispatch(context,event(10,10,KeyEvent.ACTION_DOWN,code,0,0),open));
            assertTrue(matcher.dispatch(context,event(10,11,KeyEvent.ACTION_UP,code,0,0),open));
            assertEquals(0,opens[0]);
            assertTrue(matcher.dispatch(context,event(20,20,KeyEvent.ACTION_DOWN,code,0,0),open));
            assertTrue(matcher.dispatch(context,event(20,21,KeyEvent.ACTION_DOWN,code,1,KeyEvent.FLAG_LONG_PRESS),open));
            assertTrue(matcher.dispatch(context,event(20,22,KeyEvent.ACTION_UP,code,0,0),open));
            assertEquals(1,opens[0]);
            assertTrue(matcher.dispatch(context,event(30,30,KeyEvent.ACTION_DOWN,code,0,0),open));
            assertTrue(matcher.dispatch(context,event(30,30+timeout,KeyEvent.ACTION_UP,code,0,KeyEvent.FLAG_CANCELED),open));
            assertEquals(1,opens[0]);

            ControlCenterShortcut.save(context,code,false);
            assertTrue(matcher.dispatch(context,event(40,40,KeyEvent.ACTION_DOWN,code,0,0),open));
            assertTrue(matcher.dispatch(context,event(40,40+timeout,KeyEvent.ACTION_UP,code,0,0),open));
            assertEquals(1,opens[0]);
            assertTrue(matcher.dispatch(context,event(50,50,KeyEvent.ACTION_DOWN,code,0,0),open));
            assertTrue(matcher.dispatch(context,event(50,51,KeyEvent.ACTION_UP,code,0,0),open));
            assertEquals(2,opens[0]);
        } finally {
            ControlCenterShortcut.reset(context);
        }
        assertFalse(matcher.dispatch(context,new KeyEvent(KeyEvent.ACTION_DOWN,code),open));
        assertTrue(matcher.dispatch(context,new KeyEvent(KeyEvent.ACTION_DOWN,4077),open));
        assertTrue(matcher.dispatch(context,new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_SETTINGS),open));
        assertEquals(4,opens[0]);
    }
    @Test public void shortcutPageCapturesVendorCodeAndSupportsCancelAndReset() {
        Context context=getInstrumentation().getTargetContext();
        ControlCenterShortcut.reset(context);
        getInstrumentation().setInTouchMode(false);
        try(ActivityScenario<ControlCenterActivity> scenario=ActivityScenario.launch(ControlCenterActivity.class)) {
            SystemClock.sleep(400);
            scenario.onActivity(a->panel(a.getWindow().getDecorView()).findViewWithTag("launcher-settings").performClick());
            SystemClock.sleep(400);
            scenario.onActivity(a->{
                ControlCenterPanel p=panel(a.getWindow().getDecorView());
                p.findViewWithTag("shortcut").performClick();
                View tap=p.findViewWithTag("shortcut-tap");
                View hold=p.findViewWithTag("shortcut-hold");
                ControlCenterShortcut.Matcher matcher = new ControlCenterShortcut.Matcher();
                int[] opens = {0};
                Runnable open = () -> opens[0]++;
                tap.performClick();
                press(a,KeyEvent.KEYCODE_DPAD_CENTER);
                assertTrue(p.isCapturingShortcut());
                press(a,KeyEvent.KEYCODE_BACK);
                assertFalse(p.isCapturingShortcut());
                assertTrue(p.isDetailVisible("shortcut"));
                assertTrue(matcher.dispatch(a,event(20,20,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_SETTINGS,0,0),open));

                hold.performClick();
                a.dispatchKeyEvent(event(100,100,KeyEvent.ACTION_DOWN,4077,0,0));
                a.dispatchKeyEvent(event(100,105,KeyEvent.ACTION_UP,4077,0,0));
                assertFalse(matcher.dispatch(a,event(50,50,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_SETTINGS,0,0),open));
                assertTrue(matcher.dispatch(a,event(60,60,KeyEvent.ACTION_DOWN,4077,0,0),open));
                assertTrue(matcher.dispatch(a,event(60,60+ViewConfiguration.getLongPressTimeout(),KeyEvent.ACTION_UP,4077,0,0),open));
                assertEquals(2, opens[0]);
                assertFalse(a.isFinishing());
                tap.performClick();
                a.dispatchKeyEvent(event(1000,1000,KeyEvent.ACTION_DOWN,4077,0,0));
                a.dispatchKeyEvent(event(1000,1000+ViewConfiguration.getLongPressTimeout(),KeyEvent.ACTION_UP,4077,0,0));
                assertTrue(matcher.dispatch(a,event(2000,2000,KeyEvent.ACTION_DOWN,4077,0,0),open));
                assertTrue(matcher.dispatch(a,event(2000,2005,KeyEvent.ACTION_UP,4077,0,0),open));
                assertEquals(3, opens[0]);
                p.findViewWithTag("shortcut-reset").performClick();
                assertTrue(matcher.dispatch(a,event(150,150,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_SETTINGS,0,0),open));
                assertEquals(4, opens[0]);
                press(a,KeyEvent.KEYCODE_BACK);
                assertTrue(p.isDetailVisible("launcher-settings"));
                assertEquals("shortcut", a.getCurrentFocus().getTag());
            });
        } finally {
            ControlCenterShortcut.reset(context);
        }
    }
    @Test public void launcherTriggerTogglesEmbeddedPanel() {
        ControlCenterShortcut.reset(getInstrumentation().getTargetContext());
        try (ActivityScenario<LauncherActivity> scenario=ActivityScenario.launch(LauncherActivity.class)) {
            scenario.onActivity(a -> {
                ControlCenterPanel panel = panel(a.getWindow().getDecorView());
                assertNotNull(panel);
                assertFalse(panel.isVisible());
                a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SETTINGS));
                a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SETTINGS));
                assertTrue(panel.isVisible());
                a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SETTINGS));
                a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SETTINGS));
                assertFalse(panel.isVisible());
            });
        }
    }
    @Test public void standaloneAppearanceReturnsToLauncherSettings() {
        android.app.Instrumentation inst = getInstrumentation();
        android.content.Intent intent = new android.content.Intent(inst.getTargetContext(), ControlCenterActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        ControlCenterActivity standalone = (ControlCenterActivity) inst.startActivitySync(intent);
        try {
            ControlCenterPanel controls = panel(standalone.getWindow().getDecorView());
            inst.runOnMainSync(() -> assertTrue(controls.findViewWithTag("launcher-settings").performClick()));
            awaitOnMain(() -> controls.isDetailVisible("launcher-settings") && !controls.isTransitioning());
            inst.runOnMainSync(() -> assertTrue(controls.findViewWithTag("appearance").performClick()));
            java.util.concurrent.atomic.AtomicReference<LauncherActivity> readyHome = new java.util.concurrent.atomic.AtomicReference<>();
            awaitOnMain(() -> {
                for (android.app.Activity activity : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
                        .getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                    if (activity instanceof LauncherActivity) {
                        ControlCenterPanel panel = panel(activity.getWindow().getDecorView());
                        if (panel != null && panel.isDetailVisible("appearance") && !panel.isTransitioning()) {
                            readyHome.set((LauncherActivity) activity);
                            return true;
                        }
                    }
                }
                return false;
            });
            inst.runOnMainSync(() -> {
                LauncherActivity home = readyHome.get();
                try {
                    ControlCenterPanel panel = panel(home.getWindow().getDecorView());
                    home.onBackPressed();
                    assertTrue(panel.isDetailVisible("launcher-settings"));
                    assertEquals("appearance", home.getCurrentFocus().getTag());
                } finally {
                    home.finish();
                }
            });
        } finally {
            inst.runOnMainSync(standalone::finish);
        }
    }
    private static void awaitOnMain(java.util.function.BooleanSupplier condition) {
        java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
        long deadline = SystemClock.uptimeMillis() + 8000;
        do {
            getInstrumentation().runOnMainSync(() -> ready.set(condition.getAsBoolean()));
            if (ready.get()) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Timed out waiting for the Appearance handoff");
    }
    @Test public void overlayContainsFocusAndBackFinishes() {
        getInstrumentation().setInTouchMode(false);
        try(ActivityScenario<ControlCenterActivity> scenario=ActivityScenario.launch(ControlCenterActivity.class)) {
            SystemClock.sleep(600);
            scenario.onActivity(a->{
                ControlCenterPanel p=panel(a.getWindow().getDecorView());assertNotNull(p);assertTrue(p.isVisible());
                for(int key:new int[]{19,20,21,22})for(int i=0;i<10;i++)press(a,key);
                View focus=a.getCurrentFocus();assertNotNull(focus);
                View cur=focus;while(cur!=p && cur.getParent() instanceof View)cur=(View)cur.getParent();assertSame(p,cur);
                press(a,KeyEvent.KEYCODE_BACK);assertTrue(a.isFinishing());
            });
        }
    }
    @Test public void bluetoothBackReturnsToControlsWithoutFinishing() {
        getInstrumentation().setInTouchMode(false);
        try(ActivityScenario<ControlCenterActivity> scenario=ActivityScenario.launch(ControlCenterActivity.class)) {
            SystemClock.sleep(600);
            scenario.onActivity(a->{press(a,KeyEvent.KEYCODE_DPAD_RIGHT);press(a,KeyEvent.KEYCODE_DPAD_CENTER);});
            SystemClock.sleep(400);
            scenario.onActivity(a->{assertFalse(panel(a.getWindow().getDecorView()).isVisible());press(a,KeyEvent.KEYCODE_BACK);});
            SystemClock.sleep(400);
            scenario.onActivity(a->{assertTrue(panel(a.getWindow().getDecorView()).isVisible());assertFalse(a.isFinishing());});
        }
    }
    @Test public void enabledServiceMetadataAndCustomShortcutRestoreExistingTask() throws Exception {
        android.app.Instrumentation inst=getInstrumentation();
        android.app.UiAutomation automation=inst.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        android.content.Context context=inst.getTargetContext();
        String previous=android.provider.Settings.Secure.getString(context.getContentResolver(),"enabled_accessibility_services");
        String enabled=android.provider.Settings.Secure.getString(context.getContentResolver(),"accessibility_enabled");
        String component=context.getPackageName()+"/tv.glass.launcher.SettingsKeyService";
        try(ActivityScenario<LauncherActivity> home=ActivityScenario.launch(LauncherActivity.class)) {
            shell(automation,"settings put secure enabled_accessibility_services "+component);
            shell(automation,"settings put secure accessibility_enabled 1");
            long deadline=SystemClock.uptimeMillis()+8000;
            boolean ready=false;
            while(SystemClock.uptimeMillis()<deadline) {
                android.view.accessibility.AccessibilityManager am=context.getSystemService(android.view.accessibility.AccessibilityManager.class);
                for(android.accessibilityservice.AccessibilityServiceInfo info:am.getEnabledAccessibilityServiceList(-1))
                    if(info.getResolveInfo().serviceInfo.name.equals(SettingsKeyService.class.getName())) {
                        assertTrue((info.getCapabilities()&android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS)!=0);
                        assertEquals(0,info.getCapabilities()&android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT);
                        ready=true;
                    }
                if(ready)break;SystemClock.sleep(100);
            }
            assertTrue("Settings-key service connected: "+shell(automation,"dumpsys accessibility"),ready);
            // Android's injected shell keys bypass InputReader's accessibility filter.
            // Exercise the connected service's callback contract with a real app context;
            // the physical TCL event must still be checked on the actual remote.
            class AttachedService extends SettingsKeyService {
                AttachedService() { attachBaseContext(context); }
            }
            home.onActivity(a -> {
                assertTrue("Mirage Home is focused", a.hasWindowFocus());
                AttachedService service = new AttachedService();
                ControlCenterShortcut.save(context, KeyEvent.KEYCODE_PROG_RED, false);
                KeyEvent down = event(80, 80, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PROG_RED, 0, 0);
                KeyEvent up = event(80, 85, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_PROG_RED, 0, 0);
                assertFalse(service.onKeyEvent(down));
                assertFalse(service.onKeyEvent(up));
                assertTrue(a.dispatchKeyEvent(down));
                assertTrue(a.dispatchKeyEvent(up));
                ControlCenterPanel embedded = panel(a.getWindow().getDecorView());
                assertTrue(embedded.isVisible());
                a.onBackPressed();
                assertFalse(embedded.isVisible());
            });
            awaitTrue("Control Center is ready over other apps",ControlCenterOverlay::isReady);
            inst.runOnMainSync(()->{
                AttachedService service=new AttachedService();
                // Model the service callback when another app owns focus.
                ControlCenterShortcut.setLauncherWindow(null);
                assertFalse(service.onKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,4077)));
                assertTrue(service.onKeyEvent(event(100,100,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_PROG_RED,0,0)));
                assertTrue(service.onKeyEvent(event(100,105,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_PROG_RED,0,0)));
            });
            awaitTrue("Custom shortcut callback opened the overlay",()->ControlCenterOverlay.focused()!=null);
            inst.runOnMainSync(()->assertTrue(ControlCenterShortcut.press(KeyEvent.KEYCODE_BACK)));
            awaitTrue("Back closed it",()->ControlCenterOverlay.focused()==null);
            // Closing must leave it as ready as before, on its first page.
            for(NavigationMotion.Level level:NavigationMotion.Level.values()) {
                SystemClock.sleep(400);
                View[] sheet={null};
                inst.runOnMainSync(()->{
                    NavigationMotion.setForTest(level);
                    ControlCenterOverlay.motionChanged();
                    ControlCenterOverlay.toggle();
                });
                awaitTrue("It opens again, "+level,()->ControlCenterOverlay.focused()!=null);
                awaitTrue("It is all there, "+level,()->{
                    sheet[0]=(View)panel(ControlCenterOverlay.focused()).findViewWithTag("network").getParent().getParent().getParent();
                    return sheet[0].getAlpha()==1f && sheet[0].getTranslationX()==0f
                            && panel(ControlCenterOverlay.focused()).getBackground().getAlpha()==AmbientBackgroundView.SCRIM;
                });
                inst.runOnMainSync(()->assertTrue(ControlCenterOverlay.toggleShowing()));
                SystemClock.sleep(200);
                assertEquals("Waits as the first picture of the next entrance, "+level,
                        level==NavigationMotion.Level.INSTANT?1f:0f,sheet[0].getAlpha(),0f);
            }
            SystemClock.sleep(400);
            home.onActivity(a->assertTrue("Original task regained focus",a.hasWindowFocus()));
        } finally {
            NavigationMotion.setForTest(NavigationMotion.Level.SMOOTH);
            ControlCenterShortcut.reset(context);
            shell(automation,previous==null?"settings delete secure enabled_accessibility_services":"settings put secure enabled_accessibility_services "+previous);
            shell(automation,enabled==null?"settings delete secure accessibility_enabled":"settings put secure accessibility_enabled "+enabled);
        }
    }
    private static void awaitTrue(String what,java.util.concurrent.Callable<Boolean> now)throws Exception {
        long deadline=SystemClock.uptimeMillis()+8000;
        boolean[] is={false};
        while(!is[0] && SystemClock.uptimeMillis()<deadline) {
            getInstrumentation().runOnMainSync(()->{try{is[0]=now.call();}catch(Exception e){throw new RuntimeException(e);}});
            if(!is[0])SystemClock.sleep(50);
        }
        assertTrue(what,is[0]);
    }
    /** Closed, the sheet stays drawn beside the screen; nothing may reach it there. */
    @Test public void closedSheet_isOutOfReach()throws Exception {
        try(ActivityScenario<LauncherActivity> home=ActivityScenario.launch(LauncherActivity.class)) {
            awaitSheet(home,null,false);
            for(int i=0;i<3;i++) {
                home.onActivity(a->a.toggleControlCenterFromOutside());
                home.onActivity(a->{
                    ControlCenterPanel p=panel(a.getWindow().getDecorView());
                    assertTrue(p.isVisible());
                    assertNotNull("a tile has the focus",p.findFocus());
                    assertEquals(0f,p.getTranslationX(),0f);
                    a.toggleControlCenterFromOutside();
                    assertFalse(p.isVisible());
                    assertNull("no focus is left in it",p.findFocus());
                    assertTrue("off the screen",p.getTranslationX()>=a.getWindow().getDecorView().getWidth());
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,p.getImportantForAccessibility());
                    assertTrue("nothing in it can be reached",p.getFocusables(View.FOCUS_DOWN).isEmpty());
                });
            }
        }
    }
    /** What the phone remote's Controls button runs on the TV. */
    @Test public void phoneRemoteCommand_togglesTheLaunchersOwnSheet()throws Exception {
        android.app.Instrumentation inst=getInstrumentation();
        String name=new android.content.ComponentName(inst.getTargetContext(),ControlCenterActivity.class).flattenToString();
        try(ActivityScenario<LauncherActivity> home=ActivityScenario.launch(LauncherActivity.class)) {
            awaitSheet(home,null,false);
            for(boolean open:new boolean[]{true,false}) awaitSheet(home,"am start -n "+name+" -f 0x30000000",open);
        }
    }
    /** Opening the sheet from the phone pauses Home for a moment; All apps must survive it. */
    @Test public void phoneRemoteCommand_keepsAllAppsOpenUnderTheSheet()throws Exception {
        String name=new android.content.ComponentName(getInstrumentation().getTargetContext(),ControlCenterActivity.class).flattenToString();
        try(ActivityScenario<LauncherActivity> home=ActivityScenario.launch(LauncherActivity.class)) {
            awaitSheet(home,null,false);
            long deadline=SystemClock.uptimeMillis()+8000;
            boolean[] shown={false};
            while(!shown[0]&&SystemClock.uptimeMillis()<deadline) {
                home.onActivity(a->{
                    if(allApps(a).getVisibility()!=View.VISIBLE)call(a,"openDrawer");
                    shown[0]=allApps(a).getVisibility()==View.VISIBLE && allApps(a).getAlpha()==1f;
                });
                SystemClock.sleep(100);
            }
            assertTrue("All apps opened",shown[0]);
            for(boolean open:new boolean[]{true,false}) {
                awaitSheet(home,"am start -n "+name+" -f 0x30000000",open);
                SystemClock.sleep(300);
                home.onActivity(a->{
                    assertEquals("All apps stays open",View.VISIBLE,allApps(a).getVisibility());
                    ViewGroup owner=open?panel(a.getWindow().getDecorView()):allApps(a);
                    assertNotNull("focus is on "+(open?"the sheet":"All apps"),owner.findFocus());
                });
            }
        }
    }
    @Test public void unusedToggleExpires() {
        try(ActivityScenario<LauncherActivity> home=ActivityScenario.launch(LauncherActivity.class)) {
            awaitFocus(home);
            home.onActivity(a->{
                assertTrue(ControlCenterShortcut.toggleInLauncher());
                assertTrue(ControlCenterShortcut.takeLauncherToggle());
                assertFalse("used once",ControlCenterShortcut.takeLauncherToggle());
                assertTrue(ControlCenterShortcut.toggleInLauncher());
            });
            SystemClock.sleep(ControlCenterShortcut.TOGGLE_MS+100);
            assertFalse("expired",ControlCenterShortcut.takeLauncherToggle());
        }
    }
    private static void awaitFocus(ActivityScenario<LauncherActivity> home) {
        boolean[] ready={false};
        long deadline=SystemClock.uptimeMillis()+8000;
        while(!ready[0]&&SystemClock.uptimeMillis()<deadline) {SystemClock.sleep(100);home.onActivity(a->ready[0]=a.hasWindowFocus());}
        assertTrue("Home has focus",ready[0]);
    }
    private static ViewGroup allApps(LauncherActivity a) {
        try{java.lang.reflect.Field f=LauncherActivity.class.getDeclaredField("drawer");f.setAccessible(true);return (ViewGroup)f.get(a);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void call(LauncherActivity a,String name) {
        try{java.lang.reflect.Method m=LauncherActivity.class.getDeclaredMethod(name);m.setAccessible(true);m.invoke(a);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void awaitSheet(ActivityScenario<LauncherActivity> home,String command,boolean open)throws Exception {
        if(command!=null)assertFalse(shell(getInstrumentation().getUiAutomation(),command).contains("Error"));
        boolean[] ready={false};
        long deadline=SystemClock.uptimeMillis()+8000;
        while(!ready[0]&&SystemClock.uptimeMillis()<deadline) {
            SystemClock.sleep(200);
            home.onActivity(a->{ControlCenterPanel p=panel(a.getWindow().getDecorView());ready[0]=a.hasWindowFocus()&&p!=null&&p.isVisible()==open;});
        }
        assertTrue("sheet open: "+open,ready[0]);
    }
    private static String shell(android.app.UiAutomation automation,String command)throws Exception {
        try(android.os.ParcelFileDescriptor fd=automation.executeShellCommand(command);java.io.FileInputStream stream=new java.io.FileInputStream(fd.getFileDescriptor())) { java.io.ByteArrayOutputStream output=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int count;while((count=stream.read(buffer))!=-1)output.write(buffer,0,count);return output.toString("UTF-8"); }
    }
    private static KeyEvent event(long down,long time,int action,int code,int repeat,int flags) {
        return new KeyEvent(down,time,action,code,repeat,0,0,0,flags);
    }
    private static void press(ControlCenterActivity a,int key){a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,key));a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key));}
    private static ControlCenterPanel panel(View v){if(v instanceof ControlCenterPanel)return (ControlCenterPanel)v;if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){ControlCenterPanel p=panel(((ViewGroup)v).getChildAt(i));if(p!=null)return p;}return null;}
}
