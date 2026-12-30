package cn.voxwave.local;
import java.io.*;
import java.util.*;
import java.nio.file.Files;
import org.json.*;

final class Score {
  static String clean(String s){return s.toLowerCase(Locale.US).replaceAll("[^a-z]","");}
  static boolean link(String left,String right,int pause,int gap){
    return pause==0&&gap<100&&clean(left).matches(".*[bcdfghjklmnpqrstvwxyz]")&&clean(right).matches("[aeiou].*")&&!left.matches(".*[.,!?;:]$");
  }
 static final String WEAK=" a an the and or but to for of on in at as from with that you your he her she him we them us is are was were be have has can do does would could should it than ";
 static int bound(int x,int lo,int hi){return Math.max(lo,Math.min(hi,x));}
 static float[] audio(File file)throws IOException{
  byte[] raw=Files.readAllBytes(file.toPath());
  if(raw.length<44+5*480)throw new IOException("录音过短");
  float[] x=new float[(raw.length-44)/6];
  for(int i=0;i<x.length;i++){int k=44+i*6;for(int j=0;j<6;j+=2)x[i]+=(short)((raw[k+j]&255)|(raw[k+j+1]<<8))/3f;}
  return x;
 }
 static JSONObject pitch(JSONObject page,float[] x)throws JSONException{
  Pitch p=new Pitch(x);
  return page.put("pitchStep",10).put("pitch",new JSONArray(p.hz)).put("pitchOpacity",new JSONArray(p.opacity));
 }
 static boolean current(File cache){
  // The writer puts pitchStep first. Skip other fields without loading long curves into memory.
  try(android.util.JsonReader in=new android.util.JsonReader(new InputStreamReader(new FileInputStream(cache),"UTF-8"))){
   in.beginObject();
   while(in.hasNext()){
    if(in.nextName().equals("pitchStep"))return in.nextInt()==10;
    in.skipValue();
   }
  }catch(IOException|IllegalStateException|NumberFormatException ignored){}
  return false;
 }
 static void refresh(File cache,File wav)throws Exception{
  JSONObject saved=new JSONObject(Book.read(cache));
  JSONObject page=pitch(new JSONObject(),audio(wav));
  for(Iterator<String> it=saved.keys();it.hasNext();){String key=it.next();if(!page.has(key))page.put(key,saved.get(key));}
  Book.save(cache,page.toString());
 }
 static JSONArray review(String[] w, File asr)throws Exception{
  if(!asr.isFile())return null;
  String decoded=new String(Files.readAllBytes(asr.toPath()),"UTF-8").trim();
  String[] b=decoded.isEmpty()?new String[0]:decoded.split("\\s+");int n=w.length,m=b.length;
  int[][] dp=new int[n+1][m+1];for(int i=0;i<=n;i++)dp[i][0]=i;for(int j=0;j<=m;j++)dp[0][j]=j;
  for(int i=1;i<=n;i++)for(int j=1;j<=m;j++)dp[i][j]=clean(w[i-1]).equals(clean(b[j-1]))?dp[i-1][j-1]:1+Math.min(dp[i-1][j-1],Math.min(dp[i][j-1],dp[i-1][j]));
  JSONArray miss=new JSONArray();int i=n,j=m;
  while(i+j>0){if(i>0&&j>0&&clean(w[i-1]).equals(clean(b[j-1]))){i--;j--;continue;}
   miss.put(Math.max(0,i-1));if(i>0&&j>0&&dp[i][j]==dp[i-1][j-1]+1){i--;j--;}else if(i>0&&dp[i][j]==dp[i-1][j]+1)i--;else j--;}
  return miss;
 }
 static JSONObject make(File file,String text,boolean aligned,int gap)throws Exception{
  String[] w=text.split("\\s+");int n=w.length;
  float[] x=audio(file);int frames=x.length/80,ms=x.length/8;
  double[] rms=new double[frames];double peak=0;
  for(int t=0;t<frames;t++){double v=0;for(int i=0;i<80;i++){double a=x[80*t+i];v+=a*a;}rms[t]=Math.sqrt(v/80);peak=Math.max(peak,rms[t]);}
  int lo=0,hi=frames-1;double quiet=Math.max(16,peak*.024);
  while(lo<hi&&rms[lo]<quiet)lo++;while(hi>lo&&rms[hi]<quiet)hi--;
  if(hi<=lo)throw new IOException("录音没有检测到语音");
  ArrayList<int[]> silences=new ArrayList<>();int start=-1;
  for(int i=lo;i<=hi;i++){
   if(rms[i]<quiet){if(start<0)start=i;}else{if(start>=0&&i-start>=10)silences.add(new int[]{start*10,i*10});start=-1;}
  }
  int[] s=new int[n],e=new int[n],pa=new int[n];String base=file.getPath().replaceFirst("\\.wav$","");
  if(aligned)try{List<String> times=Files.readAllLines(new File(base+".words").toPath());if(times.size()!=n)throw new IOException();for(int i=0;i<n;i++){String[] p=times.get(i).split("\t");s[i]=Integer.parseInt(p[0]);e[i]=Integer.parseInt(p[1]);if(s[i]<0||e[i]<=s[i]||e[i]>ms+40||(i>0&&s[i]<s[i-1]))throw new IOException();}}catch(Exception ex){aligned=false;}
  if(!aligned){int total=0;for(String v:w)total+=2+clean(v).length();int used=0;for(int i=0;i<n;i++){s[i]=10*lo+(hi-lo)*10*used/total;used+=2+clean(w[i]).length();e[i]=10*lo+(hi-lo)*10*used/total;}}
  for(int[] p:silences){int best=-1,dist=Integer.MAX_VALUE;for(int i=0;i<n-1;i++){int d=Math.abs(e[i]+s[i+1]-p[0]-p[1]);if(d<dist){best=i;dist=d;}}
   if(best>=0&&dist<=(aligned?320:900)&&p[0]>s[best]&&p[1]<e[best+1]&&pa[best]<p[1]-p[0]){pa[best]=p[1]-p[0];e[best]=p[0];s[best+1]=p[1];}}
  double[] energy=new double[n];double mean=0;
  for(int i=0;i<n;i++){int a=bound(s[i]/10,0,hi),b=bound(e[i]/10,a+1,frames);double sum=0;for(int k=a;k<b;k++)sum+=rms[k]*rms[k];energy[i]=Math.sqrt(sum/(b-a))*Math.pow(b-a,.22);mean+=energy[i]/n;}
  JSONArray items=new JSONArray();
  for(int i=0;i<n;i++){String v=clean(w[i]);int stress=energy[i]>mean*1.17?1:WEAK.contains(" "+v+" ")&&energy[i]<mean? -1:0;
    boolean link=i+1<n&&link(w[i],w[i+1],pa[i],s[i+1]-e[i]);
   items.put(new JSONArray().put(w[i]).put(s[i]).put(e[i]).put(pa[i]).put(stress).put(link));}
  return pitch(new JSONObject(),x).put("words",items).put("ms",ms).put("gap",gap).put("aligned",aligned).put("review",review(w,new File(base+".asr"))).put("tail",ms-hi*10);
 }
}
