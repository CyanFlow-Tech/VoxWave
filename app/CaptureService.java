package cn.voxwave.local;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.*;
import android.media.projection.*;
import android.os.*;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import java.io.*;

public final class CaptureService extends Service implements ClipRecorder.Source {
 static final String EXIT="exit", END="end";
 static final int NEED_OVERLAY=1;
 static volatile String state="";
 static final String CHANNEL="voxwave-clips";
 final Handler main=new Handler(Looper.getMainLooper());
 WindowManager wm;WindowManager.LayoutParams params;TextView bubble;
 MediaProjection projection;VirtualDisplay display;
 ClipRecorder current;volatile boolean quitting,closed;boolean registered;
 int contentW,contentH;
 public IBinder onBind(Intent i){return null;}
 final BroadcastReceiver asleep=new BroadcastReceiver(){public void onReceive(Context c,Intent i){shutdown();}};
 final MediaProjection.Callback callback=new MediaProjection.Callback(){
  public void onStop(){shutdown();}
  // Called by Android 14+ when the user selected a single app.
  public void onCapturedContentResize(int w,int h){contentW=w;contentH=h;}
 };
 PendingIntent action(String name,int code){return PendingIntent.getService(this,code,new Intent(this,CaptureService.class).setAction(name),PendingIntent.FLAG_IMMUTABLE);}
 Notification notification(){
  PendingIntent lib=PendingIntent.getActivity(this,3,new Intent(this,Studio.class).setAction("clips").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
  Notification.Builder n=new Notification.Builder(this,CHANNEL).setContentTitle(ReaderApp.name(this)+" · 原声截取").setContentText(state)
    .setSmallIcon(getApplicationInfo().icon).setContentIntent(lib).setOngoing(true).setOnlyAlertOnce(true);
  if(current!=null&&!current.stop)n.addAction(new Notification.Action.Builder(null,"结束这段",action(END,1)).build());
  n.addAction(new Notification.Action.Builder(null,"退出截取",action(EXIT,2)).build());return n.build();
 }
 void status(String text){state=text;getSystemService(NotificationManager.class).notify(83,notification());}
 @Override public int onStartCommand(Intent intent,int flags,int id){
  if(intent==null||EXIT.equals(intent.getAction())){shutdown();return START_NOT_STICKY;}
  if(END.equals(intent.getAction())){if(current!=null)end();else if(projection==null)stopSelf();return START_NOT_STICKY;}
  if(projection!=null)return START_NOT_STICKY;
  ResultReceiver ready=intent.getParcelableExtra("ready");
  try{
   getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"原声截取",NotificationManager.IMPORTANCE_LOW));
   state="正在开启气泡";startForeground(83,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
   Intent data=intent.getParcelableExtra("consent");
   projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,data);
   projection.registerCallback(callback,main);
   if(!Settings.canDrawOverlays(this)){
    shutdown();if(ready!=null)ready.send(NEED_OVERLAY,null);return START_NOT_STICKY;
   }
   registerReceiver(asleep,new IntentFilter(Intent.ACTION_SCREEN_OFF));registered=true;
   try{addBubble();}catch(WindowManager.BadTokenException|SecurityException denied){
    shutdown();if(ready!=null)ready.send(NEED_OVERLAY,null);return START_NOT_STICKY;
   }
   status("气泡已开启，尚未录制");if(ready!=null)ready.send(Activity.RESULT_OK,null);
  }catch(Exception e){notifyUser("无法开启截取，请检查悬浮窗和录屏权限");shutdown();}
  return START_NOT_STICKY;
 }
 void notifyUser(String text){Toast.makeText(this,text,Toast.LENGTH_SHORT).show();}
 int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
 DisplayMetrics metrics(){DisplayMetrics m=new DisplayMetrics();wm.getDefaultDisplay().getRealMetrics(m);return m;}
 int graphic(String name){return getResources().getIdentifier(name,"drawable",getPackageName());}
 void appearance(boolean active,String label){
  GradientDrawable shape=new GradientDrawable();shape.setCornerRadius(dp(24));shape.setColor(active?0xffb33232:0xff104f43);
  bubble.setBackground(shape);bubble.setText(label);bubble.setCompoundDrawablePadding(label.isEmpty()?0:dp(5));
  bubble.setCompoundDrawablesWithIntrinsicBounds(graphic(active?"clip_stop":"clip_start"),0,0,0);
  bubble.setContentDescription(active?"结束这段":"开始截取，长按退出");bubble.setAlpha(active?0.96f:0.78f);
 }
 void addBubble(){
  wm=getSystemService(WindowManager.class);
  params=new WindowManager.LayoutParams(-2,dp(46),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
  params.gravity=Gravity.TOP|Gravity.RIGHT;params.x=dp(6);params.y=metrics().heightPixels/3;
  bubble=new TextView(this);bubble.setTextColor(Color.WHITE);bubble.setGravity(Gravity.CENTER);bubble.setTextSize(13);
  bubble.setPadding(dp(11),0,dp(11),0);bubble.setMinWidth(dp(46));bubble.setElevation(dp(4));appearance(false,"");
  bubble.setOnClickListener(v->{if(current==null)begin();else end();});
  bubble.setOnLongClickListener(v->{if(current==null){shutdown();return true;}return false;});
  bubble.setOnTouchListener(new View.OnTouchListener(){
   int x,y;float downX,downY;boolean drag;final int slop=ViewConfiguration.get(CaptureService.this).getScaledTouchSlop();
   public boolean onTouch(View v,MotionEvent e){
    if(e.getActionMasked()==MotionEvent.ACTION_DOWN){downX=e.getRawX();downY=e.getRawY();x=params.x;y=params.y;drag=false;return false;}
    int dx=(int)(e.getRawX()-downX),dy=(int)(e.getRawY()-downY);
    if(e.getActionMasked()==MotionEvent.ACTION_MOVE){
     if(!drag&&Math.abs(dx)+Math.abs(dy)<=slop)return false;
     drag=true;v.cancelLongPress();v.setPressed(false);place(x-dx,y+dy,false);return true;
    }
    if(drag){place(params.x,params.y,true);return true;}return false;
   }
  });
  wm.addView(bubble,params);
 }
 void place(int x,int y,boolean snap){
  if(bubble==null||!bubble.isAttachedToWindow())return;
  DisplayMetrics m=metrics();int max=m.widthPixels-bubble.getWidth()-dp(6);
  params.x=snap?(x>max/2?max:dp(6)):Math.max(dp(6),Math.min(max,x));
  params.y=Math.max(0,Math.min(y,m.heightPixels-dp(80)));wm.updateViewLayout(bubble,params);
 }
 public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);contentW=contentH=0;if(bubble!=null)place(dp(6),params.y,true);}
 final Runnable clock=new Runnable(){public void run(){
  if(current==null||current.stop||bubble==null)return;
  long t=current.started;
  if(t>0){
   if(!"正在截取".equals(state))status("正在截取");
   long sec=(SystemClock.elapsedRealtime()-t)/1000;
   bubble.setText(String.format(java.util.Locale.ROOT,"%d:%02d",sec/60,sec%60));
  }
  main.postDelayed(this,t==0?300:1000);
 }};
 void begin(){
  if(quitting||closed)return;
  File dir=ClipPlayer.folder(this);
  if((!dir.isDirectory()&&!dir.mkdirs())||dir.getUsableSpace()<64000000){notifyUser("请先腾出存储空间");return;}
  DisplayMetrics m=metrics();String name="clip-"+System.currentTimeMillis();
  File tmp=new File(dir,name+".part"),dst=new File(dir,name+".mp4");
  if(tmp.exists()||dst.exists())return;
  ClipRecorder take=current=new ClipRecorder(this,tmp,contentW>0?contentW:m.widthPixels,contentH>0?contentH:m.heightPixels);
  status("等待内部声音");appearance(true,"等声音");clock.run();
  new Thread(()->{
   String message;
   try{
    take.record(projection);
    if(!tmp.renameTo(dst))throw new IOException("片段保存失败");
    message="已保存原声片段";
   }catch(Exception e){
    if(tmp.isFile())tmp.delete();
    message=e instanceof IOException?e.getMessage():"截取失败，请检查录音权限或重新授权";
    android.util.Log.w("voxwave-clip","capture",e);
   }
   String result=message;
   main.post(()->{
    current=null;main.removeCallbacks(clock);if(closed)return;
    notifyUser(result);
    if(quitting)shutdown();else{appearance(false,"");status("气泡已开启，尚未录制");}
   });
  },"voxwave-clip").start();
 }
 void end(){
  if(current==null||current.stop)return;
  current.stop=true;main.removeCallbacks(clock);status("正在结束截取");if(bubble!=null)bubble.setText("结束中");
 }
 public synchronized void attach(Surface surface,int w,int h){
  if(closed||quitting)throw new IllegalStateException();
  int density=getResources().getDisplayMetrics().densityDpi;
  if(display==null){
   display=projection.createVirtualDisplay(ReaderApp.name(this),w,h,density,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,surface,null,main);
   if(display==null)throw new IllegalStateException();
  }else{display.resize(w,h,density);display.setSurface(surface);}
 }
 public synchronized void detach(){if(display!=null)try{display.setSurface(null);}catch(RuntimeException ignored){}}
 void shutdown(){
  if(closed)return;quitting=true;
  if(current!=null){end();return;}
  stopSelf();
 }
 @Override public synchronized void onDestroy(){
  closed=quitting=true;state="";main.removeCallbacks(clock);
  if(current!=null)current.stop=true;
  if(registered)unregisterReceiver(asleep);
  if(bubble!=null&&bubble.isAttachedToWindow())wm.removeViewImmediate(bubble);
  bubble=null;
  if(display!=null){display.release();display=null;}
  if(projection!=null){projection.unregisterCallback(callback);projection.stop();}
  stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
 }
}
