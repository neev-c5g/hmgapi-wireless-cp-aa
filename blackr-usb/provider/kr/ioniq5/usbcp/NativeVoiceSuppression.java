package kr.ioniq5.usbcp;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ComponentName;
import android.app.ActivityManager;
import android.os.Message;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import hmgapi.hook.Points;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Suppresses new native-navigation voice requests only on CarPlay without a native route.
 * No shared NAV gain, sound settings, mixer ownership or vehicle chimes are changed.
 * An utterance already playing, or a WAV already admitted before connection, may finish. */
public final class NativeVoiceSuppression {
    static final String TTS="native_nav.call.play_tts",WAVE="native_nav.call.play_wave";
    static final String QUEUE="native_nav.tts_handler.message",STATUS="framework.dipo_manager.current_stat";
    private final ModContext mod;private final Context context;private final Method status;
    private final int[] counts=new int[3];private int logs;private boolean wasActive;
    private volatile boolean installed;
    private NativeVoiceSuppression(ModContext mod,Context context,Method status){this.mod=mod;this.context=context;this.status=status;}
    public static void install(ModContext mod,LoadedApp app){
        if(app.context==null||!"com.mnsoft.navi".equals(app.packageName))return;
        NativeVoiceSuppression gate=null;
        try {
            verify(app.classLoader,TTS,true,Void.TYPE,String.class,Integer.TYPE);
            verify(app.classLoader,WAVE,true,Void.TYPE,byte[].class,Integer.TYPE,Integer.TYPE);
            verify(app.classLoader,QUEUE,false,Void.TYPE,Message.class);
            Method status=verify(null,STATUS,false,Integer.TYPE);
            gate=new NativeVoiceSuppression(mod,app.context,status);gate.hooks(app.classLoader);gate.installed=true;
            gate.log("ready","none",0);
        }catch(Throwable unavailable){if(gate!=null)gate.installed=false;mod.log("USB_CP_NATIVE_VOICE event=unavailable kind=none count=0");}
    }
    private static Method verify(ClassLoader loader,String point,boolean isStatic,Class<?> result,Class<?>...params){
        Method method=Points.method(loader,point);
        if(method.getReturnType()!=result||Modifier.isStatic(method.getModifiers())!=isStatic
                ||!java.util.Arrays.equals(method.getParameterTypes(),params))throw new IllegalStateException();
        return method;
    }
    private void hooks(ClassLoader loader){
        mod.hook(loader,TTS,new MethodHook(){@Override protected void beforeHookedMethod(Param p){
            if(active()){suppressed(0,"tts");p.setResult(null);}
        }});
        mod.hook(loader,WAVE,new MethodHook(){@Override protected void beforeHookedMethod(Param p){
            // c.b(): type3 is a queue-cancel command, not a sound request; always preserve it.
            // Actual voice requests0/1/2/4 use NAVI; >=5 uses NAVI_SOUNDEFFECT.
            if(p.args.length==3&&p.args[1] instanceof Integer){int type=((Integer)p.args[1]).intValue();
                if((type==0||type==1||type==2||type==4)&&active()){suppressed(1,"wave");p.setResult(null);}}
        }});
        mod.hook(loader,QUEUE,new MethodHook(){@Override protected void beforeHookedMethod(Param p){
            // what=1 alone is playTTS; stop/binding/status messages retain the OEM path.
            if(p.args.length==1&&p.args[0] instanceof Message&&((Message)p.args[0]).what==1&&active()){
                suppressed(2,"tts_queue");p.setResult(null);}
        }});
    }
    private boolean active(){
        if(!installed||!mod.enabled())return false;
        try {
            Object manager=context.getSystemService("dipo");
            if(manager==null)return false;
            Object value=status.invoke(manager);
            if(!(value instanceof Integer))return false;
            int current=((Integer)value).intValue();
            if(current==1 && (!carPlayForeground() || !nativeRouteDefinitelyInactive())) return false;
            synchronized(this){
                if(current==1){wasActive=true;return true;}
                if(current==0&&wasActive){wasActive=false;log("restored","none",0);}
            }
        }catch(Throwable unknown){/* Unknown state preserves native voice and the original exception path. */}
        return false;
    }
    private boolean carPlayForeground(){
        try {
            ActivityManager am=(ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
            java.util.List<ActivityManager.RunningTaskInfo> tasks=am.getRunningTasks(1);
            ComponentName top=tasks.get(0).topActivity;
            return top!=null && "com.daudio.app.dipo".equals(top.getPackageName())
                    && "com.daudio.app.dipo.ui.DipoActivity".equals(top.getClassName());
        }catch(Throwable unknown){return false;}
    }
    private boolean nativeRouteDefinitelyInactive(){
        try {
            Intent state=context.registerReceiver(null,new IntentFilter("com.mnsoft.navi.action.Route_Guide_Status"));
            if(state==null || !state.hasExtra("ROUTE_GUIDE_STATE"))return false;
            int value=state.getIntExtra("ROUTE_GUIDE_STATE",-1);
            // OEM ModeManagerService: 0 no destination, 1 on destination, 2 finished.
            // 3 denotes route selection and is deliberately treated as unknown.
            return value==0 || value==2;
        }catch(Throwable unknown){return false;}
    }
    private synchronized void suppressed(int slot,String kind){
        int count=counts[slot];if(count<1000000)count=++counts[slot];
        if(count<=256&&(count&(count-1))==0)log("suppressed",kind,count);
    }
    private synchronized void log(String event,String kind,int count){
        if(logs>=32)return;logs++;
        mod.log("USB_CP_NATIVE_VOICE event="+event+" kind="+kind+" count="+count);
    }
}
