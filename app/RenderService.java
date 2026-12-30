package cn.voxwave.local;
import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import org.json.*;
public class RenderService extends Service {
 static volatile Book book;
 static volatile OriginalScore original;
 static SharedPreferences prefs(Context c){return c.getSharedPreferences("studio",0);}
 static synchronized void restoreOriginal(Context c){
  if(original!=null||busy())return;
  File f=ClipPlayer.clip(c,prefs(c).getString("original",null));
  if(f!=null)original=new OriginalScore(f);
 }
 static synchronized void analyze(Context c,String id)throws Exception{
  if(busy())throw new IOException("请先停止当前任务");
  File file=ClipPlayer.clip(c,id);if(file==null)throw new IOException("找不到原声片段");
  OriginalScore task=new OriginalScore(file);
  if(!task.ready&&!ModelFile.ALIGN.installed(c.getFilesDir()))throw new IOException("请先在设置下载逐词对齐模型");
  if(task.ready&&!Score.current(task.cache))task.ready=false;
  task.running=!task.ready;OriginalScore previous=original;original=task;
  if(task.running)try{c.startForegroundService(new Intent(c,RenderService.class));}catch(Exception e){original=previous;throw e;}
  prefs(c).edit().putString("original",id).apply();
 }
 static synchronized boolean deleteClip(Context c,String id){
  File f=ClipPlayer.clip(c,id);if(f==null)return false;
  boolean selected=original!=null&&original.clip.equals(f);
  if(selected&&original.running||!f.delete())return false;
  OriginalScore.cache(f).delete();
  if(selected){original=null;prefs(c).edit().remove("original").apply();}
  return true;
 }
 static synchronized Book restore(Context c){if(book!=null)return book;try{
  JSONObject j=new JSONObject(Book.read(new File(c.getFilesDir(),"active.json")));
  book=new Book(c.getFilesDir(),j.getString("text"),j.getInt("voice"),j.getString("model"),j.optString("style",""));
 }catch(Exception ignored){}return book;}
  static boolean busy(){Book b=book;OriginalScore o=original;return (b!=null&&b.running)||(o!=null&&o.running);}
 static synchronized void generate(Context c,String text,int v,String model,String style)throws Exception{
  if(busy())throw new IOException("请先停止当前任务");
  Book b=new Book(c.getFilesDir(),text,v,model,style);
  if(b.ready<b.parts.size()&&!Models.ready(c,model))throw new IOException("请先在设置中下载模型和共享组件");
  b.refreshPitch();
  Book.save(new File(c.getFilesDir(),"active.json"),new JSONObject().put("text",text).put("voice",v).put("model",model).put("style",b.style).toString());
  OriginalScore previous=original;original=null;b.running=b.ready<b.parts.size();book=b;
  if(b.running)try{c.startForegroundService(new Intent(c,RenderService.class));}catch(Exception e){b.running=false;original=previous;throw e;}
  prefs(c).edit().remove("original").apply();
 }
 public IBinder onBind(Intent i){return null;}
 public synchronized int onStartCommand(Intent i,int flags,int id){Book b=book;OriginalScore o=original;if(b==null&&o==null){stopSelf();return START_NOT_STICKY;}
  NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("render","分段朗读",NotificationManager.IMPORTANCE_LOW));
  Notification n=new Notification.Builder(this,"render").setSmallIcon(getApplicationInfo().icon).setContentTitle(ReaderApp.name(this)+" · 正在生成朗读谱").setContentText("点此回到练习页面").setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,Studio.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)).setOngoing(true).build();startForeground(7,n);
  new Thread(()->{PowerManager.WakeLock wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"voxwave:render");
   try{wake.acquire(3600000L);if(o!=null)o.work(this);else b.work(this);}catch(Throwable e){
    if(o!=null){if(!o.cancelled)o.error=e instanceof IOException&&e.getMessage()!=null?e.getMessage():"原声分析失败，请重试";}
    else if(!b.cancelled){if(e.getCause()!=null)e=e.getCause();b.error="第 "+Math.min(b.completed(b.ready)+1,b.paragraphCount)+" 段："+e.getMessage();}}
   finally{if(wake.isHeld())wake.release();stopForeground(true);if(o!=null)o.running=false;else b.running=false;stopSelf(id);}
  },"voxwave-render").start();return START_NOT_STICKY;
 }
}
