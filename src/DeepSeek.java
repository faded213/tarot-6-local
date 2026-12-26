package studio.xingjian.tarot;

import android.app.*;
import android.os.*;
import android.content.*;
import android.webkit.*;
import android.util.Base64;
import android.text.InputType;
import android.widget.*;
import android.view.*;
import android.security.keystore.*;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import org.json.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class DeepSeek {
    private static final String ALIAS="xingjian.deepseek.v1";
    private static final String API="https://api.deepseek.com/chat/completions";
    private final Activity host;
    private final WebView web;
    private final SharedPreferences pref;
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private volatile HttpsURLConnection conn;
    private final AtomicInteger generation=new AtomicInteger();
    private final AtomicBoolean busy=new AtomicBoolean();
    private final LocalEngine local;
    DeepSeek(Activity h, WebView v){
        local=new LocalEngine(h,generation,this);
        host=h; web=v; pref=h.getSharedPreferences("deepseek",Context.MODE_PRIVATE);
    }
    private SecretKey secret(boolean create) throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(ALIAS))return (SecretKey)ks.getKey(ALIAS,null);
        if(!create)throw new IllegalStateException();
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    private void store(String token)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE,secret(true));
        String data=Base64.encodeToString(c.doFinal(token.getBytes("UTF-8")),Base64.NO_WRAP);
        if(!pref.edit().putString("value",data).putString("iv",Base64.encodeToString(c.getIV(),Base64.NO_WRAP)).commit())throw new IOException();
    }
    private String token()throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,secret(false),new GCMParameterSpec(128,Base64.decode(pref.getString("iv",""),Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(pref.getString("value",""),Base64.NO_WRAP)),"UTF-8");
    }
    @JavascriptInterface public boolean configured(){ return pref.contains("value"); }
    private void changed(){web.evaluateJavascript("window.keyChanged && keyChanged()",null);}
    @JavascriptInterface public void configure(){
        host.runOnUiThread(()->{
            if(host.isFinishing()||host.isDestroyed())return;
            EditText input=new EditText(host);
            input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            input.setSingleLine(true);input.setHint("sk-…");
            int pad=(int)(24*host.getResources().getDisplayMetrics().density);
            AlertDialog.Builder builder=new AlertDialog.Builder(host).setTitle("DeepSeek API Key")
                .setMessage("请粘贴自己的官方密钥。密钥加密保存在本机，只用于向 api.deepseek.com 发出请求。")
                .setView(input).setNegativeButton("取消",null).setPositiveButton("保存",null);
            if(configured())builder.setNeutralButton("移除密钥",(d,i)->{cancel();pref.edit().clear().apply();changed();});
            AlertDialog dlg=builder.create();
            dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dlg.show();
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                String value=input.getText().toString().trim();
                if(!value.matches("[!-~]{10,512}")){input.setError("请检查密钥是否完整，不能含空格或换行");return;}
                try{store(value);input.setText("");dlg.dismiss();changed();}
                catch(Exception e){input.setError("加密保存失败，请检查设备安全设置");}
            });
        });
    }
    @JavascriptInterface public void cancel(){
        generation.incrementAndGet();local.cancel();busy.set(false);
        final HttpsURLConnection c=conn;
        if(c!=null)new Thread(c::disconnect).start();
    }
    @JavascriptInterface public String diagnostics(){return local.report;}
    void close(){cancel();executor.shutdownNow();}
    void post(int ticket,String kind,String text){
        if(ticket!=generation.get())return;
        final String value=JSONObject.quote(text).replace("\u2028","\\u2028").replace("\u2029","\\u2029");
        host.runOnUiThread(()->{
            if(!host.isDestroyed()&&ticket==generation.get()){
                if(kind.equals("done")||kind.equals("error"))busy.set(false);
                web.evaluateJavascript("window.onCloud && onCloud('"+kind+"',"+value+")",null);
            }
        });
    }
    @JavascriptInterface public boolean ask(String model,String messages){
        boolean offline="local".equals(model)||"quick".equals(model);
        if(!offline&&!"deepseek-flash".equals(model)&&!"deepseek-v4-pro".equals(model))return false;
        if((!offline&&!configured())||messages==null||messages.length()>60000||!busy.compareAndSet(false,true))return false;
        int ticket=generation.incrementAndGet();
        if(offline)executor.execute(()->local.run(ticket,messages,"quick".equals(model)));
        else executor.execute(()->request(ticket,model,messages));return true;
    }
    private void request(int ticket,String model,String messages){
        if(ticket!=generation.get())return;
        String key;
        try{key=token();}catch(Exception e){post(ticket,"error","密钥无法读取，请在设置中重新保存。");return;}
        HttpsURLConnection c=null;
        try{
            JSONObject body=new JSONObject();
            body.put("model","deepseek-v4-pro".equals(model)?model:"deepseek-flash");
            body.put("messages",new JSONArray(messages)).put("stream",true).put("max_tokens",2400);
            body.put("thinking",new JSONObject().put("type","disabled"));
            byte[] bytes=body.toString().getBytes("UTF-8");
            c=(HttpsURLConnection)new URL(API).openConnection();conn=c;
            if(ticket!=generation.get())return;
            c.setRequestMethod("POST");c.setDoOutput(true);c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);c.setConnectTimeout(15000);c.setReadTimeout(90000);
            c.setRequestProperty("Authorization","Bearer "+key);
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            c.setRequestProperty("Accept","text/event-stream");c.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            int code=c.getResponseCode();
            if(code!=200){
                String msg=code==401?"密钥无效，请重新填写。":code==402?"DeepSeek 账户余额不足。":code==429?"请求过于频繁，请稍后再试。":code==403?"服务拒绝请求，请检查账号权限。":code==400||code==422?"请求参数不被接受，请缩短内容或切换模型。":"服务暂时不可用，请稍后再试。";
                post(ticket,"error",msg+" ("+code+")");return;
            }
            boolean received=false,complete=false;long flush=0;
            StringBuilder chunk=new StringBuilder();
            try(BufferedReader in=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"))){
                String line;
                while(ticket==generation.get()&&(line=in.readLine())!=null){
                    if(!line.startsWith("data:"))continue;
                    String data=line.substring(5).trim();
                    if("[DONE]".equals(data)){complete=true;break;}
                    if(data.isEmpty())continue;
                    JSONObject packet=new JSONObject(data);
                    if(packet.has("error"))throw new IOException();
                    JSONArray choices=packet.optJSONArray("choices");if(choices==null||choices.length()==0)continue;
                    JSONObject choice=choices.getJSONObject(0),delta=choice.optJSONObject("delta");
                    if(delta!=null&&!delta.isNull("content")){
                        String piece=delta.optString("content","");
                        if(!piece.isEmpty()){chunk.append(piece);received=true;}
                    }
                    if("stop".equals(choice.optString("finish_reason")))complete=true;
                    if("length".equals(choice.optString("finish_reason")))chunk.append("\n（已达单次输出上限，可继续追问。）");
                    if(chunk.length()>0&&SystemClock.elapsedRealtime()-flush>80){
                        post(ticket,"delta",chunk.toString());chunk.setLength(0);flush=SystemClock.elapsedRealtime();
                    }
                }
            }
            if(chunk.length()>0)post(ticket,"delta",chunk.toString());
            if(!received||!complete)post(ticket,"error","回复为空或连接中断，请重试。");
            else post(ticket,"done","");
        }catch(java.net.SocketTimeoutException e){post(ticket,"error","连接超时，请稍后重试。");}
        catch(Exception e){post(ticket,"error","未能取得完整回复，请检查网络后再试。");}
        finally{if(c!=null)c.disconnect();if(conn==c)conn=null;}
    }
}
