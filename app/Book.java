package cn.voxwave.local;
import android.content.*;
import android.system.Os;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.security.MessageDigest;
import org.json.*;

final class Book {
 final File dir;final int voice;final String text;final List<String> parts=new ArrayList<>();
 volatile int ready,rendered;volatile boolean cancelled,running;volatile String error="";
 static String read(File f)throws IOException{return new String(Files.readAllBytes(f.toPath()),"UTF-8");}
 static void save(File f,String data)throws Exception{File tmp=new File(f+".new");Files.write(tmp.toPath(),data.getBytes("UTF-8"));Os.rename(tmp.getPath(),f.getPath());}
  final String model,style;
  final long[] pairMs,pairAudioMs;
  final List<Integer> paragraphs=new ArrayList<>();
  int paragraphCount;
  int completed(int count){return count==parts.size()?paragraphCount:paragraphs.get(count)-1;}
 volatile long started,firstReadyMs;
  volatile int current;
  final BitSet fresh=new BitSet();
  Book(File parent,String raw,int v,String model,String instruction)throws Exception{
   if(!Models.valid(model))throw new IOException("未知模型");
   style=Models.LARGE.equals(model)&&instruction!=null?instruction.replaceAll("[\\r\\n\\t]+"," ").trim():"";
   if(style.length()>160)throw new IOException("朗读提示词最多 160 字");
   this.model=model;
  text=raw.trim();voice=v;if(v<0||v>=Engine.VOICES.length||!text.matches("(?s).*[a-zA-Z].*"))throw new IOException("请输入英文稿件");
  String prefix="ggml-b2-v1/"+model+"/";
  if(!style.isEmpty())prefix+="style-v1/"+style.length()+"/"+style+"/";
  StringBuilder key=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest((prefix+voice+"/"+text).getBytes("UTF-8")))key.append(String.format(Locale.US,"%02x",b&255));
  dir=new File(parent,key.toString());
  for(String para:text.split("[\\r\\n]+")){
   String line=para.replaceAll("[\\s\\u00a0]+"," ").trim();if(line.isEmpty())continue;
   paragraphCount++;
   if(!line.matches(".*[a-zA-Z0-9].*"))throw new IOException("请检查第 "+paragraphCount+" 段：没有英文或数字");
   paragraphs.add(paragraphCount);parts.add(line);
  }
  pairMs=new long[parts.size()];pairAudioMs=new long[parts.size()];dir.mkdirs();
  while(ready<parts.size()&&json(ready).isFile()&&wav(ready).isFile())ready++;rendered=ready;
 }
 File wav(int i){return new File(dir,i+".wav");}File json(int i){return new File(dir,i+".json");}
 void refreshPitch(){
  for(int i=0;i<ready;i++)if(!Score.current(json(i))){ready=i;break;}
 }
 void stop(){cancelled=true;Engine.cancel(this);}
 void work(Context c)throws Exception{
  long begin=android.os.SystemClock.elapsedRealtime();
  ExecutorService synth=Executors.newSingleThreadExecutor();Future<Long> next=null;
  try{if(ready<parts.size())next=launch(synth,c,ready);
   while(!cancelled&&ready<parts.size()){
    int i=ready;long elapsed=next.get();if(cancelled)break;rendered=i+1;
    if(i+1<parts.size())next=launch(synth,c,i+1);
    if(elapsed==0&&json(i).isFile()){
     if(!Score.current(json(i)))Score.refresh(json(i),wav(i));
     ready=i+1;continue;
    }
    long a=android.os.SystemClock.elapsedRealtime();
    boolean ok=Align.run(wav(i),parts.get(i),new File(c.getFilesDir(),"align.onnx"));
    long b=android.os.SystemClock.elapsedRealtime();
    JSONObject page=Score.make(wav(i),parts.get(i),ok,0);
    page.put("alignMs",b-a).put("scoreMs",android.os.SystemClock.elapsedRealtime()-b);
    if(pairMs[i]>0){page.put("pairMs",pairMs[i]).put("pairAudioMs",pairAudioMs[i]);fresh.set(i);}
    else if(elapsed>0){page.put("synthMs",elapsed);fresh.set(i);}
    save(json(i),page.toString());ready=i+1;
    if(i==0)firstReadyMs=android.os.SystemClock.elapsedRealtime()-begin;
   }
  }finally{synth.shutdownNow();Engine.cancel(this);synth.awaitTermination(4,TimeUnit.SECONDS);}
 }
 Future<Long> launch(ExecutorService pool,Context c,int i){return pool.submit(()->{
  if(cancelled)throw new InterruptedException();if(wav(i).isFile())return 0L;
  if(dir.getUsableSpace()<150000000)throw new IOException("手机存储空间不足");
  current=paragraphs.get(i);long start=android.os.SystemClock.elapsedRealtime();started=start;
  try{
   if(i+1<parts.size()&&!wav(i+1).exists()&&Sentences.single(parts.get(i))&&Sentences.single(parts.get(i+1))){
    try{
     renderPair(c,i);
     pairMs[i]=pairMs[i+1]=android.os.SystemClock.elapsedRealtime()-start;
     pairAudioMs[i]=pairAudioMs[i+1]=(wav(i).length()+wav(i+1).length()-88)/48;
     return pairMs[i];
    }catch(Engine.Capacity limit){/* Retry each paragraph with the normal splitting guard. */}
   }
   renderParagraph(c,parts.get(i),wav(i));return android.os.SystemClock.elapsedRealtime()-start;
  }
  finally{started=0;}});}

 // The native pair is one WAV. Preserve original paragraph boundaries for alignment and export.
 void renderPair(Context c,int i)throws Exception{
  File both=new File(dir,"pair.tmp"),a=new File(dir,"first.tmp"),b=new File(dir,"second.tmp");
  try{
   int bytes=Engine.render(c,this,parts.get(i),parts.get(i+1),both)*3840;
   try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(both)))){
    byte[] header=new byte[44];in.readFully(header);
    writeClip(in,header,a,bytes);writeClip(in,header,b,(int)both.length()-44-bytes);
   }
   if(cancelled)throw new InterruptedException();
   Os.rename(a.getPath(),wav(i).getPath());Os.rename(b.getPath(),wav(i+1).getPath());
  }finally{both.delete();a.delete();b.delete();}
 }
 static void writeClip(DataInputStream in,byte[] header,File dest,int bytes)throws IOException{
  java.nio.ByteBuffer h=java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN);
  h.putInt(4,bytes+36);h.putInt(40,bytes);
  try(OutputStream out=new BufferedOutputStream(new FileOutputStream(dest))){
   out.write(header);byte[] buf=new byte[65536];
   while(bytes>0){int n=Math.min(bytes,buf.length);in.readFully(buf,0,n);out.write(buf,0,n);bytes-=n;}
  }
 }

 // Only called after a real capacity failure. Prefer a sentence boundary near the middle.
 static int boundary(String line){
  int best=-1,rank=0,mid=line.length()/2;
  for(int i=line.indexOf(' ');i>0;i=line.indexOf(' ',i+1)){
   String word=line.substring(line.lastIndexOf(' ',i-1)+1,i);
   int r=word.matches(".*[.?!][’”\"')]*$")&&!word.matches("(?i)(?:mr|mrs|ms|dr|prof|e\\.g|i\\.e|[a-z])\\.")?3:
         word.matches(".*[,;:—][’”\"')]*$")?2:word.matches("(?i)and|but|or|because|when|while|although|which")?1:0;
   int cut=r==1?i-word.length()-1:i;
   if(r>0&&cut>0&&(r>rank||r==rank&&Math.abs(cut-mid)<Math.abs(best-mid))){rank=r;best=cut;}
  }
  return best;
 }
 void renderParagraph(Context c,String line,File target)throws Exception{
  ArrayDeque<String> pending=new ArrayDeque<>(Sentences.split(line));
  List<File> clips=new ArrayList<>();File joined=new File(target+".joining");
  try{
   while(!pending.isEmpty()){
    if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedException();
    String part=pending.removeFirst(),second=pending.pollFirst();
    boolean whole=clips.isEmpty()&&pending.isEmpty();
    File file=whole?target:new File(target+".part"+clips.size());
    try{
     try{Engine.render(c,this,part,second,file);}
     catch(Engine.Capacity limit){
      if(second==null)throw limit;
      pending.addFirst(second);whole=false;file=new File(target+".part"+clips.size());
      Engine.render(c,this,part,file);
     }
    }
    catch(Engine.Capacity limit){
     int cut=boundary(part);
     if(cut<1){cut=part.lastIndexOf(' ',part.length()/2);if(cut<1)cut=part.indexOf(' ');}
     if(cut<1)throw limit;
     pending.addFirst(part.substring(cut+1));pending.addFirst(part.substring(0,cut));continue;
    }
    if(whole)return;
    clips.add(file);
   }
   join(new FileOutputStream(joined),clips);
   if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedException();
   Os.rename(joined.getPath(),target.getPath());
  }finally{for(File clip:clips)clip.delete();joined.delete();}
 }
 void export(OutputStream stream,int count)throws IOException{
  List<File> clips=new ArrayList<>();for(int i=0;i<count;i++)clips.add(wav(i));join(stream,clips);
 }
 static void join(OutputStream stream,List<File> clips)throws IOException{
  long bytes=0;for(File clip:clips)bytes+=clip.length()-44;
  if(bytes>0xffffffffL-36)throw new IOException("音频超过 WAV 格式容量");
  try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(stream))){byte[] buffer=new byte[65536];
   for(int i=0;i<clips.size();i++)try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(clips.get(i))))){
    byte[] head=new byte[44];in.readFully(head);if(i==0){java.nio.ByteBuffer h=java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN);h.putInt(4,(int)(36+bytes));h.putInt(40,(int)bytes);out.write(head);}
    int n;while((n=in.read(buffer))>0)out.write(buffer,0,n);
   }
  }
 }
}
