package cn.voxwave.local;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

public final class DownloadService extends Service {
 private static final String CHANNEL="model-files";
 private static final int NOTICE=8;
 private static SharedPreferences prefs(Context c){return c.getSharedPreferences("model-urls",0);}
 private static String address(Context c,ModelFile f){return prefs(c).getString(f.id,f.defaultUrl);}
 static String sources(Context c){
  JSONArray list=new JSONArray();
  try{
   for(ModelFile f:ModelFile.ALL)list.put(new JSONObject().put("id",f.id).put("title",f.title)
    .put("url",address(c,f)).put("defaultUrl",f.defaultUrl).put("size",f.size).put("installed",f.installed(c.getFilesDir())));
  }catch(JSONException e){return "[]";}
  return list.toString();
 }
 static synchronized String save(Context c,String text){
  if(running!=null)return "请先暂停下载再修改地址";
  try{
   JSONObject input=new JSONObject(text);SharedPreferences.Editor edit=prefs(c).edit();
   for(ModelFile f:ModelFile.ALL){
    String url=input.getString(f.id).trim();
    if(url.isEmpty()||url.equals(f.defaultUrl))edit.remove(f.id);
    else if(ModelFile.validUrl(url))edit.putString(f.id,url);
    else return f.title+"：请填写有效的 HTTPS 直链";
   }
   edit.apply();lastError="";return "";
  }catch(JSONException e){return "下载地址不完整";}
 }

 static final class Task {
  final List<ModelFile> files=new ArrayList<>();
  long remaining,total,done,speed;
  String stage="",title="";
  volatile boolean pause;
  Task(File dir,String id){
   for(ModelFile f:ModelFile.required(id))if(!f.installed(dir)){
    files.add(f);remaining+=f.size-f.received(dir);
   }
   if(!files.isEmpty())beginFile(dir,0);
  }
  void beginFile(File dir,int index){
   ModelFile f=files.get(index);
   total=f.size;done=f.received(dir);speed=0;
   title=(Models.valid(f.id)?f.title+" 主模型":f.title);
   stage="准备下载 "+title+"（"+(index+1)+"/"+files.size()+"）";
  }
 }
 private static Task running;
 private static String lastId="",lastError="";
 static synchronized JSONObject status(Context c,String id)throws JSONException{
  Task t=running==null?new Task(c.getFilesDir(),id):running;
  return new JSONObject().put("active",running!=null).put("pausing",t.pause).put("stage",t.stage).put("title",t.title)
   .put("done",t.done).put("total",t.total).put("speed",t.speed).put("count",t.files.size())
   .put("error",lastId.equals(id)?lastError:"");
 }
 static synchronized String start(Context c){
  if(running!=null)return "正在下载";
  String id=Models.selected(c);Task t=new Task(c.getFilesDir(),id);
  if(t.files.isEmpty())return "已安装";
  lastId=id;lastError="";running=t;
  try{c.startForegroundService(new Intent(c,DownloadService.class));return "";}
  catch(RuntimeException e){running=null;return "无法启动下载，请返回前台重试";}
 }
 static synchronized void pause(){if(running!=null)running.pause=true;}
 static synchronized String clean(Context c,ModelCleanup selection){
  if(running!=null)return "请先暂停下载";
  synchronized(Models.class){synchronized(RenderService.class){
   if(Models.loading()||RenderService.busy())return "请等待预加载或生成结束";
   String issue=selection.problem();if(!issue.isEmpty())return issue;
   Models.forget(selection);
   try{
    selection.deleteSelected();
    return "已清理 "+ModelCleanup.size(selection.selectedBytes());
   }catch(IOException e){return e.getMessage();}
   finally{
    for(ModelCleanup.Item i:selection.items)if(i.selected){
     if(i.spec.id.equals(lastId)||!Models.valid(i.spec.id))lastError="";
    }
   }
  }}
 }
 public IBinder onBind(Intent i){return null;}
 private Notification notification(Task t){
  PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,Studio.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
  int percent=(int)(100*t.done/t.total);
  return new Notification.Builder(this,CHANNEL).setSmallIcon(getApplicationInfo().icon)
    .setContentTitle(ReaderApp.name(this)+" · "+t.stage).setContentText(percent+"% · "+ModelCleanup.size(t.done)+" / "+ModelCleanup.size(t.total))
    .setProgress(100,percent,false).setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true).build();
 }
 public int onStartCommand(Intent intent,int flags,int startId){
  Task t;
  synchronized(DownloadService.class){t=running;}
  if(t==null){stopSelf(startId);return START_NOT_STICKY;}
  NotificationManager nm=getSystemService(NotificationManager.class);
  nm.createNotificationChannel(new NotificationChannel(CHANNEL,"模型下载",NotificationManager.IMPORTANCE_LOW));
  startForeground(NOTICE,notification(t));
  new Thread(()->{
   String error="";
   PowerManager.WakeLock wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"voxwave:download");
   try{
    wake.acquire(3600000L);
    File dir=getFilesDir();
    if(dir.getUsableSpace()<t.remaining+16*1024*1024L)throw new IOException("存储空间不足，请清理后继续");
    for(int i=0;i<t.files.size();i++){
     ModelFile f=t.files.get(i);
     synchronized(DownloadService.class){t.beginFile(dir,i);}
     final String label=t.title+"（"+(i+1)+"/"+t.files.size()+"）";
     if(i>0)try{nm.notify(NOTICE,notification(t));}catch(SecurityException ignored){}
     final String downloading="正在下载 "+label,verifying="正在校验 "+label;
     f.fetch(dir,address(this,f),new ModelFile.Progress(){
      long since=SystemClock.elapsedRealtime(),previous=t.done;
      public void update(long n,boolean checking)throws InterruptedException{
       if(t.pause)throw new InterruptedException();
       long now=SystemClock.elapsedRealtime();
       boolean tick=now-since>=1000;
       synchronized(DownloadService.class){
        t.done=n;t.stage=checking?verifying:downloading;
        if(checking)t.speed=0;
        if(tick){
         if(!checking)t.speed=Math.max(0,n-previous)*1000/(now-since);
         since=now;previous=n;
        }
       }
       if(tick)try{nm.notify(NOTICE,notification(t));}catch(SecurityException ignored){}
      }
     });
    }
   }catch(InterruptedException ignored){}
   catch(SocketTimeoutException e){error="连接超时，已保留下载进度";}
   catch(UnknownHostException|SocketException|EOFException e){error="网络中断，请检查网络后继续";}
   catch(Exception e){error=e.getClass()==IOException.class&&e.getMessage()!=null&&!e.getMessage().contains("://")?e.getMessage():"下载失败，请检查网络、地址和存储空间";}
   finally{
    if(wake.isHeld())wake.release();
    synchronized(DownloadService.class){
     lastError=t.pause?"":error;stopForeground(true);stopSelf(startId);running=null;
    }
   }
  },"voxwave-download").start();
  return START_NOT_STICKY;
 }
}
