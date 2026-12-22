package tv.glass.launcher;

import android.app.*;
import android.content.*;
import android.media.tv.TvInputManager;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** In-sheet device pages. Only explicit user actions change system state. */
final class SystemControlPages {
    interface WifiBackend { JSONObject request(JSONObject request)throws Exception; }
    private final Activity activity;
    private final WifiBackend wifi;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private ExecutorService worker;
    private volatile int generation;
    private Future<?> pending;
    private LinearLayout page;
    private JSONObject snapshot;
    private Runnable fallback;
    private EditText password;
    private boolean joinForm;
    private boolean busy;
    /** One-line page status, shown under the sheet title. */
    private java.util.function.Consumer<String> status=text->{};
    SystemControlPages(Activity activity){this(activity,request->WifiControlClient.request(activity,request));}
    SystemControlPages(Activity activity,WifiBackend wifi){this.activity=activity;this.wifi=wifi;}
    void onStatus(java.util.function.Consumer<String> listener){status=listener;}
    View wifi(Runnable fallback) {
        cancel();this.fallback=fallback;page=column();
        if(activity.getSharedPreferences("phone_remote_native",0).getBoolean("local_authorized",false))run("read",new JSONObject());
        else {info(R.drawable.ic_feather_wifi,"Set up Wi-Fi control","You only do this once. Android will ask you to allow it on this TV.");action("enable",R.drawable.ic_feather_sliders,"Set up now",null,()->run("read",new JSONObject()));nativeWifi();}
        return page;
    }
    View inputs(Runnable fallback,Runnable close) {
        cancel();page=column();info(R.drawable.ic_feather_input,"Looking for inputs…",null);final int token=generation;
        executor().execute(()->{
            List<AppInfo> inputs=TvInputs.enumerate(activity);Map<String,String> states=new HashMap<>();
            TvInputManager manager=activity.getSystemService(TvInputManager.class);
            for(AppInfo input:inputs)try{states.put(input.tvInputId,manager!=null&&manager.getInputState(input.tvInputId)==TvInputManager.INPUT_STATE_DISCONNECTED?"Cable disconnected":"Available");}catch(RuntimeException ignored){states.put(input.tvInputId,"Status unavailable");}
            handler.post(()->{if(token!=generation)return;boolean focus=clear();
                if(inputs.isEmpty())info(R.drawable.ic_feather_input,"No inputs on this device","TVs with HDMI or AV ports list them here.");
                for(AppInfo input:inputs)action(input.tvInputId,R.drawable.ic_feather_input,input.label,states.get(input.tvInputId),()->{if(TvInputs.launch(activity,input.tvInputId,null))close.run();else toast("This input could not be opened");});
                action("input-settings",R.drawable.ic_feather_settings,"More input settings",null,SheetUi.chevron(activity),fallback);settle(focus,null);
            });
        });return page;
    }
    boolean back(){if(joinForm){clearPassword();joinForm=false;boolean focus=clear();render();settle(focus,null);return true;}return false;}
    void cancel(){generation++;if(pending!=null){pending.cancel(true);pending=null;}handler.removeCallbacksAndMessages(null);clearPassword();joinForm=false;busy=false;snapshot=null;page=null;}
    void close(){cancel();if(worker!=null){worker.shutdownNow();worker=null;}}
    private ExecutorService executor(){if(worker==null)worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"device-sheet");t.setDaemon(true);return t;});return worker;}
    private void clearPassword(){if(password!=null){
        android.view.inputmethod.InputMethodManager input=activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if(input!=null && password.getWindowToken()!=null)input.hideSoftInputFromWindow(password.getWindowToken(),0);
        password.setText("");password=null;
    }}
    private void run(String op,JSONObject request) {
        if(busy || page==null)return;busy=true;clearPassword();joinForm=false;final int token=generation;
        String keep=page.findFocus()!=null && page.findFocus().getTag() instanceof String?(String)page.findFocus().getTag():null;
        clear();
        if("read".equals(op))info(R.drawable.ic_feather_wifi,"Checking Wi-Fi…",null);
        else if("scan".equals(op))info(R.drawable.ic_feather_wifi,"Looking for networks…",null);
        else info(R.drawable.ic_feather_wifi,"Updating Wi-Fi…","This can take a few seconds.");
        try{request.put("op",op);}catch(JSONException ignored){}
        // Android may be waiting for its debugging prompt: say so, and offer a way on.
        final Runnable slow=()->{
            if(token!=generation||!busy)return;
            boolean waiting=page.isFocused();
            page.removeAllViews();
            info(R.drawable.ic_feather_wifi,"Still checking Wi-Fi…","If Android asks to allow debugging, choose Allow.");nativeWifi();
            settle(waiting,null);
        };
        if("read".equals(op))handler.postDelayed(slow,4000);
        pending=executor().submit(()->{
            if(token!=generation)return;
            JSONObject result=null;try{result=wifi.request(request);}catch(Exception ignored){}
            final JSONObject answer=result;
            handler.post(()->{handler.removeCallbacks(slow);if(token!=generation)return;busy=false;boolean focus=clear();
                if(answer==null){info(R.drawable.ic_feather_warning,"Can’t control Wi-Fi yet","Turn on network debugging in Developer options, then approve Android’s prompt on this TV.");action("retry",R.drawable.ic_feather_refresh,"Try again",null,()->run("read",new JSONObject()));nativeWifi();settle(focus,null);return;}
                snapshot=answer;activity.getSharedPreferences("phone_remote_native",0).edit().putBoolean("local_authorized",true).apply();render();
                if("join".equals(op)||"saved".equals(op))toast("Connection requested. Refresh to check its status.");
                if(!"read".equals(op)){final int scanToken=generation;handler.postDelayed(()->{if(scanToken==generation)run("read",new JSONObject());},2000);}
                settle(focus,keep);
            });
        });
    }
    private void render() {
        if(page==null||snapshot==null)return;
        boolean enabled=snapshot.optBoolean("enabled");int current=snapshot.optInt("currentId",-1);
        String ssid=unquote(snapshot.optString("ssid"));
        String summary=!enabled?"Off":current>=0?"Connected to "+ssid+" · "+snapshot.optInt("linkMbps")+" Mbps":"Not connected";
        status.accept(summary);
        SheetUi.add(page,SheetUi.toggleRow(activity,"toggle",R.drawable.ic_feather_wifi,"Wi-Fi",enabled?"On":"Off",enabled,()->{
            if(enabled)new AlertDialog.Builder(activity).setTitle("Turn Wi-Fi off?").setMessage("Casting and network playback will disconnect.").setNegativeButton("Keep on",null).setPositiveButton("Turn off",(d,w)->run("enabled",json("enabled",false))).show();
            else run("enabled",json("enabled",true));
        }));
        if(enabled) {
            JSONArray saved=snapshot.optJSONArray("saved");Set<String> savedNames=new HashSet<>();
            if(saved!=null && saved.length()>0)section("Saved networks");
            if(saved!=null)for(int i=0;i<Math.min(saved.length(),64);i++){
                JSONObject network=saved.optJSONObject(i);if(network==null)continue;String name=network.optString("ssid");int id=network.optInt("id",-1);if(id<0)continue;savedNames.add(name);
                action("saved-"+id,R.drawable.ic_feather_wifi,name,id==current?"Connected":"Saved",()->{if(id!=current)run("saved",json("id",id));});
            }
            section("Nearby networks");
            LinkedHashMap<String,JSONObject> strongest=new LinkedHashMap<>();JSONArray scans=snapshot.optJSONArray("networks");
            if(scans!=null)for(int i=0;i<scans.length();i++){JSONObject n=scans.optJSONObject(i);if(n==null)continue;String name=n.optString("ssid");if(name.isEmpty()||savedNames.contains(name))continue;JSONObject old=strongest.get(name);if(old==null||old.optInt("rssi")<n.optInt("rssi"))strongest.put(name,n);}
            List<JSONObject> networks=new ArrayList<>(strongest.values());networks.sort((a,b)->Integer.compare(b.optInt("rssi"),a.optInt("rssi")));
            if(networks.isEmpty())info(R.drawable.ic_feather_wifi,"No other networks found","Scan again to update the list.");
            for(JSONObject network:networks.subList(0,Math.min(24,networks.size()))){
                String name=network.optString("ssid"),security=security(network.optString("capabilities"));
                long age=Math.max(0,(SystemClock.elapsedRealtime()*1000-network.optLong("seenMicros"))/1000000);
                action("scan-"+name,R.drawable.ic_feather_wifi,name,("open".equals(security)?"Open, no password":"unsupported".equals(security)?"Join from TV settings":"Password needed")+(age<90?"":" · seen "+age/60+" min ago"),()->join(network,security));
            }
            action("scan",R.drawable.ic_feather_refresh,"Scan for networks",null,()->run("scan",new JSONObject()));
        }
        action("refresh",R.drawable.ic_feather_refresh,"Refresh status",null,()->run("read",new JSONObject()));nativeWifi();
    }
    private void join(JSONObject network,String security) {
        if("unsupported".equals(security)){toast("This network needs the TV’s advanced Wi-Fi settings");return;}
        boolean focus=clear();joinForm=true;String ssid=network.optString("ssid");
        info(R.drawable.ic_feather_wifi,ssid,"open".equals(security)?"This network has no password, so others nearby can see what you send.":"Enter the password. Mirage passes it to Android and doesn’t keep it.");
        password=new EditText(activity);password.setSingleLine(true);password.setSaveEnabled(false);password.setHint("Password");password.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setTypeface(NativeTheme.regular());password.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,NativeTheme.textPx(activity,NativeTheme.ROW));
        password.setMinimumHeight(px(SheetUi.ROW_H));password.setPadding(px(SheetUi.PLATE_PAD),px(9),px(SheetUi.PLATE_PAD),px(9));
        View.OnFocusChangeListener field=(v,f)->{SheetUi.select(v,f);((EditText)v).setHintTextColor(f?NativeTheme.ON_SELECTED_DIM:NativeTheme.TEXT_DIM);};
        password.setBackground(null);password.setOnFocusChangeListener(field);field.onFocusChange(password,false);
        if(!"open".equals(security))SheetUi.add(page,password);
        action("connect",R.drawable.ic_feather_wifi,"Connect",null,()->{
            String secret=password.getText().toString();if(!"open".equals(security)&&(secret.length()<8||secret.length()>63)){toast("Enter a password of 8–63 characters");return;}
            JSONObject request=json("ssid",ssid);try{request.put("security",security).put("password",secret);}catch(JSONException ignored){}run("join",request);
        });
        action("cancel",0,"Back to networks",null,()->back());settle(focus,null);
    }
    static String security(String flags){String f=flags.toUpperCase(Locale.ROOT);if(f.contains("EAP")||f.contains("WEP")||f.contains("OWE")||f.contains("WAPI")||f.contains("DPP"))return "unsupported";if(f.contains("PSK"))return "wpa2";if(f.contains("SAE"))return Build.VERSION.SDK_INT>=30?"wpa3":"unsupported";if(f.contains("WPA")||f.contains("RSN")||f.contains("WAPI")||f.contains("DPP")||!f.contains("ESS"))return "unsupported";return "open";}
    private void nativeWifi(){action("wifi-settings",R.drawable.ic_feather_settings,"More Wi-Fi settings",null,SheetUi.chevron(activity),fallback);}
    private static JSONObject json(String key,Object value){JSONObject o=new JSONObject();try{o.put(key,value);}catch(JSONException ignored){}return o;}
    private LinearLayout column(){LinearLayout v=new LinearLayout(activity);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private void info(int icon,String title,String caption){SheetUi.add(page,SheetUi.info(activity,icon,title,caption));}
    private void section(String title){SheetUi.add(page,SheetUi.section(activity,title));}
    private void action(String tag,int icon,String title,String caption,Runnable click){action(tag,icon,title,caption,null,click);}
    private void action(String tag,int icon,String title,String caption,View trailing,Runnable click){SheetUi.add(page,SheetUi.row(activity,tag,icon,title,caption,trailing,click));}
    /** Empty the page, parking focus on it if it was inside. Returns whether the
     *  new rows should take focus: not when the user has moved up to Back. */
    private boolean clear(){
        boolean inside=page.hasFocus();
        if(inside)SheetUi.holdFocus(page);
        page.removeAllViews();
        View elsewhere=page.getRootView().findFocus();
        return inside || elsewhere==null || !"detail-back".equals(elsewhere.getTag());
    }
    /** Hand focus to the row tagged {@code keep}, or the first one. */
    private void settle(boolean focus,String keep){
        View target=keep==null?null:page.findViewWithTag(keep);
        for(int i=0;target==null && i<page.getChildCount();i++)if(page.getChildAt(i).isFocusable())target=page.getChildAt(i);
        if(focus && target!=null)target.requestFocus();
        SheetUi.releaseFocus(page);
    }
    private int px(float dp){return NativeTheme.px(activity,dp);}
    private void toast(String text){Toast.makeText(activity,text,Toast.LENGTH_SHORT).show();}
    private static String unquote(String text){return text.startsWith("\"")&&text.endsWith("\"")&&text.length()>1?text.substring(1,text.length()-1):text;}
}
