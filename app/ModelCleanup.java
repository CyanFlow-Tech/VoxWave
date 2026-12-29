package cn.voxwave.local;

import java.io.*;
import java.util.*;

/** Only app-managed model files are eligible. Never take a path from the WebView. */
final class ModelCleanup {
 static final class Item {
  final ModelFile spec;
  final File file;
  final boolean partial;
  final long bytes,modified;
  boolean selected;
  Item(ModelFile spec,File file,boolean partial){
   this.spec=spec;this.file=file;this.partial=partial;
   bytes=file.length();modified=file.lastModified();
  }
  String label(){return spec.title+(partial?" · 未完成":"")+"  "+size(bytes);}
 }
 final List<Item> items=new ArrayList<>();
 private final File dir;
 ModelCleanup(File dir){
  this.dir=dir;
  for(ModelFile f:ModelFile.ALL){
   if(f.target(dir).isFile())items.add(new Item(f,f.target(dir),false));
   if(f.part(dir).isFile())items.add(new Item(f,f.part(dir),true));
  }
 }
 static String size(long n){
  if(n>=1000000000L)return String.format(Locale.US,"%.2f GB",n/1e9);
  if(n>=1000000)return String.format(Locale.US,"%.1f MB",n/1e6);
  return n>=1000?n/1000+" KB":n+" B";
 }
 long selectedBytes(){long n=0;for(Item i:items)if(i.selected)n+=i.bytes;return n;}
 boolean removes(ModelFile f){
  for(Item i:items)if(i.selected&&!i.partial&&i.spec==f)return true;
  return false;
 }
 String problem(){
  boolean any=false;
  for(Item i:items)if(i.selected)any=true;
  if(!any)return "请先选择要清理的文件";
  if(removes(ModelFile.CODEC)||removes(ModelFile.ALIGN)){
   for(ModelFile f:new ModelFile[]{ModelFile.SMALL,ModelFile.LARGE})
    if(f.installed(dir)&&!removes(f))return "保留的 "+f.title+" 仍需共享组件，请取消勾选解码器和逐词对齐模型";
  }
  return "";
 }
 void deleteSelected()throws IOException{
  String issue=problem();if(!issue.isEmpty())throw new IOException(issue);
  File root=dir.getCanonicalFile();
  for(Item i:items)if(i.selected){
   File expected=i.partial?i.spec.part(root):i.spec.target(root);
   if(!expected.equals(i.file.getCanonicalFile())||!i.file.isFile()||i.bytes!=i.file.length()||i.modified!=i.file.lastModified())
    throw new IOException("模型文件已变化，请重新选择");
  }
  for(Item i:items)if(i.selected&&!i.file.delete())throw new IOException("未能删除 "+i.spec.title+"，请重新查看清理列表");
 }
}
