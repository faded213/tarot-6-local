package studio.xingjian.tarot;
import android.app.Activity;
import org.json.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;

final class LocalEngine {
    static final long SIZE=2198473216L;
    static final String HASH="0722928b41fae86210ee2a78f1ba49c6eb682cd4d65ae5433d976e255ff336ca";
    final Activity host;
    final AtomicInteger gen;
    final DeepSeek ui;
    volatile Process process;
    LocalEngine(Activity h,AtomicInteger g,DeepSeek u){host=h;gen=g;ui=u;}
    void cancel(){Process p=process;if(p!=null)p.destroyForcibly();}
    void check(int t)throws InterruptedException{if(gen.get()!=t)throw new InterruptedException();}
    File unpack(int ticket)throws Exception{
        File dir=host.getNoBackupFilesDir(),dst=new File(dir,"sharp-"+HASH.substring(0,12)+".gguf");
        if(dst.length()==SIZE)return dst;
        File temp=File.createTempFile("model-",".part",dir);
        try{
            if(dir.getUsableSpace()<SIZE+100000000L)throw new IOException("请先释放至少 2.4 GB 手机存储空间。");
            byte[] buf=new byte[1024*1024];MessageDigest hash=MessageDigest.getInstance("SHA-256");
            try(FileOutputStream out=new FileOutputStream(temp)){
                for(int i=0;i<17;i++){
                    ui.post(ticket,"status","首次准备模型 · "+(i*100/17)+"%");
                    try(InputStream in=host.getAssets().open(String.format(Locale.ROOT,"weights/p%02d.dat",i),android.content.res.AssetManager.ACCESS_STREAMING)){
                        int n;while((n=in.read(buf))!=-1){check(ticket);out.write(buf,0,n);hash.update(buf,0,n);}
                    }
                }
                out.getFD().sync();
            }
            StringBuilder hex=new StringBuilder();for(byte b:hash.digest())hex.append(String.format(Locale.ROOT,"%02x",b&255));
            if(temp.length()!=SIZE||!HASH.contentEquals(hex))throw new IOException("模型校验失败，请检查安装包是否完整。");
            if(!temp.renameTo(dst))throw new IOException("模型文件保存失败，请检查可用空间。");
            return dst;
        }finally{if(temp.exists())temp.delete();}
    }
    String safe(String v){return v.replace("<|","＜|").replace("<think>","＜think＞").replace("</think>","＜/think＞").replace('\0',' ');}
    String turn(String role,String v){return "<|im_start|>"+role+"\n"+(role.equals("assistant")?"<think>\n\n</think>\n\n":"")+safe(v.trim())+"<|im_end|>\n";}
    String format(String json,boolean quick)throws Exception{
        JSONArray a=new JSONArray(json);
        String sys=turn("system",a.getJSONObject(0).getString("content")+(quick?"直接给出正文，禁止输出思考过程。":"简短核对牌位，内部思考控制在 100 字内，随后立即结束思考并回答。"));
        String last=turn("user",a.getJSONObject(a.length()-1).getString("content"))+"<|im_start|>assistant\n<think>\n"+(quick?"\n</think>\n\n":"");
        String history="";
        for(int i=a.length()-2;i>=2;i-=2){
            String pair=turn("user",a.getJSONObject(i-1).getString("content"))+turn("assistant",a.getJSONObject(i).getString("content"));
            if(history.length()+pair.length()+sys.length()+last.length()>3800)break;
            history=pair+history;
        }
        return sys+history+last;
    }
    static class Stream {
        final String[] tags={"<think>","</think>","<|","[end of text]","</s>"};
        boolean hidden,stop,limit;
        int count;
        String pending="";
        Stream(boolean quick){hidden=!quick;}
        String feed(String part){
            pending+=part;
            StringBuilder out=new StringBuilder();
            loop:while(!pending.isEmpty()&&!stop&&!limit){
                for(int i=0;i<tags.length;i++){
                    if(pending.startsWith(tags[i])){
                        pending=pending.substring(tags[i].length());
                        if(i<2)hidden=i==0;else stop=true;
                        continue loop;
                    }
                    if(tags[i].startsWith(pending))break loop;
                }
                if(pending.length()==1&&Character.isHighSurrogate(pending.charAt(0)))break;
                int cp=pending.codePointAt(0);
                pending=pending.substring(Character.charCount(cp));
                if(hidden){if(++count>=200)limit=true;}
                else out.appendCodePoint(cp);
            }
            return out.toString();
        }
    }
private static final String[] labels={"高通 NPU","Adreno GPU","CPU","CPU 兼容引擎"};
    private final long[] cool=new long[2];
    volatile String report="本次启动后尚未使用本地模型。";
    private StringBuilder trace;
    private void log(String line){trace.append(line).append('\n');report=trace.toString().trim();}
    private static long now(){return android.os.SystemClock.elapsedRealtime();}
    private static String reason(int code){
        switch(code){
            case 0:return "没有生成正文";
            case 10:return "原生库无法加载";
            case 11:return "CPU 库未注册";
            case 12:return "驱动库加载失败";
            case 13:return "驱动接口缺失";
            case 14:case 15:return "设备不可用";
            case 21:return "模型加载失败";
            case 22:return "输入过长或分词失败";
            case 23:return "上下文初始化失败";
            case 24:return "处理问题失败";
            case 25:case 26:return "生成中断";
            case 27:return "已到回答上限";
            case 30:return "推理进程已退出";
            case 31:return "未能连接推理服务";
            case 32:return "等待超时";
            case 34:return "兼容引擎参数异常";
            case 33:return "思考结束，改为直接回答";
            default:return "引擎异常";
        }
    }
    static class Session {
        final int ticket,k;
        final Stream stream;
        final String name;
        final long start=now();
        long progress=start,thinking,first;
        boolean shown;
        String stage="连接引擎";
        byte[] tail=new byte[0];
        Session(int t,int device,boolean quick){ticket=t;k=device;name=labels[k];stream=new Stream(quick);}
        int expired(long tick){
            if(!shown&&thinking!=0&&tick-thinking>=15000)return 33;
            if(shown)return tick-progress>60000||tick-start>=600000?32:0;
            long limit=k<2?60000:180000;
            return tick-start>=limit||tick-progress>=(k<2?45000:120000)?32:0;
        }
        String decode(byte[] data){
            byte[] all=Arrays.copyOf(tail,tail.length+data.length);
            System.arraycopy(data,0,all,tail.length,data.length);
            int end=all.length,i=end-1;
            while(i>=0&&(all[i]&192)==128)i--;
            if(i>=0){
                int c=all[i]&255;
                int needed=c<192?1:c<224?2:c<240?3:4;
                if(end-i<needed)end=i;
            }
            tail=Arrays.copyOfRange(all,end,all.length);
            return new String(all,0,end,java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    void status(Session s,String stage){
        s.stage=stage;report=trace.toString()+s.name+" · "+stage;
        if(!s.shown)ui.post(s.ticket,"status",s.name+" · "+stage);
    }
    int piece(Session s,String part){
        Stream stream=s.stream;
        String shown=stream.feed(part);
        if(stream.hidden&&stream.count>0){
            if(s.thinking==0)s.thinking=now();
            if(stream.count%10==0)status(s,"低强度思考 "+stream.count+"/200 字");
        }else s.thinking=0;
        if(!shown.isEmpty()&&(s.shown||!shown.trim().isEmpty())){
            if(!s.shown){s.first=now()-s.start;s.shown=true;s.stage="生成正文";}
            ui.post(s.ticket,"delta",shown);
        }
        if(stream.limit)return 33;
        return stream.stop?0:-1;
    }
    final class Link implements android.content.ServiceConnection{
        final java.util.concurrent.LinkedBlockingQueue<android.os.Message> q=new java.util.concurrent.LinkedBlockingQueue<>();
        volatile android.os.Messenger endpoint;
        volatile boolean closed;
        void fail(int code){q.offer(android.os.Message.obtain(null,7,code,0));}
        public void onServiceConnected(android.content.ComponentName n,android.os.IBinder binder){
            if(closed)return;
            endpoint=new android.os.Messenger(binder);
            q.offer(android.os.Message.obtain(null,8));
        }
        public void onServiceDisconnected(android.content.ComponentName n){fail(30);}
        public void onBindingDied(android.content.ComponentName n){fail(30);}
        public void onNullBinding(android.content.ComponentName n){fail(31);}
    }
    int nativeAttempt(Session s,File file,String prompt,boolean repeat)throws Exception{
        Class<?> cls=repeat?ReaderService.Retry.class:s.k==0?ReaderService.Npu.class:s.k==1?ReaderService.Gpu.class:ReaderService.class;
        Link link=new Link();
        android.os.Messenger reply=new android.os.Messenger(new android.os.Handler(android.os.Looper.getMainLooper(),m->{
            if(!link.closed)link.q.offer(android.os.Message.obtain(m));
            return true;
        }));
        if(!host.bindService(new android.content.Intent(host,cls),link,android.content.Context.BIND_AUTO_CREATE))return 31;
        try{
            boolean sent=false;
            while(true){
                check(s.ticket);
                int timeout=s.expired(now());if(timeout!=0)return timeout;
                android.os.Message m=link.q.poll(200,TimeUnit.MILLISECONDS);
                if(m==null)continue;
                s.progress=now();
                int n=m.arg1;
                switch(m.what){
                    case 8:
                        if(sent)return 30;
                        sent=true;
                        android.os.Message ask=android.os.Message.obtain(null,1,s.k,0);
                        ask.replyTo=reply;
                        ask.getData().putString("path",file.getPath());
                        ask.getData().putByteArray("input",prompt.getBytes("UTF-8"));
                        link.endpoint.send(ask);break;
                    case 1:status(s,"检测设备");break;
                    case 2:if(n%5==0||n==100)status(s,"加载模型 "+n+"%");break;
                    case 3:status(s,"准备上下文 · 输入 "+n+" 个 token");break;
                    case 4:status(s,"处理问题 "+(n*100/m.arg2)+"%");break;
                    case 5:status(s,"开始生成");break;
                    case 6:
                        int result=piece(s,s.decode(m.getData().getByteArray("bytes")));
                        if(result>=0)return result;
                        break;
                    case 7:return n;
                }
            }
        }finally{
            link.closed=true;
            try{if(link.endpoint!=null)link.endpoint.send(android.os.Message.obtain(null,99));}catch(Exception ignored){}
            host.unbindService(link);
        }
    }
    // Independent fallback for systems that restrict the native service.
    int compat(Session s,File file,String prompt)throws Exception{
        String lib=host.getApplicationInfo().nativeLibraryDir;
        ProcessBuilder pb=new ProcessBuilder(new File(lib,"libxingjian.so").getPath(),"-m",file.getPath(),"-c",prompt.length()>2600?"8192":"4096","-n","1600","-t","4","-tb","4","-b","256","-ub","128","-ngl","0","--no-warmup","-no-cnv","--no-display-prompt","--no-escape","--no-context-shift","--special","--color","off","--temp","0.58","-p",prompt);
        pb.directory(new File(lib));pb.environment().put("LD_LIBRARY_PATH",lib);
        pb.environment().put("HOME",host.getFilesDir().getPath());
        pb.environment().put("TMPDIR",host.getCacheDir().getPath());
        final Process p=process=pb.start();
        final AtomicInteger error=new AtomicInteger();
        Thread errors=new Thread(()->{
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(p.getErrorStream(),"UTF-8"))){
                String line;
                while((line=reader.readLine())!=null){
                    if(line.contains("CANNOT LINK EXECUTABLE"))error.set(10);
                    else if(line.contains("failed to load model"))error.set(21);
                    else if(line.contains("failed to allocate"))error.set(23);
                    else if(line.contains("invalid argument"))error.set(34);
                }
            }catch(Exception ignored){}
        });
        errors.setDaemon(true);errors.start();
        try{
            p.getOutputStream().close();status(s,"加载并处理问题");
            try(InputStream in=p.getInputStream()){
                byte[] b=new byte[2048];
                while(true){
                    check(s.ticket);
                    int timeout=s.expired(now());if(timeout!=0)return timeout;
                    if(in.available()==0&&p.isAlive()){Thread.sleep(60);continue;}
                    int n=in.read(b);
                    if(n<0)break;
                    s.progress=now();
                    int rc=piece(s,s.decode(Arrays.copyOf(b,n)));if(rc>=0)return rc;
                }
            }
            if(!p.waitFor(3,TimeUnit.SECONDS))return 32;
            errors.join(300);
            if(p.exitValue()==0)return 0;
            log("兼容引擎退出码 "+p.exitValue());
            return error.get()==0?30:error.get();
        }finally{
            if(p.isAlive())p.destroyForcibly();
            process=null;
        }
    }
    void run(int t,String data,boolean quick){
        trace=new StringBuilder();report="正在准备模型";
        try{
            check(t);File gguf=unpack(t);check(t);
            boolean repeat=false;
            int last=0;
            for(int k=0;k<4;k++){
                check(t);
                if(k<2&&cool[k]>now()){log(labels[k]+" · 暂停重试 "+((cool[k]-now())/1000+1)+" 秒");continue;}
                if(k==3)quick=true;
                String prompt=format(data,quick);
                Session s=new Session(t,k,quick);
                status(s,(trace.length()==0?"":"切换至")+(quick?"直接回答":"低强度思考"));
                int rc;
                try{rc=k==3?compat(s,gguf,prompt):nativeAttempt(s,gguf,prompt,repeat);}
                catch(InterruptedException e){throw e;}
                catch(Exception e){log(s.name+" · "+e.getClass().getSimpleName());rc=31;}
                check(t);
                last=rc;
                log(s.name+" · "+(s.shown?"首字 "+s.first+" ms":s.stage)+" · "+(s.shown&&rc==0?"完成":reason(rc)+" ["+rc+"]")+" · "+(now()-s.start)/1000+" 秒");
                if(s.shown){
                    ui.post(t,rc==0?"done":"error",rc==0?"":s.name+" · "+reason(rc)+"，已保留文字。");
                    return;
                }
                if(!quick&&(rc==33||s.stream.count>0)){
                    quick=true;repeat=true;k--;ui.post(t,"status","思考结束，切换为直接回答…");continue;
                }
                repeat=false;
                if(rc==22)break;
                if(k<2)cool[k]=now()+120000;
            }
            ui.post(t,"error","本地推理未完成 · "+reason(last)+"。可继续查看本页牌义。详情见设置 → 本地诊断。\n"+report);
        }catch(InterruptedException ignored){}
        catch(Exception e){log("准备失败 · "+e.getClass().getSimpleName());ui.post(t,"error",e instanceof IOException&&e.getMessage()!=null?e.getMessage():"本机准备失败，请检查存储空间。");}
    }
}

