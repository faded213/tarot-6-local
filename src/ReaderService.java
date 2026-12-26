package studio.xingjian.tarot;
import android.app.Service;
import android.content.Intent;
import android.os.*;
import java.util.concurrent.atomic.AtomicBoolean;

// Each backend runs in its own app-private process. No WebView or network access here.
public class ReaderService extends Service {
    public static final class Npu extends ReaderService {}
    public static final class Gpu extends ReaderService {}
    public static final class Retry extends ReaderService {}
    private final AtomicBoolean busy=new AtomicBoolean();
    private Messenger receiver;
    private int percent=-1;
    private native int readCards(String dir,String file,byte[] input,int k);
    private void exitWorker(){
        if((getPackageName()+":").length()<android.app.Application.getProcessName().length()
            &&android.app.Application.getProcessName().startsWith(getPackageName()+":reader"))
            android.os.Process.killProcess(android.os.Process.myPid());
    }
    public void event(int what,int n,int total,byte[] data){
        if(what==2){if(n==percent)return;percent=n;}
        Message m=Message.obtain(null,what,n,total);
        if(data!=null)m.getData().putByteArray("bytes",data);
        try{receiver.send(m);}catch(RemoteException e){exitWorker();}
    }
    public IBinder onBind(Intent intent){
        return new Messenger(new Handler(Looper.getMainLooper(),msg->{
            if(msg.what==99){exitWorker();return true;}
            if(!busy.compareAndSet(false,true))return true;
            receiver=msg.replyTo;
            final Bundle b=msg.getData();
            final int device=msg.arg1;
            new Thread(()->{
                int code=10;
                try{
                    System.loadLibrary("reader");
                    code=readCards(getApplicationInfo().nativeLibraryDir,b.getString("path"),b.getByteArray("input"),device);
                }catch(UnsatisfiedLinkError e){code=10;}
                 catch(Throwable e){code=29;}
                event(7,code,0,null);
            },"Xingjian-inference").start();
            return true;
        })).getBinder();
    }
    public boolean onUnbind(Intent intent){exitWorker();return false;}
}
