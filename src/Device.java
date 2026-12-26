package studio.xingjian.tarot;
import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import android.hardware.biometrics.*;
import android.util.Base64;
import android.print.*;
import java.io.*;
import java.util.concurrent.*;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.JSONObject;

public final class Device {
 android.media.SoundPool pool;
 final int[] sounds=new int[4];
 @JavascriptInterface public void sound(int k){
  if(k>=0&&k<4)a.runOnUiThread(()->{if(pool!=null)pool.play(sounds[k],.52f,.52f,1,0,1f);});
 }
 final Activity a;
 final WebView w;
 final SharedPreferences cfg;
 final ExecutorService io=Executors.newSingleThreadExecutor();
 byte[] pending;
 String task;
 boolean waiting,checking;
 ValueCallback<android.net.Uri[]> files;
 Device(Activity h,WebView web){
  a=h;w=web;cfg=a.getSharedPreferences("access",0);
  try{
   pool=new android.media.SoundPool.Builder().setMaxStreams(3).setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
   String[] ids={"shuffle","draw","flip","ready"};
   for(int k=0;k<4;k++)sounds[k]=pool.load(a,a.getResources().getIdentifier(ids[k],"raw",a.getPackageName()),1);
  }catch(Exception ignored){}
  w.setWebChromeClient(new WebChromeClient(){
    public boolean onShowFileChooser(WebView v,ValueCallback<android.net.Uri[]> cb,FileChooserParams p){
     if(files!=null)files.onReceiveValue(null);files=cb;waiting=true;
     try{a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),81);}
     catch(Exception e){files=null;waiting=false;cb.onReceiveValue(null);}return true;
    }
  });
  secure();if(locked())w.setVisibility(View.INVISIBLE);
 }
 void secure(){
  if(locked()||cfg.getBoolean("hide",false))a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
  else a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
 }
 @JavascriptInterface public boolean locked(){return cfg.contains("lock");}
 @JavascriptInterface public boolean hidden(){return cfg.getBoolean("hide",false);}
 @JavascriptInterface public void hide(boolean b){a.runOnUiThread(()->{cfg.edit().putBoolean("hide",b).apply();secure();});}
 void toast(String t){a.runOnUiThread(()->Toast.makeText(a,t,Toast.LENGTH_SHORT).show());}
 void js(String s){if(!a.isDestroyed())w.evaluateJavascript(s,null);}
 @JavascriptInterface public void tap(){a.runOnUiThread(()->w.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY));}
 void leave(){if(locked()&&!waiting)w.setVisibility(View.INVISIBLE);}
 void enter(){if(locked()&&w.getVisibility()!=View.VISIBLE&&!checking&&!waiting)auth(this::unlock);}
 void unlock(){w.setVisibility(View.VISIBLE);}
 void abort(){if(w.getVisibility()!=View.VISIBLE)a.finish();}
 void auth(Runnable success){
  if(checking)return;checking=true;
  if(cfg.contains("pin")){pin(false,success);return;}
  int types=BiometricManager.Authenticators.BIOMETRIC_WEAK|BiometricManager.Authenticators.DEVICE_CREDENTIAL;
  BiometricPrompt prompt=new BiometricPrompt.Builder(a).setTitle("星笺塔罗 · 身份验证").setAllowedAuthenticators(types).build();
  prompt.authenticate(new CancellationSignal(),a.getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r){checking=false;unlock();success.run();}
    public void onAuthenticationError(int c,CharSequence s){checking=false;toast(s.toString());abort();}
  });
 }
 void pin(boolean setup,Runnable ok){
  EditText e=new EditText(a);e.setHint("6 至 16 位数字");e.setInputType(18);
  AlertDialog d=new AlertDialog.Builder(a).setTitle(setup?"设置独立密码 · 忘记后无法找回":"输入星笺密码").setView(e)
   .setPositiveButton("确认",null).setNegativeButton("取消",(x,i)->{checking=false;abort();}).setCancelable(false).create();
  d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.show();
  d.getButton(-1).setOnClickListener(v->{
    String s=e.getText().toString();
    if(!s.matches("[0-9]{6,16}")){e.setError("请填写 6 至 16 位数字");return;}
    d.getButton(-1).setEnabled(false);
    io.execute(()->{
     try{
      byte[] salt=new byte[16];if(setup)new SecureRandom().nextBytes(salt);else salt=Base64.decode(cfg.getString("salt",""),2);
      byte[] key=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(s.toCharArray(),salt,310000,256)).getEncoded();
      if(setup)cfg.edit().putString("lock","pin").putString("pin",Base64.encodeToString(key,2)).putString("salt",Base64.encodeToString(salt,2)).commit();
      if(setup||MessageDigest.isEqual(key,Base64.decode(cfg.getString("pin",""),2))){
       a.runOnUiThread(()->{d.dismiss();checking=false;unlock();ok.run();});return;
      }
      Thread.sleep(1500);
     }catch(Exception ex){toast("无法完成验证");}
     a.runOnUiThread(()->{d.getButton(-1).setEnabled(true);e.setError("请重试");});
    });
  });
 }
 @JavascriptInterface public void lock(int mode){a.runOnUiThread(()->{
  Runnable done=()->{secure();js("settings()");};
  if(locked()){auth(()->{cfg.edit().remove("lock").remove("pin").remove("salt").apply();done.run();});}
  else if(mode==1)auth(()->{cfg.edit().putString("lock","device").apply();done.run();});
  else if(mode==2)pin(true,done);
 });}
 @JavascriptInterface public void exportFile(String name,String mime,String data){
  a.runOnUiThread(()->{
   if(waiting)return;
   try{
    pending=Base64.decode(data,Base64.DEFAULT);waiting=true;
    a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE,name),82);
   }catch(Exception e){waiting=false;pending=null;toast("保存不可用");}
  });
 }
 void result(int id,int rc,Intent data){
  if(id!=81&&id!=82)return;
  waiting=false;
  if(id==81){if(files!=null)files.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(rc,data));files=null;return;}
  final byte[] b=pending;pending=null;
  if(rc!=Activity.RESULT_OK||data==null||b==null)return;
  io.execute(()->{try(OutputStream out=a.getContentResolver().openOutputStream(data.getData(),"wt")){out.write(b);toast("已保存");}catch(Exception ex){toast("未能保存文件");}});
 }
 void destroy(){if(pool!=null){pool.release();pool=null;}io.shutdownNow();}
}
