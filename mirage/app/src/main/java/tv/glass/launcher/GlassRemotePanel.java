package tv.glass.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Enumeration;

/** Phone setup remains inside the same Control Center surface. */
final class GlassRemotePanel {
    /** How long "Forget paired phones" waits for the confirming press. */
    private static final long CONFIRM_MS=5000;
    private static final java.util.concurrent.ThreadPoolExecutor worker =
            new java.util.concurrent.ThreadPoolExecutor(1,1,0,java.util.concurrent.TimeUnit.MILLISECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<>(4),r->{Thread t=new Thread(r,"mirage-remote-panel");t.setDaemon(true);return t;},
                    new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private static final java.util.Map<LinearLayout,Long> generations=new java.util.WeakHashMap<>();

    /** White QR card and the quiet zone inside it, in px() units. The zone is
     *  over four modules wide at every size the pairing URL can need. */
    private static final int QR_CARD=212, QR_QUIET=22;

    static LinearLayout create(Context context){
        LinearLayout content=new LinearLayout(context);content.setOrientation(LinearLayout.VERTICAL);
        fill(content,null,false);
        // A phone that pairs replaces the code: show the new QR and code without
        // having to reopen the page.
        final long[] seen={-1};
        final java.util.concurrent.atomic.AtomicBoolean checking=new java.util.concurrent.atomic.AtomicBoolean();
        Runnable watch=new Runnable(){@Override public void run(){
            if(!content.isAttachedToWindow())return;
            if(checking.compareAndSet(false,true))worker.execute(()->{
                long version=GlassRemoteAccess.version(context);
                content.post(()->{
                    checking.set(false);
                    if(!content.isAttachedToWindow())return;
                    if(!java.util.Objects.equals(content.getTag(),version)){seen[0]=version;View f=content.findFocus();fill(content,f!=null&&f.getTag()!=null?f.getTag().toString():null,false);}
                });
            });
            content.postDelayed(this,1500);
        }};
        content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){content.removeCallbacks(watch);content.postDelayed(watch,1500);}
            @Override public void onViewDetachedFromWindow(View v){content.removeCallbacks(watch);generations.remove(content);}
        });
        return content;
    }
    /** (Re)build the page in place, keeping focus on {@code focusTag}. */
    private static void fill(LinearLayout content,String focusTag,boolean confirmForget){
        long generation=generations.getOrDefault(content,0L)+1;
        generations.put(content,generation);
        Context context=content.getContext().getApplicationContext();
        final int size=NativeTheme.px(content.getContext(),QR_CARD-2*QR_QUIET);
        worker.execute(()->{
            boolean enabled=GlassRemoteAccess.enabled(context);
            PairingBook book=null;String host=null;Bitmap qr=null;
            try{
                book=GlassRemoteAccess.load(context);
                if(enabled){
                    host=address();
                    if(host!=null){
                        String url="http://"+host+":"+GlassRemoteServer.PORT+"/?pair="+book.pin;
                        // Drawn 1:1, so every module is a whole number of pixels.
                        // The white card around it supplies the quiet zone.
                        BitMatrix matrix=new QRCodeWriter().encode(url,BarcodeFormat.QR_CODE,size,size,Collections.singletonMap(EncodeHintType.MARGIN,0));
                        int[] pixels=new int[size*size];for(int y=0;y<size;y++)for(int x=0;x<size;x++)pixels[y*size+x]=matrix.get(x,y)?Color.BLACK:Color.WHITE;
                        qr=Bitmap.createBitmap(pixels,size,size,Bitmap.Config.RGB_565);
                    }
                }
            }catch(Exception ignored){}
            final PairingBook readyBook=book;final String readyHost=host;final Bitmap readyQr=qr;
            content.post(()->{
                if(!java.util.Objects.equals(generations.get(content),generation)){
                    if(readyQr!=null)readyQr.recycle();return;
                }
                render(content,focusTag,confirmForget,enabled,readyBook,readyHost,readyQr);
            });
        });
    }
    private static void render(LinearLayout content,String focusTag,boolean confirmForget,
                               boolean on,PairingBook access,String address,Bitmap image){
        Context context=content.getContext();
        View currentFocus=content.findFocus();
        if(currentFocus!=null&&currentFocus.getTag() instanceof String)focusTag=(String)currentFocus.getTag();
        content.setTag(access==null?-1L:access.revision);
        boolean hadFocus=currentFocus!=null;
        if(hadFocus)SheetUi.holdFocus(content);
        content.removeAllViews();
        int phones=access==null?0:access.deviceCount();
        if(!on)SheetUi.add(content,SheetUi.info(context,R.drawable.ic_btp_remote,"Phone remote is off","Phones can’t control this TV."));
        else if(access==null)SheetUi.add(content,SheetUi.info(context,R.drawable.ic_btp_remote,"Phone remote is starting…","If this stays here, go back and open the page again."));
        else if(address==null || image==null)SheetUi.add(content,SheetUi.info(context,R.drawable.ic_feather_wifi,"Connect this TV to Wi-Fi first","Your phone needs to be on the same network."));
        else {
            content.addView(pairing(context,access.pin,address,image),new LinearLayout.LayoutParams(-1,-2));
            TextView help=SheetUi.note(context,"Point your phone’s camera at the code to connect.");
            LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,-2);hp.topMargin=NativeTheme.px(context,16);
            content.addView(help,hp);
        }
        View toggle=SheetUi.toggleRow(context,"remote-toggle",R.drawable.ic_btp_remote,"Phone remote",on?"Phones on this Wi-Fi can pair":"Off",on,()->{
            worker.execute(()->{
                try{GlassRemoteAccess.setEnabled(context,!on);}catch(Exception ignored){}
                content.post(()->{AirPlayMonitorService.start(context,AirPlayMonitorService.ACTION_REMOTE_CHANGED);fill(content,"remote-toggle",false);});
            });
        });
        SheetUi.add(content,toggle);
        if(on){
            View forget=SheetUi.row(context,"remote-forget",R.drawable.ic_feather_user_x,"Forget paired phones",
                    confirmForget?"Press again to disconnect every phone":phones==0?"No phones paired yet":phones==1?"1 phone paired":phones+" phones paired",null,()->{
                if(!confirmForget){fill(content,"remote-forget",true);return;}
                worker.execute(()->{
                    try{GlassRemoteAccess.forgetAll(context);}catch(Exception ignored){}
                    content.post(()->{AirPlayMonitorService.start(context,AirPlayMonitorService.ACTION_REMOTE_CHANGED);fill(content,"remote-forget",false);});
                });
            });
            SheetUi.add(content,forget);
            if(confirmForget){
                // Read as a warning, not as another subtitle.
                View sub=forget.findViewWithTag("secondary");
                if(sub instanceof TextView){sub.setTag("warning");SheetUi.tint(sub,forget.hasFocus()||forget.isFocused());}
                // The confirmation is armed only briefly and only while this row
                // keeps focus, so a much later press cannot forget every phone.
                Runnable disarm=()->{
                    if(!forget.isAttachedToWindow())return;
                    View f=content.findFocus();
                    fill(content,f!=null&&f.getTag()!=null?f.getTag().toString():null,false);
                };
                forget.postDelayed(disarm,CONFIRM_MS);
                View.OnFocusChangeListener styling=forget.getOnFocusChangeListener();
                forget.setOnFocusChangeListener((v,f)->{
                    if(styling!=null)styling.onFocusChange(v,f);
                    if(!f){forget.removeCallbacks(disarm);content.post(disarm);}
                });
            }
        }
        View target=focusTag==null?null:content.findViewWithTag(focusTag);
        // Rows that load after the page opened take the focus it was holding.
        if(target==null && hadFocus)target=toggle;
        if(target!=null)target.requestFocus();
        SheetUi.releaseFocus(content);
    }
    /** The QR on its white card, with the code to type instead beside it. */
    private static View pairing(Context c,String pin,String address,Bitmap image){
        LinearLayout row=new LinearLayout(c);row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView qr=new ImageView(c);qr.setImageBitmap(image);qr.setScaleType(ImageView.ScaleType.CENTER);
        android.graphics.drawable.GradientDrawable card=new android.graphics.drawable.GradientDrawable();
        card.setColor(Color.WHITE);card.setCornerRadius(NativeTheme.px(c,NativeTheme.R_CARD));qr.setBackground(card);
        qr.setContentDescription("QR code for the phone remote");
        row.addView(qr,new LinearLayout.LayoutParams(NativeTheme.px(c,QR_CARD),NativeTheme.px(c,QR_CARD)));
        LinearLayout words=new LinearLayout(c);words.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wp=new LinearLayout.LayoutParams(0,-2,1);wp.setMarginStart(NativeTheme.px(c,20));row.addView(words,wp);
        words.addView(SheetUi.text(c,"Pairing code",NativeTheme.CAPTION,true));
        TextView code=SheetUi.text(c,pin.length()==6?pin.substring(0,3)+" "+pin.substring(3):pin,NativeTheme.DISPLAY,false);
        // Already the largest type on the sheet: do not also apply font scaling.
        code.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,NativeTheme.px(c,NativeTheme.DISPLAY));
        code.setSingleLine(true);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-2,-2);cp.topMargin=NativeTheme.px(c,2);words.addView(code,cp);
        TextView label=SheetUi.text(c,"Or type this address",NativeTheme.CAPTION,true);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=NativeTheme.px(c,22);words.addView(label,lp);
        TextView url=SheetUi.text(c,address+":"+GlassRemoteServer.PORT,NativeTheme.BODY,false);
        url.setMaxLines(3);
        LinearLayout.LayoutParams up=new LinearLayout.LayoutParams(-1,-2);up.topMargin=NativeTheme.px(c,4);words.addView(url,up);
        return row;
    }
    private static String address()throws Exception{
        Enumeration<NetworkInterface> interfaces=NetworkInterface.getNetworkInterfaces();String fallback=null,ipv6=null;
        while(interfaces.hasMoreElements()){
            NetworkInterface network=interfaces.nextElement();if(!network.isUp()||network.isLoopback())continue;
            Enumeration<InetAddress> addresses=network.getInetAddresses();while(addresses.hasMoreElements()){
                InetAddress a=addresses.nextElement();if(a instanceof Inet4Address && a.isSiteLocalAddress()){
                    if(network.getName().startsWith("wlan")||network.getName().startsWith("eth"))return a.getHostAddress();fallback=a.getHostAddress();
                }else if(a instanceof java.net.Inet6Address&&!a.isLoopbackAddress()&&!a.isMulticastAddress()&&!a.isAnyLocalAddress()){
                    String host=a.getHostAddress();
                    if(host!=null&&(ipv6==null||!a.isLinkLocalAddress()))ipv6="["+host.replace("%","%25")+"]";
                }
            }
        }return fallback!=null?fallback:ipv6;
    }
    private GlassRemotePanel(){}
}
