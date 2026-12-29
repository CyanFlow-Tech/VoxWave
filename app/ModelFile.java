package cn.voxwave.local;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.*;

/** The remote URL is replaceable; the local path, length and digest are not. */
final class ModelFile {
 static final String ROOT="https://modelscope.cn/models/mrqingchuan/ReadBeats-Models/resolve/master/";
 static final ModelFile SMALL=new ModelFile("06-q8","0.6B Q8","models/06-q8.gguf",1325191040L,"4900799491c8a7394748758e57be027c776e2a74e33ab8ac36af09a362c8e559");
 static final ModelFile LARGE=new ModelFile("17-q8","1.7B Q8","models/17-q8.gguf",2434826336L,"d57b066c0abc6a668674df938ada23565ed999f897eb4fafd273d46ea2443c96");
 static final ModelFile CODEC=new ModelFile("codec","共享解码器","models/qwen3-tts-tokenizer-f16-f16.gguf",374709408L,"37965961f12aae74a93489f6b21a049a056c1c8ab1a944e833358dc353378e96");
 static final ModelFile ALIGN=new ModelFile("align","逐词对齐模型","align.onnx",95286046L,"cd5040c147381580ed73258143dd8e0c28e800a09e74ee42ee2b3e8cb4d760a3");
 static final ModelFile[] ALL={SMALL,LARGE,CODEC,ALIGN};
 static ModelFile[] required(String id){
  if(!SMALL.id.equals(id)&&!LARGE.id.equals(id))throw new IllegalArgumentException();
  return new ModelFile[]{SMALL.id.equals(id)?SMALL:LARGE,CODEC,ALIGN};
 }
 final String id,title,path,sha,defaultUrl;
 final long size;
 ModelFile(String id,String title,String path,long size,String sha){
  this.id=id;this.title=title;this.path=path;this.size=size;this.sha=sha;defaultUrl=ROOT+path;
 }
 File target(File dir){return new File(dir,path);}
 File part(File dir){return new File(dir,path+".part");}
 boolean installed(File dir){return target(dir).length()==size;}
 long received(File dir){long n=part(dir).length();return n<=size?n:0;}
 static boolean validUrl(String s){
  try{
   URI u=new URI(s);int port=u.getPort();
   return s.length()<=4096&&"https".equalsIgnoreCase(u.getScheme())&&u.getHost()!=null
     &&u.getUserInfo()==null&&u.getFragment()==null&&port!=0&&port<=65535;
  }catch(Exception e){return false;}
 }
 interface Progress {void update(long bytes,boolean checking)throws InterruptedException;}
 boolean matches(File f,Progress p)throws Exception{
  if(f.length()!=size)return false;
  MessageDigest hash=MessageDigest.getInstance("SHA-256");
  try(InputStream in=new FileInputStream(f)){
   byte[] buf=new byte[1024*1024];int n;
   while((n=in.read(buf))!=-1){p.update(size,true);hash.update(buf,0,n);}
  }
  StringBuilder hex=new StringBuilder();
  for(byte b:hash.digest())hex.append(String.format(Locale.US,"%02x",b&255));
  return sha.equals(hex.toString());
 }
 private static final Pattern RANGE=Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
 private HttpURLConnection open(String address,long start)throws IOException{
  for(int i=0;i<8;i++){
   if(!validUrl(address))throw new IOException("下载地址需要使用 HTTPS");
   URL url=new URL(address);
   HttpURLConnection c=(HttpURLConnection)url.openConnection();
   c.setInstanceFollowRedirects(false);c.setUseCaches(false);
   c.setConnectTimeout(15000);c.setReadTimeout(20000);
   c.setRequestProperty("Accept-Encoding","identity");
   if(start>0)c.setRequestProperty("Range","bytes="+start+"-");
   try{
    int code=c.getResponseCode();
    if(code==200||code==206)return c;
    String to=c.getHeaderField("Location");
    if(!(code==301||code==302||code==303||code==307||code==308)||to==null)
     throw new IOException("服务器返回 HTTP "+code);
    address=new URL(url,to).toExternalForm();
   }catch(IOException|RuntimeException e){c.disconnect();throw e;}
   c.disconnect();
  }
  throw new IOException("下载地址重定向次数过多");
 }
 void fetch(File dir,String address,Progress p)throws Exception{
  File tmp=part(dir),dest=target(dir),parent=dest.getParentFile();
  if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("无法创建模型目录");
  if(tmp.length()>size&&!tmp.delete())throw new IOException("无法清理旧下载");
  long n=tmp.length();
  while(n<size){
   p.update(n,false);
   HttpURLConnection c=open(address,n);
   try{
    long end=size;
    if(c.getResponseCode()==206){
     Matcher range=RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
     if(!range.matches()||Long.parseLong(range.group(1))!=n||Long.parseLong(range.group(3))!=size)
      throw new IOException("服务器返回的续传位置不正确");
     end=Long.parseLong(range.group(2))+1;
     if(end<=n||end>size)throw new IOException("文件范围不正确");
    }else n=0; // A mirror ignoring Range must not be appended to an old prefix.
    long length=c.getContentLengthLong();
    if(length>=0&&length!=end-n)throw new IOException("文件大小不符，请检查下载地址");
    p.update(n,false);
    try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp,n!=0)){
     byte[] buf=new byte[128*1024];
     while(n<end){
      int read=in.read(buf,0,(int)Math.min(buf.length,end-n));
      if(read<0)throw new EOFException();
      out.write(buf,0,read);n+=read;p.update(n,false);
     }
     if(in.read()!=-1)throw new IOException("文件超出预期大小");
    }
   }finally{c.disconnect();}
  }
  p.update(size,true);
  if(!matches(tmp,p)){
   if(!tmp.delete())throw new IOException("无法清理校验失败的文件");
   throw new IOException("文件校验失败，请检查地址并重新下载");
  }
  p.update(size,true);
  if(!tmp.renameTo(dest))throw new IOException("无法保存模型文件");
 }
}
