package cn.voxwave.local;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.webkit.*;
import java.io.*;
import java.util.*;
import org.json.*;

final class ClipPlayer {
 static File folder(Context c){return new File(c.getNoBackupFilesDir(),"original-clips");}
 static File clip(Context c,String id){
  if(id==null||!id.matches("clip-[0-9]{13}\\.mp4"))return null;
  File f=new File(folder(c),id);return f.isFile()?f:null;
 }
 static String list(Context c){
  JSONArray entries=new JSONArray();String[] ids=folder(c).list();if(ids==null)return "[]";
  Arrays.sort(ids,Collections.reverseOrder());
  for(String id:ids){File f=clip(c,id);if(f!=null)try{
   entries.put(new JSONObject().put("id",id).put("bytes",f.length()).put("date",f.lastModified()).put("scored",OriginalScore.cache(f).isFile()));
  }catch(JSONException ignored){}}
  return entries.toString();
 }
 // Only allow captured videos; never expose arbitrary paths to the page.
 static String poster(Context c,String id){
  File f=clip(c,id);if(f==null)return "";
  MediaMetadataRetriever reader=new MediaMetadataRetriever();Bitmap frame=null;
  try{
   reader.setDataSource(f.getPath());
   frame=reader.getFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST);
   if(frame==null)return "";
   ByteArrayOutputStream jpeg=new ByteArrayOutputStream();
   if(!frame.compress(Bitmap.CompressFormat.JPEG,90,jpeg))return "";
   return "data:image/jpeg;base64,"+android.util.Base64.encodeToString(jpeg.toByteArray(),android.util.Base64.NO_WRAP);
  }catch(RuntimeException ignored){return "";}
  finally{if(frame!=null)frame.recycle();try{reader.release();}catch(Exception ignored){}}
 }
 static String chunk(Context c,String id,int offset){
  File f=clip(c,id);
  if(f==null||offset<0||offset>=f.length())return "";
  try(RandomAccessFile in=new RandomAccessFile(f,"r")){
   byte[] bytes=new byte[(int)Math.min(192*1024,in.length()-offset)];
   in.seek(offset);in.readFully(bytes);return android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP);
  }catch(IOException ignored){return "";}
 }
 static void bind(WebView web){
  web.getSettings().setMediaPlaybackRequiresUserGesture(false);
  // Never paint WebView's stretched play bitmap while loading the first frame.
  web.setWebChromeClient(new WebChromeClient(){
   public Bitmap getDefaultVideoPoster(){return Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888);}
  });
  web.setWebViewClient(new WebViewClient(){
   public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
  });
 }
}
