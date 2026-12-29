package cn.home.shiguang.update;

import android.content.*;
import android.content.pm.*;
import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** The foreground and scheduled checks share one serialized, verified APK cache. */
final class UpdateSource {
    static final String REPO="Trite-Jia/ShiGuang";
    static final long HOUR=3600000L, DAY=24*HOUR;
    static final int MAX_APK=32*1024*1024;
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    final Context a;
    final SharedPreferences prefs;
    final boolean admin;
    final String name,file;
    final PackageInfo installed;
    volatile boolean closed;
    UpdateSource(Context context){
        a=context.getApplicationContext();
        admin=a.getPackageName().equals("cn.home.shiguang.admin");
        name=admin?"拾光管家":"拾光相册";file=admin?"Shiguang-Admin.apk":"Shiguang.apk";
        prefs=a.getSharedPreferences("app_updates",Context.MODE_PRIVATE);
        try{installed=a.getPackageManager().getPackageInfo(a.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);}
        catch(PackageManager.NameNotFoundException e){throw new IllegalStateException(e);}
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

    boolean enabled(){return prefs.getBoolean("enabled",true);}
    boolean snoozed(Release r){
        long elapsed=System.currentTimeMillis()-prefs.getLong("promptTime",0);
        return prefs.getLong("promptCode",0)==r.code&&elapsed>=0&&elapsed<DAY;
    }
    void guard(boolean manual)throws InterruptedIOException{
        if(closed||(!manual&&!enabled()))throw new InterruptedIOException();
    }
    // Foreground can present an already verified background download even offline.
    Release cached(boolean manual)throws Exception{
        String raw=prefs.getString("ready",null);
        if(raw==null)return null;
        Release r;
        try{r=parse(new JSONObject(raw));}catch(Exception e){r=null;}
        if(r==null||r.code<=installed.getLongVersionCode()){
            prefs.edit().remove("ready").apply();
            UpdateFile.apk(a).delete();
            UpdateJob.dismiss(a);
            return null;
        }
        if(!manual&&snoozed(r))return null;
        if(valid(UpdateFile.apk(a),r))return r;
        prefs.edit().remove("ready").apply();
        UpdateJob.dismiss(a);
        return null;
    }
    Release prepare(boolean manual,boolean foreground)throws Exception{
        guard(manual);
        Release ready=cached(manual);
        if(foreground&&ready!=null&&!manual)return ready;
        if(foreground&&!manual){
            long elapsed=System.currentTimeMillis()-prefs.getLong("lastCheckV2",0);
            if(elapsed>=0&&elapsed<60000)return null;
        }
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        String raw;
        Release r;
        try{
            fetch("main","updates.json",out,32768);
            raw=out.toString("UTF-8");
            r=parse(new JSONObject(raw));
        }catch(Exception error){
            if(ready!=null)return ready;
            throw error;
        }
        guard(manual);
        if(ready!=null&&ready.code>=r.code)return ready;
        if(r.code<=installed.getLongVersionCode()||(!manual&&snoozed(r))){
            prefs.edit().putLong("lastCheckV2",System.currentTimeMillis()).apply();
            return null;
        }
        File apk=UpdateFile.apk(a);
        if(!valid(apk,r)){
            out.reset();
            fetch(r.tag,file,out,r.size);
            guard(manual);
            File tmp=File.createTempFile("sg-update-",".apk",a.getCacheDir());
            try{
                try(FileOutputStream fos=new FileOutputStream(tmp)){out.writeTo(fos);}
                if(!valid(tmp,r))throw new SecurityException();
                guard(manual);
                if(!tmp.renameTo(apk))throw new IOException();
            }finally{tmp.delete();}
        }
        prefs.edit().putString("ready",raw).putLong("lastCheckV2",System.currentTimeMillis()).apply();
        return r;
    }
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
