package cn.voxwave.local;
import android.content.Context;
import android.os.Build;
import android.system.Os;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

final class Engine {
 static final String EXAMPLE="Before we begin, let me show you how a small change can make a big difference.";
 private static final Object state=new Object();
 private static final ScheduledExecutorService timers=Executors.newSingleThreadScheduledExecutor();
 private static Worker worker;
 private static Book active;
 private static boolean releaseAfterRequest;
 private static int serial;
 private static ScheduledFuture<?> idle;
 private static Boolean fastAvailable;
 private static volatile boolean htpFailed,fastFailed;
 static void modeChanged(){trim();htpFailed=false;fastFailed=false;}
 enum Backend {
  HTP("reader75","CPU + NPU"),FAST("reader_fast","CPU · 加速"),BASE("reader_cpu","CPU · 通用");
  final String library,label;
  Backend(String library,String label){this.library="lib"+library+".so";this.label=label;}
 }
 private static boolean supportsFast(String lib)throws InterruptedException{
  if(fastAvailable!=null)return fastAvailable;
  Process p=null;
  try{
   p=new ProcessBuilder(lib+"/"+Backend.BASE.library,"--features").start();
   boolean ok=p.waitFor(3,TimeUnit.SECONDS)&&p.exitValue()==0;
   try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.US_ASCII))){
    return fastAvailable=ok&&"FAST".equals(r.readLine());
   }
  }catch(IOException e){return false;}
  finally{if(p!=null&&p.isAlive())p.destroyForcibly();}
 }
 private static Backend choose(Context c)throws InterruptedException{
  String lib=c.getApplicationInfo().nativeLibraryDir;
  if(!supportsFast(lib))return Backend.BASE;
  // V75 is not interchangeable with other Hexagon generations. Unknown SoCs
  // use the self-contained CPU binary, never the armv8.6-a HTP executable.
  boolean v75=(Build.VERSION.SDK_INT>=31&&"SM8650".equalsIgnoreCase(Build.SOC_MODEL))||
    (Build.VERSION.SDK_INT>=30&&"houji".equals(Build.DEVICE));
  if(v75&&!htpFailed&&!Models.cpuOnly(c)&&new File(lib,Backend.HTP.library).isFile())return Backend.HTP;
  return fastFailed?Backend.BASE:Backend.FAST;
 }
 static String current(String model){synchronized(state){return loaded(model)?worker.backend.label:"";}}
 static final class BackendFailure extends IOException {
  BackendFailure(String msg){super(msg);}
  BackendFailure(IOException e){super("朗读引擎启动或通信失败",e);}
 }
 static final class Capacity extends IOException {Capacity(){super("单段超出引擎容量，请换行拆句");}}
 static final String[] VOICES={"eric","ryan","ono_anna","dylan","sohee","uncle_fu","vivian","aiden","serena"};
 private static final class Worker {
  final String model;final Backend backend;volatile boolean ready;
  final Process process;final File wave;
  final BufferedReader replies;
  Worker(Context c,String model,Backend backend)throws IOException{
   this.model=model;this.backend=backend;
   File root=c.getFilesDir();new File(root,"out").mkdirs();
   String lib=c.getApplicationInfo().nativeLibraryDir;
   wave=new File(root,"out/ggml.wav");
   boolean htp=backend==Backend.HTP;
   ProcessBuilder b=new ProcessBuilder(lib+"/"+backend.library,Models.file(c,model+".gguf").getPath(),
     Models.file(c,Models.CODEC).getPath(),htp?"HTP0":"CPU").directory(root).redirectError(new File(root,htp?"last-ggml.log":"last-"+backend.library+".log"));
   java.util.Map<String,String> env=b.environment();
   if(htp){
    env.put("LD_LIBRARY_PATH",lib+":/vendor/lib64:/system/lib64");env.put("ADSP_LIBRARY_PATH",lib);
    env.put("GGML_HEXAGON_HOSTBUF","0");env.put("GGML_HEXAGON_OPPOLL","1");
    env.put("GGML_HEXAGON_NDEV","1");env.put("GGML_HEXAGON_NHVX","4");
   }
   env.put("QWEN3_TTS_VALIDATE_AUDIO","1");env.put("QWEN3_TTS_VALIDATE_LOGITS","1");
   try{process=b.start();}catch(IOException e){throw new BackendFailure(e);}
   replies=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8));
  }
  int request(Book owner,String text,String second,File dest,int id)throws Exception{
   if(wave.exists()&&!wave.delete())throw new IOException("无法写入录音");
   String response;
   try{
   OutputStream tx=process.getOutputStream();
   tx.write((id+" "+Models.SPEAKERS[owner.voice]+" "+(second==null?1:2)+(owner.style.isEmpty()?"\n":" style\n")).getBytes(StandardCharsets.US_ASCII));
   if(!owner.style.isEmpty()){tx.write(owner.style.getBytes(StandardCharsets.UTF_8));tx.write('\n');}
   tx.write(text.getBytes(StandardCharsets.UTF_8));tx.write('\n');
   if(second!=null){tx.write(second.getBytes(StandardCharsets.UTF_8));tx.write('\n');}
   tx.flush();
   response=replies.readLine();
   }catch(IOException e){throw new BackendFailure(e);}
   if(response==null||!response.startsWith("RB "+id+" "))throw new BackendFailure("朗读引擎已退出，请重试");
   String[] fields=response.split(" ");
   if(fields.length<3)throw new IOException("朗读引擎响应不完整，请重试");
   if("STYLE".equals(fields[2]))throw new IOException("请缩短朗读提示词后重试");
   if("LIMIT".equals(fields[2]))throw new Capacity();
   if(!"OK".equals(fields[2])||fields.length!=5)throw new IOException("合成未正常结束，请重试");
   int count=Integer.parseInt(fields[3]);
   int first=Integer.parseInt(fields[4]);
   if(count<1||wave.length()!=44L+3840L*count||first<1||first>count||(second==null)!=(first==count))throw new IOException("合成未正常结束，请重试");
   if(owner.cancelled||Thread.currentThread().isInterrupted())throw new InterruptedException();
   Os.rename(wave.getPath(),dest.getPath());
   return first;
  }
 }
 static void cancel(Book b){synchronized(state){if(active==b&&worker!=null)worker.process.destroyForcibly();}}
 static void trim(){synchronized(state){
  releaseAfterRequest=true;
  if(active==null&&worker!=null)worker.process.destroyForcibly();
 }}
 private static void discard()throws InterruptedException{
  if(worker==null)return;
  worker.process.destroyForcibly();
  if(!worker.process.waitFor(4,TimeUnit.SECONDS))throw new IllegalStateException("朗读引擎尚未退出，请重试");
  worker=null;
 }
  static boolean loaded(String model){synchronized(state){return !releaseAfterRequest&&worker!=null&&worker.ready&&model.equals(worker.model)&&worker.process.isAlive();}}
  static void preload(Context c,String model)throws Exception{execute(c,null,model,null,null,null);}
  static void render(Context c,Book owner,String text,File dest)throws Exception{render(c,owner,text,null,dest);}
  static int render(Context c,Book owner,String text,String second,File dest)throws Exception{
   return execute(c,owner,owner.model,text,second,dest);
  }
  private static synchronized int execute(Context c,Book owner,String model,String text,String second,File dest)throws Exception{
   if(!loaded(model))Models.verify(c,model);
   while(true){
    if(Thread.currentThread().isInterrupted()||(owner!=null&&owner.cancelled))throw new InterruptedException();
    Backend backend=choose(c);
    try{return attempt(c,owner,model,text,second,dest,backend);}
    catch(BackendFailure failure){
     if(Thread.currentThread().isInterrupted()||(owner!=null&&owner.cancelled))throw new InterruptedException();
     if(backend==Backend.BASE)throw failure;
     if(backend==Backend.HTP)htpFailed=true;else fastFailed=true;
    }
   }
  }
  private static int attempt(Context c,Book owner,String model,String text,String second,File dest,Backend backend)throws Exception{
   final Worker w;final int id;
   synchronized(state){
    if(owner!=null&&owner.cancelled)throw new InterruptedException();
   id=++serial;
   if(idle!=null)idle.cancel(false);
    if(worker!=null&&(releaseAfterRequest||worker.backend!=backend||!worker.model.equals(model)||!worker.process.isAlive()))discard();
    if(worker==null)worker=new Worker(c,model,backend);
   w=worker;active=owner;releaseAfterRequest=false;
  }
  ScheduledFuture<?> timeout=timers.schedule(()->{synchronized(state){
   if(active==owner&&serial==id)w.process.destroyForcibly();
   }},owner==null?60:(second!=null?2:1)*(backend==Backend.BASE?480:150),TimeUnit.SECONDS);
  boolean success=false;
  try{
    if(!w.ready){
     String reply;
     try{reply=w.replies.readLine();}catch(IOException e){throw new BackendFailure(e);}
     if(!"RB READY".equals(reply))throw new BackendFailure(backend.label+" 初始化失败，请检查可用内存和设备兼容性");
     w.ready=true;
    }
    int first=owner==null?0:w.request(owner,text,second,dest,id);success=true;return first;
   }catch(Capacity limit){success=true;throw limit;}
   catch(BackendFailure failure){
    synchronized(state){if(releaseAfterRequest)throw new IOException("模型已释放，请重试",failure);}
    throw failure;
   }
  finally{
   timeout.cancel(false);
   synchronized(state){
    active=null;
     if(!success||releaseAfterRequest||(owner!=null&&owner.cancelled))discard();
    else idle=timers.schedule(()->{synchronized(state){if(active==null&&serial==id)trim();}},3,TimeUnit.MINUTES);
   }
  }
 }
}
