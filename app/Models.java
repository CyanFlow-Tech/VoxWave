package cn.voxwave.local;

import android.content.Context;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

// Only these artifacts, in app-private storage, are valid model choices.
final class Models {
 static final String SMALL="06-q8", LARGE="17-q8", CODEC="qwen3-tts-tokenizer-f16-f16.gguf";
 static final int[] SPEAKERS={2875,3061,2873,2878,2864,3010,3065,2861,3066};
 static boolean valid(String id){return SMALL.equals(id)||LARGE.equals(id);}
 static boolean cpuOnly(Context c){return c.getSharedPreferences("studio",0).getBoolean("cpuOnly",false);}
 static synchronized String setCpuOnly(Context c,boolean cpu){
  synchronized(RenderService.class){
   if(loading()||RenderService.busy())return "请先停止生成或等待加载完成";
   if(cpu!=cpuOnly(c)){
    c.getSharedPreferences("studio",0).edit().putBoolean("cpuOnly",cpu).apply();
    Engine.modeChanged();failed=null;error="";
   }
   return "";
  }
 }
 static String selected(Context c){
  String id=c.getSharedPreferences("studio",0).getString("model",SMALL);
  return valid(id)?id:SMALL;
 }
 static File file(Context c,String name){return new File(c.getFilesDir(),"models/"+name);}
 static boolean ready(Context c,String id){
  if(!valid(id))return false;
  for(ModelFile f:ModelFile.required(id))if(!f.installed(c.getFilesDir()))return false;
  return true;
 }
 private static final Map<String,Long> verified=new HashMap<>();
 private static void check(File f,ModelFile spec)throws Exception{
  long modified=f.lastModified();
  if(modified!=0&&Long.valueOf(modified).equals(verified.get(f.getPath())))return;
  if(!spec.matches(f,(n,checking)->{if(Thread.currentThread().isInterrupted())throw new InterruptedException();})
    ||modified!=f.lastModified())throw new IOException("文件校验失败："+f.getName());
  verified.put(f.getPath(),modified);
 }
 // Invoked under Engine's execution lock. Do not hold the UI preload lock during file I/O.
 static void verify(Context c,String id)throws Exception{
  if(!ready(c,id))throw new IOException("请先在设置中下载模型和共享组件");
  for(ModelFile f:ModelFile.required(id))check(f.target(c.getFilesDir()),f);
 }
 private static volatile String loading,failed,error="";
 static boolean loading(){return loading!=null;}
 static void forget(ModelCleanup selection){
  for(ModelCleanup.Item i:selection.items)if(i.selected&&!i.partial){
   verified.remove(i.file.getPath());
   if(i.spec.id.equals(failed)||i.spec==ModelFile.CODEC||i.spec==ModelFile.ALIGN){failed=null;error="";}
   if((valid(i.spec.id)&&Engine.loaded(i.spec.id))||i.spec==ModelFile.CODEC)Engine.trim();
  }
 }
 static synchronized String preload(Context context){
  Context app=context.getApplicationContext();String id=selected(app);
  if(loading!=null)return "模型正在加载";
  if(RenderService.busy())return "请等待当前任务完成";
  if(!ready(app,id))return "请先在设置中下载模型和共享组件";
  loading=id;failed=null;error="";
  new Thread(()->{
   try{Engine.preload(app,id);}
   catch(Exception e){error=e.getMessage()==null?"模型预加载失败":e.getMessage();failed=id;}
   finally{loading=null;}
  },"voxwave-preload").start();return "";
 }
 static String status(Context c){
  String id=selected(c);boolean loaded=Engine.loaded(id);
  try{return new JSONObject().put("model",id).put("ready",ready(c,id)).put("loaded",loaded).put("download",DownloadService.status(c,id))
     .put("cpuOnly",cpuOnly(c)).put("backend",Engine.current(id))
     .put("loading",loading!=null).put("busy",RenderService.busy()).put("error",!loaded&&id.equals(failed)?error:"").toString();}
  catch(Exception e){return "{}";}
 }
}
