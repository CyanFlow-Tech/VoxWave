package cn.voxwave.local;

import android.content.*;
import android.media.*;
import java.io.*;
import java.nio.*;
import org.json.*;

/** MP4 remains the playback source. PCM exists only while calculating a score. */
final class OriginalScore {
 final File clip,cache;
 volatile boolean running,cancelled,ready;
 volatile String error="";
 volatile int percent;
 OriginalScore(File f){clip=f;cache=cache(f);ready=cache.isFile()&&cache.length()>0;}
 static File cache(File f){return new File(f.getPath()+".score1");}
 void progress(int value)throws InterruptedException{if(cancelled)throw new InterruptedException();percent=value;}
 String status(){try{
  int count=ready?1:0;
  return new JSONObject().put("clip",clip.getName()).put("percent",percent).put("total",1).put("ready",count)
    .put("completed",count).put("paragraphs",1).put("busy",running).put("cancel",cancelled).put("error",error).toString();
 }catch(JSONException e){return "{}";}}
  String page(){try{return ready?Book.read(cache):"";}catch(Exception e){ready=false;error="请重新分析片段";return "";}}
  // One transcript token per measured interval. Only spelling and adjacent joins change.
  String editWord(String id,int index,String expected,String text){
   String stale=JSONObject.quote("原声片段已变化，请重新打开");
   if(!ready||running||!clip.getName().equals(id)||!clip.isFile())return stale;
   if(text==null||text.length()>64||!text.matches("[\\p{L}\\p{N}]+(?:['’.-][\\p{L}\\p{N}]+)*['’]?"))
    return JSONObject.quote("请输入一个单词，不能包含空格");
   try{
    JSONObject score=new JSONObject(Book.read(cache));JSONArray words=score.getJSONArray("words");
    if(!score.optBoolean("original")||index<0||index>=words.length())return stale;
    JSONArray word=words.getJSONArray(index);
    if(!word.getString(0).equals(expected))return stale;
    word.put(0,text);
    JSONArray joins=new JSONArray();
    for(int i=Math.max(0,index-1);i<=index;i++){
     JSONArray left=words.getJSONArray(i),right=words.optJSONArray(i+1);
     boolean link=right!=null&&Score.link(left.getString(0),right.getString(0),left.getInt(3),right.getInt(1)-left.getInt(2));
     left.put(5,link);joins.put(link);
    }
    Book.save(cache,score.toString());return joins.toString();
   }catch(Exception e){return JSONObject.quote("保存失败，请重试");}
  }
 void work(Context c)throws Exception{
  File wav=File.createTempFile("original-",".wav",c.getCacheDir());
  File words=new File(wav.getPath().replaceFirst("\\.wav$",".words"));
  try{
   decode(wav);progress(8);
   // Reuse the corrected transcript, word timings and pauses when upgrading an old score.
   if(cache.isFile()&&cache.length()>0){
    progress(90);Score.refresh(cache,wav);ready=true;percent=100;return;
   }
   String text=Align.transcribe(wav,new File(c.getFilesDir(),"align.onnx"),this);
   progress(90);
   JSONObject score=Score.make(wav,text,true,0);
   if(!score.getBoolean("aligned"))throw new IOException("无法定位原声单词");
   score.put("review",new JSONArray()).put("para",1).put("paraEnd",true).put("original",true);
   progress(98);
   Book.save(cache,score.toString());ready=true;percent=100;
  }finally{wav.delete();words.delete();}
 }
 // All voxwave recordings are AAC mono, 48 kHz. Convert to the same 24 kHz
 // mono PCM layout used by Score, preserving the leading audio delay in the MP4.
 private void decode(File wav)throws Exception{
  MediaExtractor ex=new MediaExtractor();MediaCodec codec=null;
  try(RandomAccessFile out=new RandomAccessFile(wav,"rw")){
   ex.setDataSource(clip.getPath());MediaFormat fmt=null;
   for(int i=0;i<ex.getTrackCount();i++){
    MediaFormat f=ex.getTrackFormat(i);
    if("audio/mp4a-latm".equals(f.getString(MediaFormat.KEY_MIME))){fmt=f;ex.selectTrack(i);break;}
   }
   if(fmt==null)throw new IOException("片段中没有录音");
   codec=MediaCodec.createDecoderByType("audio/mp4a-latm");codec.configure(fmt,null,null,0);codec.start();
   MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();boolean eos=false;
   out.seek(44);int channels=1,idle=0;byte[] buf=new byte[8192];
   for(;;){
    progress(2);
    if(!eos){int index=codec.dequeueInputBuffer(2000);if(index>=0){
     ByteBuffer input=codec.getInputBuffer(index);input.clear();int n=ex.readSampleData(input,0);
     if(n<0){codec.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);eos=true;}
     else{codec.queueInputBuffer(index,0,n,ex.getSampleTime(),0);ex.advance();}
    }}
    int id=codec.dequeueOutputBuffer(info,5000);
    if(id==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
     MediaFormat f=codec.getOutputFormat();channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
     if(f.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=48000||channels<1||channels>2||
       (f.containsKey(MediaFormat.KEY_PCM_ENCODING)&&f.getInteger(MediaFormat.KEY_PCM_ENCODING)!=AudioFormat.ENCODING_PCM_16BIT))throw new IOException("录音格式不支持");
    }
    if(id<0){if(++idle>600)throw new IOException("音轨解码超时");continue;}
    idle=0;
    try{
     if(info.size>0){
      if(out.getFilePointer()==44&&info.presentationTimeUs>0&&info.presentationTimeUs<2000000)out.seek(44+2*(info.presentationTimeUs*24/1000));
      ShortBuffer pcm=codec.getOutputBuffer(id).order(ByteOrder.nativeOrder()).asShortBuffer();int n=0;
      while(pcm.remaining()>=2*channels){
       int sum=0;for(int j=0;j<2*channels;j++)sum+=pcm.get();sum/=2*channels;
       buf[n++]=(byte)sum;buf[n++]=(byte)(sum>>8);
       if(n==buf.length){out.write(buf);n=0;}
      }
      out.write(buf,0,n);if(out.getFilePointer()>305*48000+44)throw new IOException("原声片段过长");
     }
    }finally{codec.releaseOutputBuffer(id,false);}
    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)break;
   }
   int size=(int)out.length()-44;if(size<4800)throw new IOException("原声片段太短");
   ByteBuffer header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
   header.putInt(0x46464952).putInt(36+size).putInt(0x45564157).putInt(0x20746d66).putInt(16).putShort((short)1).putShort((short)1)
    .putInt(24000).putInt(48000).putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(size);
   out.seek(0);out.write(header.array());
  }finally{ex.release();if(codec!=null)codec.release();}
 }
}
