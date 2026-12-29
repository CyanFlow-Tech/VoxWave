package cn.voxwave.local;

import java.util.*;
import java.util.regex.*;

/** Split a normalized English paragraph, without removing punctuation or reordering words. */
final class Sentences {
 private static final Pattern END=Pattern.compile("[.?!]+[’”\"')\\]]* +");
 private static final Pattern SHORT=Pattern.compile("(?i)(?:mr|mrs|ms|dr|prof|rev|sr|jr|st|vs|e\\.g|i\\.e|(?:[a-z]\\.)*[a-z])\\.");
 static boolean single(String text){return split(text).size()==1;}
 static List<String> split(String text){
  List<String> out=new ArrayList<>();Matcher m=END.matcher(text);int start=0;
  while(m.find()){
   int left=text.lastIndexOf(' ',m.start())+1;
   if(text.charAt(m.start())=='.'&&SHORT.matcher(text.substring(left,m.start()+1)).matches())continue;
   String part=text.substring(start,m.end()).trim();
   if(!part.matches(".*[a-zA-Z0-9].*"))continue;
   out.add(part);start=m.end();
  }
  String tail=text.substring(start).trim();
  if(!out.isEmpty()&&!tail.matches(".*[a-zA-Z0-9].*")){
   int last=out.size()-1;out.set(last,(out.get(last)+" "+tail).trim());
  }else out.add(tail);
  return out;
 }
}
