package cn.home.shiguang;
import android.content.*;
import cn.home.shiguang.link.HomeLink;
import android.net.*;
import android.util.Base64;
import android.security.keystore.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.*;
import java.security.KeyStore;
import java.net.*;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

final class Nas {
    final HomeLink link;
    static final String ALIAS="shiguang-login-v1";
    static final int B64=Base64.NO_WRAP;
    final String user,auth,root;
    final Context ctx;
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("home",0);}
    static SecretKey secret() throws Exception {
        KeyStore s=KeyStore.getInstance("AndroidKeyStore");s.load(null);
        if(s.containsAlias(ALIAS))return (SecretKey)s.getKey(ALIAS,null);
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    Nas(Context c,String u,String pw){
        this(c,u,pw,HomeLink.saved(c));
    }
    private Nas(Context c,String u,String pw,HomeLink chosen){
        link=chosen==null?HomeLink.original():chosen;
        ctx=c.getApplicationContext(); user=u; root=u.equals("manager")?"/":"/"+u+"/";
        auth="Basic "+Base64.encodeToString((u+":"+pw).getBytes(StandardCharsets.UTF_8),B64);
    }
    static synchronized void save(Context c,String u,String pass,HomeLink link)throws Exception{
        HomeLink current=HomeLink.saved(c);
        if(current==null||!current.identity().equals(link.identity()))throw new IOException();
        Cipher v=Cipher.getInstance("AES/GCM/NoPadding");v.init(Cipher.ENCRYPT_MODE,secret());
        v.updateAAD((u+"|"+link.identity()).getBytes(StandardCharsets.UTF_8));
        String data=Base64.encodeToString(v.doFinal(pass.getBytes(StandardCharsets.UTF_8)),B64);
        SharedPreferences p=prefs(c);
        SharedPreferences.Editor editor=p.edit();
        if(!u.equals(p.getString("u","")))editor.clear();
        if(!editor.putString("bound",link.identity()).putString("u",u).putString("iv",Base64.encodeToString(v.getIV(),B64))
            .putString("v",data).putString("session",UUID.randomUUID().toString()).commit())throw new IOException();
    }
    static synchronized Nas restore(Context c)throws Exception{
        SharedPreferences p=prefs(c);String u=p.getString("u","");
        if(u.isEmpty())return null;
        HomeLink saved=HomeLink.saved(c);
        String bound=p.getString("bound","original");
        if(saved==null&&bound.equals("original")){
            saved=HomeLink.original();saved.save(c);
        }
        if(saved==null||!saved.identity().equals(bound))throw new Fail(403,"服务端已变更，请重新登录");
        Cipher v=Cipher.getInstance("AES/GCM/NoPadding");
        v.init(Cipher.DECRYPT_MODE,secret(),new GCMParameterSpec(128,Base64.decode(p.getString("iv",""),B64)));
        v.updateAAD((p.contains("bound")?u+"|"+bound:u).getBytes(StandardCharsets.UTF_8));
        return new Nas(c,u,new String(v.doFinal(Base64.decode(p.getString("v",""),B64)),StandardCharsets.UTF_8),saved);
    }
    static synchronized void forget(Context c){
        prefs(c).edit().clear().commit();
        try{KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);k.deleteEntry(ALIAS);}catch(Exception ignored){}
    }
    static class Fail extends IOException{int code; Fail(int n,String m){super(m);code=n;}}
    boolean uses(String password){
        return auth.equals(new Nas(ctx,user,password).auth);
    }
    String form(String... fields)throws Exception{
        String boundary="Album"+UUID.randomUUID().toString().replace("-","");
        StringBuilder b=new StringBuilder();
        for(int k=0;k<fields.length;k+=2)b.append("--").append(boundary)
            .append("\r\nContent-Disposition: form-data; name=\"").append(fields[k]).append("\"\r\n\r\n")
            .append(fields[k+1]).append("\r\n");
        byte[] data=b.append("--").append(boundary).append("--\r\n").toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection h=open(root);
        try{
            h.setDoOutput(true);h.setFixedLengthStreamingMode(data.length);
            h.setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);
            try(OutputStream out=h.getOutputStream()){out.write(data);}
            return new String(read(h,262144),StandardCharsets.UTF_8);
        }finally{h.disconnect();}
    }
    Nas changePassword(String password)throws Exception{
        String reply=form("act","chpw","uname",user,"pw",password);
        if(!reply.contains("new password OK"))throw new Fail(400,"服务器未接受新密码，请检查设置或稍后重试");
        Nas next=new Nas(ctx,user,password);
        try{
            next.list(root);
            save(ctx,user,password,link);
        }catch(Exception e){
            throw new Fail(409,"服务器已改密，请用新密码重新登录");
        }
        return next;
    }
    static String hint(Throwable e){
        if(e instanceof Fail)return e.getMessage();
        if(e instanceof SSLException)return "无法确认家庭相册证书，请检查日期或联系管理员";
        if(e instanceof SecurityException)return "需要照片和视频权限，请在设置中允许访问";
        return "暂时连不上 服务器，请确认手机和相册都已连接家中 Wi-Fi";
    }
    static Network wifi(Context c){
        ConnectivityManager m=c.getSystemService(ConnectivityManager.class);
        Network active=m.getActiveNetwork();
        if(isWifi(m,active))return active;
        for(Network n:m.getAllNetworks())if(isWifi(m,n))return n;
        return null;
    }
    static boolean isWifi(ConnectivityManager m,Network n){
        NetworkCapabilities b=n==null?null:m.getNetworkCapabilities(n);
        return b!=null&&b.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&!b.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            &&b.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
    }
    HttpsURLConnection open(String path)throws IOException{
        if(!path.startsWith(root)||path.contains(".."+"/")||path.contains("\\")||path.contains("#"))throw new IOException();
        return connect(3923,path);
    }
    HttpsURLConnection side(String path)throws IOException{
        HttpsURLConnection h=connect(3924,path);
        h.setRequestProperty("X-Album","12");h.setReadTimeout(120000);
        return h;
    }
    JSONObject post(String path,JSONObject o)throws Exception{
        byte[] bytes=o.toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection h=side(path);
        try{
            h.setDoOutput(true);h.setFixedLengthStreamingMode(bytes.length);
            h.setRequestProperty("Content-Type","application/json");
            try(OutputStream out=h.getOutputStream()){out.write(bytes);}
            return new JSONObject(new String(read(h,20*1024*1024),StandardCharsets.UTF_8));
        }finally{h.disconnect();}
    }
    byte[][] batch(List<Item> items)throws Exception{
        JSONArray rows=new JSONArray();
        for(Item m:items)rows.put(new JSONObject().put("path",Uri.decode(m.path)).put("size",m.size).put("ts",m.ts));
        byte[] body=new JSONObject().put("items",rows).toString().getBytes(StandardCharsets.UTF_8);
        if(body.length>32768)throw new IOException();
        HttpsURLConnection h=side("/thumbs");
        try{
            h.setReadTimeout(9000);h.setDoOutput(true);h.setFixedLengthStreamingMode(body.length);
            h.setRequestProperty("Content-Type","application/json");
            try(OutputStream out=h.getOutputStream()){out.write(body);}
            check(h);
            byte[][] result=new byte[items.size()][];
            try(DataInputStream in=new DataInputStream(new BufferedInputStream(h.getInputStream(),32768))){
                for(int i=0;i<items.size();i++){
                    int len=in.readInt();
                    if(len<0||len>262144)throw new IOException();
                    if(len>0){result[i]=new byte[len];in.readFully(result[i]);}
                }
                if(in.read()!=-1)throw new IOException();
            }
            return result;
        }finally{h.disconnect();}
    }
    private volatile Network route;
    HttpsURLConnection connect(int port,String path)throws IOException{
        Network active=wifi(ctx);
        Network n=route;
        if(active==null||!active.equals(n)){n=active;route=n;}
        if(n==null)throw new Fail(0,"请连接家中 Wi-Fi，再打开相册");
        HttpsURLConnection h=link.open(n,port,path);
        h.setConnectTimeout(4800);h.setReadTimeout(30000);h.setUseCaches(false);h.setInstanceFollowRedirects(false);
        h.setRequestProperty("Authorization",auth);h.setRequestProperty("Accept-Encoding","identity");
        return h;
    }
    static void check(HttpsURLConnection h)throws IOException{
        int r=h.getResponseCode();
        if(r>=200&&r<300)return;
        if(r==409)throw new Fail(r,"文件发生变化或已有同名文件，请刷新重试");
        if(r==422)throw new Fail(r,"文件校验失败，下次将重新上传");
        if(r==404)throw new Fail(r,"文件不存在，请刷新相册");
        if(r==401||r==403)throw new Fail(r,"账号或密码不正确，或没有相册访问权限");
        if(r==507)throw new Fail(r,"服务器可用空间不足，请联系管理员");
        if(r==429)throw new Fail(r,"请求过于频繁，请稍后再试");
        throw new Fail(r,"服务器未完成请求 ("+r+")，请稍后重试");
    }
    static byte[] read(HttpsURLConnection h,int max)throws IOException{
        try{
            check(h);
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=h.getInputStream()){
                byte[] buf=new byte[32768];int r;
                while((r=in.read(buf))!=-1){
                    if(bytes.size()+r>max)throw new Fail(413,"文件较大，请稍后重试");
                    bytes.write(buf,0,r);
                }
            }
            return bytes.toByteArray();
        }finally{h.disconnect();}
    }
    JSONObject list(String path)throws Exception{
        byte[] data;
        try{data=read(open(path+"?ls"),40*1024*1024);}
        catch(SocketTimeoutException e){data=read(open(path+"?ls"),40*1024*1024);}
        JSONObject j=new JSONObject(new String(data,StandardCharsets.UTF_8));
        if(!user.equals(j.optString("acct"))||!j.has("files"))throw new Fail(401,"请检查账号及密码");
        return j;
    }
    static String child(String base,JSONObject o)throws Exception{
        String raw=o.getString("href").split("\\?",2)[0].replaceFirst("/$","");
        String part=Uri.decode(raw);
        if(part.isEmpty()||part.equals(".")||part.equals("..")||part.contains("/")||part.contains("\\")||part.contains("\u0000"))throw new IOException();
        return base+Uri.encode(part);
    }
    private static final java.util.regex.Pattern CAMERA=java.util.regex.Pattern.compile("SG_[0-9]{13}_[a-f0-9]{24}\\..+");
    private static final java.util.regex.Pattern VIDEO=java.util.regex.Pattern.compile("mp4|mov|m4v|3gp|webm|mkv|avi|mts|m2ts|3gpp|ts");
    private static final java.util.regex.Pattern PHOTO=java.util.regex.Pattern.compile("jpe?g|gif|png|webp|heic|heif|bmp|avif|dng|jxl|tiff?");
    static final class Item {
        Uri local;String proofKey;long generation;volatile int state;
        String path,name;long time,size,ts;boolean video;
        Item(String path,long ts,long size,boolean v){
            this.path=path;this.size=size;video=v;name=Uri.decode(path.substring(path.lastIndexOf('/')+1));
            this.ts=ts;time=ts*1000;
            if(CAMERA.matcher(name).matches())time=Long.parseLong(name.substring(3,16));
        }
        String key(){return path+"#"+time+"#"+size+"#"+ts+(local==null?"":"#"+generation);}
    }
    List<Item> gallery(JSONObject first)throws Exception{
        List<Item> all=new ArrayList<>();ArrayDeque<String> todo=new ArrayDeque<>();todo.add(root);
        while(!todo.isEmpty()){
            if(Thread.interrupted())throw new InterruptedException();
            String p=todo.pop();JSONObject j=p.equals(root)?first:list(p);
            JSONArray dirs=j.optJSONArray("dirs");
            if(dirs!=null)for(int i=0;i<dirs.length();i++)todo.add(child(p,dirs.getJSONObject(i))+"/");
            JSONArray files=j.getJSONArray("files");
            for(int i=0;i<files.length();i++){
                JSONObject o=files.getJSONObject(i);if(o.optLong("sz")<=0)continue;
                String path=child(p,o);
                String ext=path.substring(path.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
                boolean v=VIDEO.matcher(ext).matches();
                if(v||PHOTO.matcher(ext).matches())all.add(new Item(path,o.optLong("ts"),o.optLong("sz"),v));
            }
        }
        Collections.sort(all,(a,b)->a.time!=b.time?Long.compare(b.time,a.time):b.name.compareTo(a.name));return all;
    }
}
