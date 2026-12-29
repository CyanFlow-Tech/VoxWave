package cn.voxwave.local;
import android.app.*;
import android.content.*;
import android.media.*;
import android.media.projection.MediaProjectionManager;
import android.provider.Settings;
import android.net.Uri;
import android.os.*;
import android.print.*;
import android.view.*;
import android.webkit.*;
import android.widget.Toast;
import org.json.*;
import java.io.*;

public class Studio extends Activity {
 WebView web;MediaPlayer player;int clip=-1,stopAt,serial;boolean playing,alive=true;float speed=1;
 Handler h=new Handler(Looper.getMainLooper());Book saving;int saveCount;
 File draft(){return new File(getFilesDir(),"draft.txt");}
 SharedPreferences prefs(){return getSharedPreferences("studio",0);}
 void videoWindow(boolean full,int direction){
  runOnUiThread(()->{
   if(!alive||isFinishing())return;
   int orientation=direction==1?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
    direction==2?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
   if(getRequestedOrientation()!=orientation)setRequestedOrientation(orientation);
   getWindow().getDecorView().setSystemUiVisibility(full?
    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION:
    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
  });
 }
 void evaluate(String s){if(alive)web.evaluateJavascript(s,null);}
 void note(String s){runOnUiThread(()->Toast.makeText(this,s,Toast.LENGTH_SHORT).show());}
 public void onCreate(Bundle state){super.onCreate(state);getWindow().setStatusBarColor(0xfff6f7f2);getWindow().setNavigationBarColor(0xffffffff);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
  web=new WebView(this);web.setBackgroundColor(0xfff6f7f2);setContentView(web);WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setBlockNetworkLoads(true);s.setTextZoom(100);ClipPlayer.bind(web);
  web.addJavascriptInterface(new Bridge(),"voxwave");web.loadUrl("file:///android_asset/studio.html");
 }
 static final int OVERLAY=71,AUDIO=72,SCREEN=73;
 static boolean needsOverlayPage(int sdk,boolean granted,int mode){
  // MediaProjection grants a temporary overlay on Android 11+ for default app-ops only.
  return !granted&&(sdk<30||mode==AppOpsManager.MODE_IGNORED||mode==AppOpsManager.MODE_ERRORED);
 }
 static Intent overlayPage(Context c,boolean fallback){
  String pkg=c.getPackageName();Uri uri=Uri.fromParts("package",pkg,null);
  if(!fallback&&Build.VERSION.SDK_INT<30)return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,uri);
  if(!fallback&&("Xiaomi".equalsIgnoreCase(Build.MANUFACTURER)||"Redmi".equalsIgnoreCase(Build.BRAND)||"POCO".equalsIgnoreCase(Build.BRAND)))
   return new Intent("miui.intent.action.APP_PERM_EDITOR").setPackage("com.miui.securitycenter").putExtra("extra_pkgname",pkg);
  return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri);
 }
 void explainOverlay(){
  if(!alive||isFinishing())return;
  new AlertDialog.Builder(this).setTitle("开启悬浮气泡")
   .setMessage("在 "+ReaderApp.name(this)+" 权限页允许「悬浮窗」，就能在看视频时点气泡开始和结束截取。")
   .setNegativeButton("取消",null).setPositiveButton("去开启",(dialog,which)->{
    try{startActivityForResult(overlayPage(this,false),OVERLAY);}
    catch(ActivityNotFoundException|SecurityException unavailable){
     try{startActivityForResult(overlayPage(this,true),OVERLAY);}
     catch(ActivityNotFoundException|SecurityException e){note("请在 "+ReaderApp.name(this)+" 应用信息中开启悬浮窗");}
    }
   }).show();
 }
 void openCapture(){
  if(!alive||isFinishing()||!CaptureService.state.isEmpty())return;
  if(Build.VERSION.SDK_INT<29){note("原声截取需要 Android 10 或更新版本");return;}
  try{
   if(!Settings.canDrawOverlays(this)){
    int mode=getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,android.os.Process.myUid(),getPackageName());
    if(needsOverlayPage(Build.VERSION.SDK_INT,false,mode)){explainOverlay();return;}
   }
   if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=0){
    requestPermissions(Build.VERSION.SDK_INT>=33?new String[]{android.Manifest.permission.RECORD_AUDIO,android.Manifest.permission.POST_NOTIFICATIONS}:new String[]{android.Manifest.permission.RECORD_AUDIO},AUDIO);return;
   }
   startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),SCREEN);
  }catch(Exception e){note("请在系统设置中允许 "+ReaderApp.name(this)+" 显示悬浮窗和录音");}
 }
 public void onRequestPermissionsResult(int request,String[] permissions,int[] result){
  super.onRequestPermissionsResult(request,permissions,result);
  if(request==AUDIO){if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==0)openCapture();else note("录制内部声音需要录音权限");}
 }
 protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);if("clips".equals(i.getAction()))evaluate("window.openClips&&openClips()");}
 protected void onResume(){super.onResume();evaluate("window.refreshClips&&refreshClips(true)");}
 void release(){playing=false;h.removeCallbacks(tick);if(player!=null){player.release();player=null;}clip=-1;}
 void halt(){playing=false;h.removeCallbacks(tick);if(player!=null&&player.isPlaying())player.pause();}
 void finishClip(){if(!playing)return;halt();evaluate("ended("+serial+")");}
 Runnable tick=new Runnable(){public void run(){if(!playing||player==null)return;int t=player.getCurrentPosition();if(t>=stopAt){finishClip();return;}evaluate("position("+serial+","+t+")");h.postDelayed(this,55);}};
 void start(Book book,int i,int t,int end,int key,float rate){
  if(!alive||book==null||book!=RenderService.book||i<0||i>=book.ready)return;
  try{release();serial=key;clip=i;stopAt=end;speed=rate;MediaPlayer p=player=new MediaPlayer();p.setDataSource(book.wav(i).getPath());p.setOnCompletionListener(v->{if(player==v)finishClip();});p.setOnErrorListener((v,a,b)->{if(v==player){release();evaluate("pauseAll()");note("播放失败，请重新生成");}return true;});
   p.prepare();p.seekTo(t,MediaPlayer.SEEK_CLOSEST);p.setPlaybackParams(p.getPlaybackParams().setSpeed(rate).setPitch(1));p.start();playing=true;h.postDelayed(tick,55);
  }catch(Exception e){release();evaluate("pauseAll()");note("无法播放此段");}
 }
 void showCleanup(){
  if(!alive||isFinishing())return;
  ModelCleanup plan=new ModelCleanup(getFilesDir());
  if(plan.items.isEmpty()){note("没有可清理的模型或未完成下载");return;}
  String[] labels=new String[plan.items.size()];
  for(int i=0;i<labels.length;i++)labels[i]=plan.items.get(i).label();
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("清理模型")
   .setMultiChoiceItems(labels,null,(d,i,on)->{
    plan.items.get(i).selected=on;
    ((AlertDialog)d).getButton(AlertDialog.BUTTON_POSITIVE).setText("清理 "+ModelCleanup.size(plan.selectedBytes()));
   }).setNegativeButton("取消",null).setPositiveButton("清理",null).show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String issue=plan.problem();if(!issue.isEmpty()){note(issue);return;}
   StringBuilder message=new StringBuilder();
   for(ModelCleanup.Item item:plan.items)if(item.selected)message.append(item.label()).append('\n');
   if(plan.removes(ModelFile.ALIGN))message.append("\n分析新的原声片段需要逐词对齐模型。\n");
   message.append("\n删除后需重新下载。稿件、录音和朗读谱会保留。");
   new AlertDialog.Builder(this).setTitle("确认清理 "+ModelCleanup.size(plan.selectedBytes())+"？")
    .setMessage(message).setNegativeButton("取消",null).setPositiveButton("确认删除",(d,which)->{
     dialog.dismiss();
     new Thread(()->{
      String result=DownloadService.clean(getApplicationContext(),plan);
      runOnUiThread(()->{if(alive){evaluate("refreshModel()");note(result);}});
     },"voxwave-clean").start();
    }).show();
  });
 }
 public final class Bridge {
  @JavascriptInterface public void videoWindow(boolean full,int direction){Studio.this.videoWindow(full,direction);}
  @JavascriptInterface public boolean startInClips(){return "clips".equals(getIntent().getAction());}
  @JavascriptInterface public String captureState(){return CaptureService.state;}
  @JavascriptInterface public void capture(){runOnUiThread(Studio.this::openCapture);}
  @JavascriptInterface public void exitCapture(){runOnUiThread(()->{
   if(!CaptureService.state.isEmpty())startService(new Intent(Studio.this,CaptureService.class).setAction(CaptureService.EXIT));
  });}
  @JavascriptInterface public String clips(){return ClipPlayer.list(Studio.this);}
  @JavascriptInterface public String clipPoster(String id){return ClipPlayer.poster(Studio.this,id);}
  @JavascriptInterface public String clipChunk(String id,int offset){return ClipPlayer.chunk(Studio.this,id,offset);}
  @JavascriptInterface public String beginClip(String id){try{RenderService.analyze(Studio.this,id);return "";}catch(Exception e){return e.getMessage()==null?"启动分析失败":e.getMessage();}}
  @JavascriptInterface public boolean deleteClip(String id){return RenderService.deleteClip(Studio.this,id);}
  @JavascriptInterface public String editWord(String id,int index,String expected,String text){
   synchronized(RenderService.class){
    OriginalScore o=RenderService.original;
    return o==null?JSONObject.quote("请重新打开原声片段"):o.editWord(id,index,expected,text);
   }
  }
  @JavascriptInterface public boolean alignReady(){return ModelFile.ALIGN.installed(getFilesDir());}
  @JavascriptInterface public String init(){try{Book b=RenderService.restore(Studio.this);RenderService.restoreOriginal(Studio.this);String draft=draft().isFile()?Book.read(draft()):prefs().getString("draft",Engine.EXAMPLE);
   return new JSONObject().put("appName",ReaderApp.name(Studio.this)).put("draft",draft).put("voice",prefs().getInt("voice",0)).put("marks",prefs().getBoolean("marks",true)).put("active",b!=null||RenderService.original!=null).toString();}catch(Exception e){return "{}";}}
  @JavascriptInterface public void draftSave(String s,int v,boolean marks){try{Book.save(draft(),s);prefs().edit().putInt("voice",v).putBoolean("marks",marks).apply();}catch(Exception e){note("草稿保存失败");}}
  @JavascriptInterface public String modelStatus(){return Models.status(Studio.this);}
  @JavascriptInterface public String styles(){return prefs().getString("readingStyles","{}");}
  @JavascriptInterface public void saveStyles(String json){prefs().edit().putString("readingStyles",json).apply();}
  @JavascriptInterface public String sources(){return DownloadService.sources(Studio.this);}
  @JavascriptInterface public String saveSources(String text){return DownloadService.save(Studio.this,text);}
  @JavascriptInterface public String download(){return DownloadService.start(Studio.this);}
  @JavascriptInterface public void pauseDownload(){DownloadService.pause();}
  @JavascriptInterface public void cleanModels(){runOnUiThread(Studio.this::showCleanup);}
  @JavascriptInterface public void copySource(String url){
   if(ModelFile.validUrl(url))runOnUiThread(()->getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("模型下载地址",url)));
  }
  @JavascriptInterface public String setModel(String id){
   if(!Models.valid(id))return "未知模型";
   prefs().edit().putString("model",id).apply();return "";
  }
  @JavascriptInterface public String setCpuOnly(boolean cpu){return Models.setCpuOnly(Studio.this,cpu);}
  @JavascriptInterface public String preload(){return Models.preload(Studio.this);}
  @JavascriptInterface public String beginModel(String s,int v,String style){try{
   RenderService.generate(Studio.this,s,v,Models.selected(Studio.this),style);
   return "";
  }catch(Exception e){return String.valueOf(e.getMessage());}}
  @JavascriptInterface public String resumeJob(){OriginalScore o=RenderService.original;if(o!=null)return beginClip(o.clip.getName());Book b=RenderService.book;if(b==null)return "没有任务";
   try{RenderService.generate(Studio.this,b.text,b.voice,b.model,b.style);return "";}catch(Exception e){return String.valueOf(e.getMessage());}}
  @JavascriptInterface public void cancel(){OriginalScore o=RenderService.original;if(o!=null){o.cancelled=true;return;}Book b=RenderService.book;if(b!=null)b.stop();}
  @JavascriptInterface public String status(){OriginalScore o=RenderService.original;if(o!=null)return o.status();Book b=RenderService.book;if(b==null)return "{}";long t=b.started;int ready=b.ready;try{return new JSONObject().put("current",b.current).put("elapsed",t==0?0:SystemClock.elapsedRealtime()-t).put("ready",ready).put("completed",b.completed(ready)).put("paragraphs",b.paragraphCount).put("done",b.rendered).put("total",b.parts.size()).put("voice",b.voice).put("model",b.model).put("busy",b.running).put("error",b.error).put("cancel",b.cancelled).toString();}catch(Exception e){return "{}";}}
  @JavascriptInterface public String page(int i){OriginalScore o=RenderService.original;if(o!=null)return i==0?o.page():"";Book b=RenderService.book;try{if(b!=null&&i>=0&&i<b.ready)return new JSONObject(Book.read(b.json(i))).put("para",b.paragraphs.get(i)).put("paraEnd",b.completed(i+1)==b.paragraphs.get(i)).put("cached",!b.fresh.get(i)).toString();}catch(Exception ignored){}return "";}
  @JavascriptInterface public void play(int i,int t,int end,int key,float rate){Book b=RenderService.book;runOnUiThread(()->start(b,i,t,end,key,rate));}
  @JavascriptInterface public void pause(){runOnUiThread(()->halt());}
  @JavascriptInterface public void speed(float r){runOnUiThread(()->{if(playing&&player!=null)player.setPlaybackParams(player.getPlaybackParams().setSpeed(r).setPitch(1));});}
  @JavascriptInterface public void print(){runOnUiThread(()->{String name=ReaderApp.name(Studio.this);getSystemService(PrintManager.class).print(name,web.createPrintDocumentAdapter(name),new PrintAttributes.Builder().build());});}
  @JavascriptInterface public void saveWav(){runOnUiThread(()->{saving=RenderService.book;if(saving==null||saving.ready==0)return;saveCount=saving.ready;startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/wav").putExtra(Intent.EXTRA_TITLE,"voxwave-"+Engine.VOICES[saving.voice]+".wav"),55);});}
 }
  protected void onActivityResult(int req,int result,Intent intent){super.onActivityResult(req,result,intent);
   if(req==OVERLAY){if(Settings.canDrawOverlays(this))openCapture();return;}
   if(req==SCREEN){
    if(result==RESULT_OK&&intent!=null){
     ResultReceiver ready=new ResultReceiver(h){
      protected void onReceiveResult(int code,Bundle data){
       if(!alive||isFinishing())return;
       if(code==RESULT_OK)moveTaskToBack(true);
       else if(code==CaptureService.NEED_OVERLAY)explainOverlay();
      }
     };
     try{startForegroundService(new Intent(this,CaptureService.class).putExtra("consent",intent).putExtra("ready",ready));}
     catch(Exception e){note("无法开启截取，请重新授权");}
    }return;
   }
   if(req==55&&result==RESULT_OK&&intent!=null&&saving!=null){Book b=saving;int count=saveCount;new Thread(()->{try(OutputStream os=getContentResolver().openOutputStream(intent.getData(),"wt")){b.export(os,count);note(b.completed(count)==b.paragraphs.get(count-1)?"已保存 "+b.completed(count)+" 段录音":"已保存已生成的部分，末段尚未完成");}catch(Exception e){note("导出失败："+e.getMessage());}}).start();}}
 public void onBackPressed(){web.evaluateJavascript("goBack()",r->{if(!"true".equals(r))moveTaskToBack(true);});}
  protected void onPause(){evaluate("if(window.pauseAll){pauseAll();saveDraft()}");halt();super.onPause();}
 protected void onDestroy(){alive=false;release();web.destroy();super.onDestroy();}
}
