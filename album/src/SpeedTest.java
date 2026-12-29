package cn.home.shiguang;

import android.app.AlertDialog;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class SpeedTest {
    static final int SIZE=8<<20;
    final Main a;
    final Nas api;
    final byte[] block=new byte[131072];
    volatile boolean stopped;
    volatile HttpsURLConnection current;
    AlertDialog progress;

    SpeedTest(Main activity){a=activity;api=a.nas;}
    void offer(){
        new AlertDialog.Builder(a).setTitle("局域网测速")
            .setMessage("通过 Wi-Fi 向 A97 上传和下载各 8 MiB 测试数据。写盘测试会在 A97 创建并清理 8 MiB 临时文件，不读取相册内容。")
            .setPositiveButton("开始测速",(d,i)->start()).setNegativeButton("取消",null).show();
    }
    void start(){
        if(BackupJob.running.get()){a.toast("请等备份结束或暂停后再测速");return;}
        progress=new AlertDialog.Builder(a).setTitle("局域网测速").setMessage("连接 A97…")
            .setNegativeButton("取消",(d,i)->cancel()).setOnCancelListener(d->cancel()).show();
        a.io.execute(this::run);
    }
    void cancel(){
        stopped=true;
        HttpsURLConnection h=current;
        if(h!=null)a.io.execute(h::disconnect);
    }
    void guard()throws IOException{if(stopped||a.isDestroyed())throw new InterruptedIOException();}
    void step(String text){a.ui.post(()->{if(!stopped&&!a.isDestroyed())progress.setMessage(text);});}
    JSONObject request(String name)throws Exception{
        guard();
        HttpsURLConnection h=api.side("/speed/"+name);current=h;
        try{
            guard();h.setReadTimeout(30000);
            if(name.equals("download")){
                Nas.check(h);
                try(InputStream in=h.getInputStream()){
                    int n,total=0;
                    while((n=in.read(block))!=-1){guard();total+=n;if(total>SIZE)throw new IOException();}
                    if(total!=SIZE)throw new EOFException();
                }
                return null;
            }
            int size=name.equals("upload")?SIZE:0;
            h.setDoOutput(true);h.setFixedLengthStreamingMode(size);
            h.setRequestProperty("Content-Type","application/octet-stream");
            try(OutputStream out=h.getOutputStream()){
                for(int i=0;i<size;i+=block.length){guard();out.write(block);}
            }
            JSONObject r=new JSONObject(new String(Nas.read(h,4096),StandardCharsets.UTF_8));
            if(r.optInt("bytes")!=SIZE)throw new IOException();
            return r;
        }finally{current=null;h.disconnect();}
    }
    long time(String name)throws Exception{
        long t=System.nanoTime();request(name);return Math.max(1,System.nanoTime()-t);
    }
    String rate(long ns){return String.format(Locale.ROOT,"%.2f MiB/s",8e9/ns);}
    void run(){
        String result="";
        try{
            request("ping");
            step("测量往返延迟…");
            double sum=0,diff=0,last=0;
            for(int i=0;i<6;i++){
                double ms=time("ping")/1e6;sum+=ms;
                if(i>0)diff+=Math.abs(ms-last);
                last=ms;
            }
            result=String.format(Locale.ROOT,"往返延迟  %.1f ms\n延迟抖动  %.1f ms\n",sum/6,diff/5);
            step("测试上传速度…");
            result+="上传到 A97  "+rate(time("upload"))+"\n";
            step("测试下载速度…");
            result+="从 A97 下载  "+rate(time("download"))+"\n";
            step("测试 A97 写盘速度…");
            result+="A97 写盘  "+rate(request("write").getLong("ns"))+
                "\n\n上传和下载使用内存数据，包含 HTTPS 开销。实际备份还需要读取文件和校验内容。";
        }catch(Exception e){
            int code=e instanceof Nas.Fail?((Nas.Fail)e).code:-1;
            result+=code==404?"请先将 A97 拾光管家更新至 2.0.6 或更高版本":code==429?
                "A97 正在传输或刚测过速，请稍后重试":Nas.hint(e);
        }
        String message=result;
        a.ui.post(()->{
            if(stopped||a.isDestroyed()||a.isFinishing())return;
            progress.dismiss();
            if(a.nas==api)new AlertDialog.Builder(a).setTitle("局域网测速").setMessage(message)
                .setPositiveButton("知道了",null).show();
        });
    }
}
