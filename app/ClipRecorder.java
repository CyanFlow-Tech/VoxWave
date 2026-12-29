package cn.voxwave.local;

import android.media.*;
import android.media.projection.MediaProjection;
import android.os.SystemClock;
import android.view.Surface;
import java.io.*;
import java.nio.*;
import java.util.*;

/** One user-initiated take. Only playback PCM enters this pipeline. */
final class ClipRecorder {
 static final int RATE=48000, BLOCK=RATE/50, FPS=12;
 static final int LONG_EDGE=960, VIDEO_BITRATE=900000;
 interface Source {
  void attach(Surface surface,int width,int height) throws Exception;
  void detach();
 }
 final Source source;
 final File output;
 final int width,height;
 volatile boolean stop;
 volatile long started;
 ClipRecorder(Source source,File output,int w,int h){
  this.source=source;this.output=output;
  double s=Math.min(1,LONG_EDGE/(double)Math.max(w,h));
  width=Math.max(160,16*(int)Math.round(w*s/16));height=Math.max(160,16*(int)Math.round(h*s/16));
 }
 // A single click/pop must not trigger a take. Hold ten preceding 20 ms blocks.
 static final class Gate {
  final short[][] ring=new short[12][BLOCK];int next,count,hits;
  boolean accept(short[] pcm){
   System.arraycopy(pcm,0,ring[next],0,BLOCK);next=(next+1)%ring.length;count=Math.min(count+1,ring.length);
   long power=0;for(short v:pcm)power+=v*v;
   hits=power>BLOCK*48L*48L?hits+1:0;return hits>=2;
  }
  short[] at(int i){return ring[(next+ring.length-count+i)%ring.length];}
 }
 void record(MediaProjection projection) throws Exception {
  AudioPlaybackCaptureConfiguration cfg=new AudioPlaybackCaptureConfiguration.Builder(projection)
    .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
  AudioFormat format=new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
  AudioRecord input=new AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg).setAudioFormat(format)
    .setBufferSizeInBytes(RATE*4).build();
  try{
   input.startRecording();
   if(input.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("无法启动内部声音采集");
   long wait=SystemClock.elapsedRealtime();short[] pcm=new short[BLOCK];
   while(!stop){
    int n=0;
    while(n<BLOCK&&!stop){int got=input.read(pcm,n,BLOCK-n);if(got<=0)throw new IOException("内部声音采集中断");n+=got;}
    if(stop)break;
    push(pcm);
    long now=SystemClock.elapsedRealtime();
    if(started==0&&now-wait>=30000)break;
    if(started!=0&&now-started>=300000)break;
   }
   finish();
  }finally{
   try{input.release();}finally{release();}
  }
 }
 private final Gate gate=new Gate();
 private MediaCodec audio,video;
 private Surface surface;
 private MediaMuxer mux;
 private boolean writing,attached;
 private long samples,origin;
 void push(short[] pcm)throws Exception{
  if(started!=0){feed(pcm);return;}
  if(!gate.accept(pcm))return;
  started=SystemClock.elapsedRealtime();origin=System.nanoTime()/1000-gate.count*20000L;
  MediaFormat vf=MediaFormat.createVideoFormat("video/avc",width,height);
  vf.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
  vf.setInteger(MediaFormat.KEY_FRAME_RATE,FPS);vf.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER,FPS);
  vf.setInteger(MediaFormat.KEY_BIT_RATE,VIDEO_BITRATE);vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
  vf.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER,250000L);
  MediaCodecInfo hw=null;
  for(MediaCodecInfo info:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
   if(!info.isEncoder()||!info.isHardwareAccelerated())continue;
   if(Arrays.asList(info.getSupportedTypes()).contains("video/avc")&&info.getCapabilitiesForType("video/avc").isFormatSupported(vf)){hw=info;break;}
  }
  if(hw==null)throw new IOException("当前设备没有可用的硬件视频编码器");
  video=MediaCodec.createByCodecName(hw.getName());video.configure(vf,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
  surface=video.createInputSurface();video.start();
  MediaFormat af=MediaFormat.createAudioFormat("audio/mp4a-latm",RATE,1);
  af.setInteger(MediaFormat.KEY_BIT_RATE,96000);af.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
  audio=MediaCodec.createEncoderByType("audio/mp4a-latm");audio.configure(af,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);audio.start();
  mux=new MediaMuxer(output.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
  attached=true;source.attach(surface,width,height);
  for(int i=0;i<gate.count;i++)feed(gate.at(i));
 }
 private void feed(short[] pcm)throws Exception{
  int index;long deadline=SystemClock.elapsedRealtime()+2000;
  while((index=audio.dequeueInputBuffer(10000))<0){drain();if(SystemClock.elapsedRealtime()>deadline)throw new IOException("音频编码超时");}
  int size=pcm==null?0:pcm.length;
  if(size>0){ByteBuffer b=audio.getInputBuffer(index);b.clear();b.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm);}
  audio.queueInputBuffer(index,0,size*2,samples*1000000L/RATE,pcm==null?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
  samples+=size;drain();
 }
 private static class Packet {
  int track;ByteBuffer data;MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
 }
 private final ArrayList<Packet> pending=new ArrayList<>();
 private final int[] tracks={-1,-1};private final boolean[] ended=new boolean[2];
 private final long[] last={-1,-1};private long videoBase;
 private void drain()throws Exception{read(audio,0);read(video,1);}
 private void read(MediaCodec codec,int k)throws Exception{
  MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
  while(!ended[k]){
   int id=codec.dequeueOutputBuffer(info,0);
   if(id==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
    tracks[k]=mux.addTrack(codec.getOutputFormat());
    if(tracks[0]>=0&&tracks[1]>=0){mux.start();writing=true;for(Packet p:pending)mux.writeSampleData(p.track,p.data,p.info);pending.clear();}
    continue;
   }
   if(id<0)break;
   try{
    ended[k]=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
    if(info.size<=0||(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0)continue;
    ByteBuffer bytes=codec.getOutputBuffer(id);
    long t=info.presentationTimeUs;
    if(k==1){
     // Projection surfaces usually use CLOCK_MONOTONIC, some vendors reset it to zero.
     if(last[k]<0){long now=System.nanoTime()/1000;videoBase=Math.abs(now-t)<2000000?origin:t-(now-origin);t=0;}
     else t-=videoBase;
    }
    info.presentationTimeUs=last[k]=Math.max(last[k]+1,t);
    if(writing)mux.writeSampleData(tracks[k],bytes,info);
    else{
     if(pending.size()>180)throw new IOException("未收到完整音画，请检查来源应用");
     Packet p=new Packet();p.track=tracks[k];p.data=ByteBuffer.allocateDirect(info.size);p.data.put(bytes);p.data.flip();
     p.info.set(0,info.size,info.presentationTimeUs,info.flags);pending.add(p);
    }
   }finally{codec.releaseOutputBuffer(id,false);}
  }
 }
 void finish()throws Exception{
  if(started==0)throw new IOException("未检测到内部声音，来源应用可能限制录制");
  source.detach();attached=false;video.signalEndOfInputStream();feed(null);
  long limit=SystemClock.elapsedRealtime()+3000;
  while(!ended[0]||!ended[1]){drain();if(SystemClock.elapsedRealtime()>limit)throw new IOException("音画保存超时");SystemClock.sleep(4);}
  if(!writing||last[1]<0||last[0]<100000)throw new IOException("片段过短或没有画面");
  MediaCodec.BufferInfo tail=new MediaCodec.BufferInfo();
  long end=samples*1000000L/RATE;
  if(end>last[1]){tail.set(0,0,end,MediaCodec.BUFFER_FLAG_END_OF_STREAM);mux.writeSampleData(tracks[1],ByteBuffer.allocateDirect(1),tail);}
  mux.stop();
 }
 void release(){
  if(attached)try{source.detach();}catch(Exception ignored){}
  if(audio!=null)try{audio.release();}catch(Exception ignored){}
  if(video!=null)try{video.release();}catch(Exception ignored){}
  if(surface!=null)surface.release();
  if(mux!=null)try{mux.release();}catch(Exception ignored){}
 }
}
