package cn.voxwave.local;
import android.app.Application;
import android.content.Context;

public final class ReaderApp extends Application {
 static String name(Context context){return context.getString(context.getApplicationInfo().labelRes);}
 @Override public void onTrimMemory(int level){
  super.onTrimMemory(level);
  if(level==TRIM_MEMORY_RUNNING_LOW||level==TRIM_MEMORY_RUNNING_CRITICAL||level>=TRIM_MEMORY_BACKGROUND)Engine.trim();
 }
 @Override public void onLowMemory(){super.onLowMemory();Engine.trim();}
}
