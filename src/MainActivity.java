package studio.xingjian.tarot;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import android.view.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends Activity {
    private Device dev;
    @Override protected void onStop(){dev.leave();super.onStop();}
    @Override protected void onResume(){super.onResume();dev.enter();}
    @Override protected void onActivityResult(int id,int rc,android.content.Intent data){super.onActivityResult(id,rc,data);dev.result(id,rc,data);}
    private WebView web; private DeepSeek ai;
    private static final String LOCAL="https://xingjian.invalid/";
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(0xff121024);
        getWindow().setNavigationBarColor(0xff121024);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xff121024));
        web=new WebView(this);
        web.setBackgroundColor(0xff121024);
        android.widget.FrameLayout root=new android.widget.FrameLayout(this);
        root.addView(web);
        if(android.os.Build.VERSION.SDK_INT>=35) {
            root.setOnApplyWindowInsetsListener((v,i)->{
                android.graphics.Insets s=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                v.setPadding(s.left,s.top,s.right,s.bottom);
                return i;
            });
        }
        WebSettings s=web.getSettings();
        s.setBlockNetworkLoads(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        dev=new Device(this,web);web.addJavascriptInterface(dev,"Device");ai=new DeepSeek(this,web);web.addJavascriptInterface(ai,"NativeAI");web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                String url=r.getUrl().toString();
                if(url.startsWith(LOCAL)){
                    String f=url.substring(LOCAL.length());
                    if(f.matches("images/[a-z0-9-]+[.](png|jpg)")){ try{return new WebResourceResponse(f.endsWith("jpg")?"image/jpeg":"image/png",null,getAssets().open(f));}catch(IOException ignored){} }
                    if(Arrays.asList("index.html","app.js","deck.js","art.js","style.css","library.js","layout.js","roles.js","extra.js","cloud.js","features.js","night.css").contains(f)){
                        String type=f.endsWith("js")?"application/javascript":f.endsWith("css")?"text/css":"text/html";
                        try{return new WebResourceResponse(type,"UTF-8",getAssets().open(f));}
                        catch(IOException ignored){}
                    }
                }
                return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
            }
        });
        setContentView(root);
        web.loadUrl(LOCAL+"index.html");
    }
    @Override public void onBackPressed(){
        web.evaluateJavascript("typeof back==='function' && back()", result->{
            if(!"true".equals(result)) finish();
        });
    }
    @Override protected void onDestroy(){dev.destroy();ai.close();web.destroy();super.onDestroy();}
}
