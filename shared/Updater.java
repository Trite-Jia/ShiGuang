package cn.home.shiguang.update;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.widget.Toast;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Only talks to the public repository. No NAS connection, login or cookies are reused. */
public final class Updater {
    static final String REPO="Trite-Jia/ShiGuang";
    static final long DAY=86400000L, HOUR=3600000L;
    static final int MAX_APK=32*1024*1024;
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    final Activity a;
    final Handler ui=new Handler(Looper.getMainLooper());
    final SharedPreferences prefs;
    final boolean admin;
    final String name,file;
    final PackageInfo installed;
    boolean active,busy,waiting;
    volatile boolean closed;
    AlertDialog progress;
    Release pending;
    final Runnable auto=()->check(false);

    public Updater(Activity activity){
        a=activity;admin=a.getPackageName().equals("cn.home.shiguang.admin");
        name=admin?"拾光管家":"拾光相册";file=admin?"Shiguang-Admin.apk":"Shiguang.apk";
        prefs=a.getSharedPreferences("app_updates",Context.MODE_PRIVATE);
        try{installed=a.getPackageManager().getPackageInfo(a.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);}
        catch(PackageManager.NameNotFoundException e){throw new IllegalStateException(e);}
    }
    public void resume(){
        active=true;
        if(waiting){
            waiting=false;
            if(!a.getPackageManager().canRequestPackageInstalls()){message("未允许安装，可稍后重新检查更新");return;}
            if(pending!=null)download(pending);
        }else ui.postDelayed(auto,2600);
    }
    public void pause(){active=false;ui.removeCallbacks(auto);}
    public void close(){
        closed=true;active=false;ui.removeCallbacksAndMessages(null);
        if(progress!=null)progress.dismiss();
    }
    boolean visible(){return active&&!closed&&!a.isFinishing()&&!a.isDestroyed();}
    void message(String s){if(visible())Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    public void settings(){
        String[] option={"打开应用时自动检查"};
        boolean[] enabled={prefs.getBoolean("enabled",true)};
        new AlertDialog.Builder(a).setTitle(name+" "+installed.versionName)
            .setMultiChoiceItems(option,enabled,(d,i,b)->prefs.edit().putBoolean("enabled",b).apply())
            .setPositiveButton("立即检查",(d,i)->check(true))
            .setNeutralButton("发布页",(d,i)->page()).setNegativeButton("关闭",null).show();
    }
    void page(){
        try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/"+REPO+"/releases")));}
        catch(ActivityNotFoundException e){message("请在浏览器打开 github.com/"+REPO);}
    }
    boolean recent(String key,long now,long interval){
        long delta=now-prefs.getLong(key,0L);
        return delta>=0&&delta<interval;
    }
    void check(boolean manual){
        if(!visible())return;
        if(busy){if(manual)message("正在检查或下载，请稍候");return;}
        long now=System.currentTimeMillis();
        if(!manual&&(!prefs.getBoolean("enabled",true)||recent("success",now,DAY)||recent("attempt",now,HOUR)))return;
        prefs.edit().putLong("attempt",now).apply();
        busy=true;if(manual)message("正在检查更新…");
        IO.execute(()->{
            try{
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                fetch("main","updates.json",out,32768);
                Release r=parse(new JSONObject(out.toString("UTF-8")));
                ui.post(()->{
                    busy=false;if(!visible())return;
                    if(!manual&&(!prefs.getBoolean("enabled",true)||!a.hasWindowFocus()))return;
                    prefs.edit().putLong("success",System.currentTimeMillis()).apply();
                    if(r.code<=installed.getLongVersionCode()){if(manual)message("当前已是最新版本");return;}
                    offer(r);
                });
            }catch(Exception e){ui.post(()->{busy=false;if(manual)error("无法读取 GitHub 版本信息，请检查网络或稍后重试。");});}
        });
    }
    static final class Release {
        final long code;final int size;final String tag,hash,version,notes;
        Release(String t,JSONObject j)throws Exception{
            tag=t;code=j.getLong("code");size=j.getInt("size");hash=j.getString("sha256");
            version=j.getString("version");notes=j.optString("notes","");
            if(code<=0||code>Integer.MAX_VALUE||size<=0||size>MAX_APK||
               !hash.matches("[0-9a-f]{64}")||!tag.matches("v[0-9]+(\\.[0-9]+){1,3}")||
               !version.matches("[0-9]+(\\.[0-9]+){1,3}")||notes.length()>360)throw new IOException();
        }
    }
    Release parse(JSONObject root)throws Exception{
        return new Release(root.getString("tag"),root.getJSONObject(a.getPackageName()));
    }
    void offer(Release r){
        new AlertDialog.Builder(a).setTitle(name+" "+r.version+" 可更新")
            .setMessage("当前版本 "+installed.versionName+"  ·  "+((r.size+1023)/1024)+" KB\n\n"+r.notes+
                (admin?"\n\n在服务器手机上安装时，相册服务会短暂重启。":"")+
                "\n\n从 GitHub 下载，校验通过后由系统确认安装。")
            .setPositiveButton("下载更新",(d,i)->download(r)).setNeutralButton("发布页",(d,i)->page())
            .setNegativeButton("稍后",null).show();
    }
    void error(String s){
        if(visible())new AlertDialog.Builder(a).setTitle("暂时无法更新").setMessage(s)
            .setPositiveButton("知道了",null).setNeutralButton("发布页",(d,i)->page()).show();
    }
    void download(Release r){
        if(busy||!visible())return;
        busy=true;pending=r;
        progress=new AlertDialog.Builder(a).setTitle("下载 "+name+" "+r.version)
            .setMessage("正在下载并核对安装包…").setCancelable(false).show();
        IO.execute(()->{
            File apk=UpdateFile.apk(a);
            try{
                if(!valid(apk,r)){
                    ByteArrayOutputStream out=new ByteArrayOutputStream();
                    fetch(r.tag,file,out,r.size);
                    File tmp=File.createTempFile("sg-update-",".apk",a.getCacheDir());
                    try{
                        try(FileOutputStream fos=new FileOutputStream(tmp)){out.writeTo(fos);}
                        if(!valid(tmp,r))throw new SecurityException();
                        if(!tmp.renameTo(apk))throw new IOException();
                    }finally{tmp.delete();}
                }
                ui.post(()->{finishDownload();if(visible())install();});
            }catch(Exception e){
                ui.post(()->{finishDownload();error(e instanceof SecurityException?
                    "安装包校验未通过，已阻止安装。请核对发布来源。":"无法下载更新，请检查网络和存储空间。");});
            }
        });
    }
    void finishDownload(){busy=false;if(progress!=null){progress.dismiss();progress=null;}}
    boolean valid(File f,Release r)throws Exception{
        if(!f.isFile()||f.length()!=r.size||r.code<=installed.getLongVersionCode())return false;
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(f)){
            byte[] b=new byte[65536];for(int n;(n=in.read(b))!=-1;)d.update(b,0,n);
        }
        StringBuilder hex=new StringBuilder();
        for(byte b:d.digest())hex.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        if(!hex.toString().equals(r.hash))return false;
        PackageInfo p=a.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(p==null||!installed.packageName.equals(p.packageName)||p.getLongVersionCode()!=r.code||
           !r.version.equals(p.versionName)||p.signingInfo==null||installed.signingInfo==null)return false;
        Signature[] from=installed.signingInfo.getApkContentsSigners(),to=p.signingInfo.getApkContentsSigners();
        return from!=null&&from.length>0&&Arrays.equals(from,to);
    }
    void install(){
        if(!a.getPackageManager().canRequestPackageInstalls()){
            new AlertDialog.Builder(a).setTitle("允许本次更新")
                .setMessage("安装包已通过校验。请允许"+name+"安装应用，返回后由系统确认更新。安装后可关闭该权限。")
                .setPositiveButton("前往设置",(d,i)->{
                    try{
                        waiting=true;
                        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));
                    }catch(RuntimeException e){waiting=false;error("请在系统设置里允许安装应用。");}
                }).setNegativeButton("取消",null).show();
            return;
        }
        try{
            Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateFile.uri(a),UpdateFile.MIME);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);a.startActivity(i);
        }catch(RuntimeException e){error("无法打开系统安装器，请从发布页下载安装包。");}
    }
    void fetch(String ref,String filename,ByteArrayOutputStream out,int limit)throws IOException{
        String[] urls={"https://api.github.com/repos/"+REPO+"/contents/apk/"+filename+"?ref="+ref,
            "https://raw.githubusercontent.com/"+REPO+"/"+ref+"/apk/"+filename};
        for(String url:urls){
            if(closed)throw new InterruptedIOException();
            HttpsURLConnection h=null;
            try{
                h=(HttpsURLConnection)new URL(url).openConnection();
                out.reset();h.setInstanceFollowRedirects(false);h.setUseCaches(false);
                h.setConnectTimeout(5500);h.setReadTimeout(12000);
                h.setRequestProperty("Accept","application/vnd.github.raw+json");
                h.setRequestProperty("User-Agent","ShiGuang-Android-Updater");
                if(h.getResponseCode()!=200||h.getContentLengthLong()>limit)continue;
                try(InputStream in=h.getInputStream()){
                    byte[] b=new byte[16384];
                    for(int n;(n=in.read(b))!=-1;){
                        if(closed||out.size()+n>limit)throw new IOException();
                        out.write(b,0,n);
                    }
                }
                if(out.size()>0)return;
            }catch(IOException ignored){}finally{if(h!=null)h.disconnect();}
        }
        throw new IOException();
    }
}
