package cn.home.shiguang.admin;

import android.net.Uri;
import android.text.TextUtils;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;
import static cn.home.shiguang.admin.Accounts.*;
import static cn.home.shiguang.admin.Vault.*;

final class Album {
    final SpeedTest speed=new SpeedTest();
    final Map<String,Set<String>> deleted=new HashMap<>();
    final Set<String> active=new HashSet<>();
    long reserved;
    final Host host;final File root,bin,part;final Accounts acc;final Previews media;
    static final long RESERVE=Host.LAB?(100L<<20):(20L<<30);
    Album(Host h)throws Exception{
        host=h;root=h.root;acc=h.accounts;media=h.media;
        File dir=new File(root.getParentFile(),".A97-media");
        bin=new File(dir,"recycle");part=new File(dir,"partials");
        check((bin.isDirectory()||bin.mkdirs())&&(part.isDirectory()||part.mkdirs()),503);
    }
    static String ext(File f){String s=f.getName();return s.substring(s.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);}
    static boolean video(File f){return ext(f).matches("mp4|mov|m4v|3gp|webm|mkv|avi|mts|m2ts|3gpp|ts");}
    static boolean media(File f){return f.getName().contains(".")&&(video(f)||ext(f).matches("jpe?g|gif|png|webp|heic|heif|bmp|avif|dng|jxl|tiff?"));}
    static boolean safe(String n){return !n.isEmpty()&&!n.startsWith(".")&&!n.contains("\\")&&!n.contains(":")&&!n.contains("/")&&n.indexOf(0)<0;}
    static File[] files(File f){File[] a=f.listFiles();return a==null?new File[0]:a;}
    File locate(String user,String path,boolean dir)throws Exception{
        check(path.startsWith("/")&&path.length()<4096,400);
        if(dir&&path.equals("/")){check(user.equals("manager"),403);return root;}
        String[] p=path.substring(1).split("/");
        check(p.length>=(dir?1:2)&&acc.owner(p[0])&&(user.equals("manager")||user.equals(p[0])),403);
        File f=root;
        for(String n:p){check(safe(n),400);f=new File(f,n);}
        check(f.getCanonicalFile().equals(f)&&(dir?f.isDirectory():media(f)),403);return f;
    }
    static void sameFile(File f,JSONObject item)throws Exception{
        check(f.isFile()&&f.length()==item.getLong("size")&&f.lastModified()/1000==item.getLong("ts"),409);
    }
    static String digest(File f)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");byte[] b=new byte[131072];
        try(InputStream in=new FileInputStream(f)){for(int n;(n=in.read(b))>0;)d.update(b,0,n);}return hex(d.digest());
    }
    // Only live files in the signed-in user's volume can produce a proof.
    final Map<String,String> prints=Collections.synchronizedMap(new LinkedHashMap<String,String>(128,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<String,String> e){return size()>30000;}
    });
    final java.util.concurrent.Semaphore readers=new java.util.concurrent.Semaphore(2);
    String signature(File f)throws Exception{
        android.system.StructStat st=android.system.Os.stat(f.getAbsolutePath());
        return f.getAbsolutePath()+"\n"+st.st_dev+"."+st.st_ino+"."+st.st_size+"."+st.st_mtim.tv_sec+"."+st.st_mtim.tv_nsec+"."+st.st_ctim.tv_sec+"."+st.st_ctim.tv_nsec;
    }
    JSONObject fingerprints(String u,JSONObject req)throws Exception{
        check(!u.equals("manager"),403);
        JSONArray rows=req.getJSONArray("items"),out=new JSONArray();
        check(rows.length()>0&&rows.length()<=32,400);
        boolean fresh=req.optBoolean("fresh");
        check(readers.tryAcquire(),429);
        try{
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);File f=locate(u,row.getString("path"),false);
                try{
                    sameFile(f,row);
                    String stamp=signature(f);
                    String hash=fresh?null:prints.get(stamp);
                    if(hash==null)hash=digest(f);
                    sameFile(f,row);
                    if(!stamp.equals(signature(f))){out.put(JSONObject.NULL);continue;}
                    prints.put(stamp,hash);out.put(hash);
                }catch(IOException|android.system.ErrnoException e){out.put(JSONObject.NULL);}
            }
            return obj("hashes",out,"fresh",fresh,"acct",u);
        }finally{readers.release();}
    }
    JSONObject list(String u,File dir)throws Exception{
        JSONArray ds=new JSONArray(),fs=new JSONArray();
        for(File f:files(dir)){
            String n=f.getName();if(!safe(n)||!f.getCanonicalFile().equals(f))continue;
            boolean sub=f.isDirectory();
            if(dir.equals(root)&&(!sub||!acc.owner(n)))continue;
            if(!sub&&(!media(f)||!f.isFile()))continue;
            (sub?ds:fs).put(obj("href",Uri.encode(n)+(sub?"/":""),"sz",sub?0:f.length(),"ts",f.lastModified()/1000,"perms",u.equals("manager")?"r":"rw"));
        }
        return obj("acct",u,"dirs",ds,"files",fs);
    }
    String page(JSONObject j)throws Exception{
        StringBuilder b=new StringBuilder("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>拾光相册</title><h1>拾光相册</h1>");
        for(String k:new String[]{"dirs","files"}){
            JSONArray a=j.getJSONArray(k);
            for(int i=0;i<a.length();i++){
                String n=a.getJSONObject(i).getString("href");
                b.append("<p><a href=\"").append(TextUtils.htmlEncode(n)).append("\">").append(TextUtils.htmlEncode(Uri.decode(n))).append("</a></p>");
            }
        }
        return b.toString();
    }
    void handle(Http q)throws Exception{
        String path=q.path;
        if(!q.post&&q.port==0&&path.equals("/")&&!q.headers.containsKey("authorization")){
            q.html("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>拾光管家</title><h1>拾光相册</h1><p>A97 在线</p><a href='/?album'>登录相册</a>");return;
        }
        if(!q.post&&q.port==1&&path.equals("/health")){q.json(obj("version",15,"native",true,"fingerprints",1,"parallel",2));return;}
        if(q.post)check(!q.headers.containsKey("origin"),403);
        String auth=q.headers.get("authorization"),u=acc.auth(auth);
        if(q.port==0){
            String[] parts=path.split("\\?",2);String raw=Uri.decode(parts[0]),query=parts.length==2?parts[1]:"";
            if(q.post){
                check(raw.equals(u.equals("manager")?"/":"/"+u+"/"),403);
                String b=q.body(8192),bound=b.split("\r\n",2)[0];
                check(bound.matches("--[A-Za-z0-9_-]{1,100}"),400);
                Map<String,String> form=new HashMap<>();
                for(String p:b.split(java.util.regex.Pattern.quote(bound))){
                    java.util.regex.Matcher m=java.util.regex.Pattern.compile("\\r\\nContent-Disposition: form-data; name=\"([a-z]+)\"\\r\\n\\r\\n([^\\r\\n]*)\\r\\n").matcher(p);
                    if(m.matches())form.put(m.group(1),m.group(2));
                }
                check("chpw".equals(form.get("act"))&&u.equals(form.get("uname")),400);
                acc.change(auth,u,form.get("pw"));q.reply(200,"text/plain",bytes("new password OK"));return;
            }
            if(raw.endsWith("/")){
                JSONObject j=list(u,locate(u,raw,true));
                if(query.equals("ls"))q.json(j);else q.html(page(j));return;
            }
            File f=locate(u,raw,false);
            if(query.equals("th=j")){byte[] image=media.thumb(f);check(image.length>0,404);q.reply(200,"image/jpeg",image);}
            else q.stream(f);
            return;
        }
        check("12".equals(q.headers.get("x-album")),403);
        if(path.startsWith("/speed/")){speed.run(this,q,path);return;}
        if(!q.post){
            boolean hd=path.startsWith("/hd/");check(hd||path.startsWith("/stream/"),404);
            File f=locate(u,Uri.decode(path.substring(hd?3:7)),false);check(f.isFile()&&video(f),404);
            q.stream(media.copy(f));return;
        }
        if(path.equals("/chunk")){check(!u.equals("manager"),403);q.json(chunk(q,u));return;}
        JSONObject in=new JSONObject(q.body(32768));
        if(path.equals("/fingerprints")){q.json(fingerprints(u,in));return;}
        if(path.equals("/thumbs")){
            JSONArray rows=in.getJSONArray("items");check(rows.length()<=24,400);
            ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(b);
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.getJSONObject(i);File f=locate(u,r.getString("path"),false);
                byte[] data=new byte[0];
                if(f.isFile()&&f.length()==r.optLong("size")&&f.lastModified()/1000==r.optLong("ts"))data=media.thumb(f);
                out.writeInt(data.length);out.write(data);
            }
            q.reply(200,"application/octet-stream",b.toByteArray());return;
        }
        if(path.equals("/play")){
            File f=locate(u,in.getString("path"),false);check(video(f)&&f.isFile(),404);
            q.json(media.play(f));return;
        }
        check(!u.equals("manager"),403);
        synchronized(this){
            if(path.equals("/bin")){deleted.remove(u);q.json(obj("items",new JSONArray(entries(u)),"chunk",16777216,"fingerprints",1,"parallel",2));return;}
            if(path.equals("/move")){
                File f=locate(u,in.getString("path"),false);sameFile(f,in);String h=digest(f);sameFile(f,in);
                String id=u+"-"+hex(rand(16));File target=new File(bin,id),record=new File(bin,id+".json");
                JSONObject r=obj("id",id,"path",in.getString("path"),"hash",h,"time",System.currentTimeMillis());
                Files.write(record.toPath(),bytes(r.toString()),java.nio.file.StandardOpenOption.CREATE_NEW);
                File[] cache=media.cache(f);
                if(!f.renameTo(target)){record.delete();throw new Failure(409,"文件移动失败");}
                deleted.remove(u);for(File c:cache)c.delete();
            }else if(path.equals("/restore")){
                String id=in.getString("id");check(id.matches(u+"-[a-f0-9]{32}"),403);
                File record=new File(bin,id+".json"),source=new File(bin,id);
                JSONObject r=readEntry(record);File f=locate(u,r.getString("path"),false);
                check(!f.exists()&&source.isFile()&&source.renameTo(f),409);
                deleted.remove(u);record.delete();media.prepare(f,true);
            }else throw new Failure(404,"无此操作");
            q.json(obj("ok",true));
        }
    }
    JSONObject readEntry(File f)throws Exception{
        check(f.isFile()&&f.length()<32768,404);return new JSONObject(str(Files.readAllBytes(f.toPath())));
    }
    List<JSONObject> entries(String user)throws Exception{
        List<JSONObject> rows=new ArrayList<>();
        for(File f:files(bin)){
            String n=f.getName();if(!n.matches(user+"-[0-9a-f]{32}\\.json"))continue;
            JSONObject r=readEntry(f);String id=r.getString("id");
            if((id+".json").equals(n)&&new File(bin,id).isFile()&&r.getString("path").startsWith("/"+user+"/"))rows.add(r);
        }
        rows.sort((a,b)->Long.compare(b.optLong("time"),a.optLong("time")));return rows;
    }
    synchronized boolean trashed(String u,String h)throws Exception{
        Set<String> set=deleted.get(u);
        if(set==null){
            set=new HashSet<>();
            for(JSONObject r:entries(u))set.add(r.getString("hash"));
            deleted.put(u,set);
        }
        return set.contains(h);
    }
    JSONObject chunk(Http q,String u)throws Exception{
        String name=q.headers.get("x-name"),h=q.headers.get("x-sha256");
        long total=Long.parseLong(q.headers.get("x-total")),offset=Long.parseLong(q.headers.get("x-offset"));
        check(h.matches("[a-f0-9]{64}")&&name.matches("SG_[0-9]{13}_"+h.substring(0,24)+"\\.[a-z0-9]{2,5}"),400);
        int n=q.left;check(total>0&&total<=(200L<<30)&&offset>=0&&offset<=total-n,400);
        String key=u+"-"+h;
        long need=n;
        synchronized(this){
            check(!active.contains(key),409);
            if(need>0)check(root.getUsableSpace()>total-offset+reserved+RESERVE,507);
            active.add(key);reserved+=need;
        }
        media.beginTransfer();
        try{return receive(q,u,name,h,total,offset,n);}
        finally{
            media.endTransfer();
            synchronized(this){active.remove(key);reserved-=need;}
        }
    }
    JSONObject receive(Http q,String u,String name,String h,long total,long offset,int n)throws Exception{
        File f=locate(u,"/"+u+"/"+name,false),tmp=new File(part,u+"-"+h);
        if(trashed(u,h))return obj("deleted",true,"offset",total);
        if(f.exists()){check(f.length()==total&&h.equals(digest(f)),409);return obj("offset",total);}
        boolean whole=offset==0&&n==total;
        MessageDigest md=whole?MessageDigest.getInstance("SHA-256"):null;
        if(n>0){
            check(whole||tmp.length()==offset,409);
            try(FileOutputStream out=new FileOutputStream(tmp,!whole)){
                byte[] buf=new byte[131072];
                while(q.left>0){
                    int nr=q.in.read(buf,0,Math.min(q.left,buf.length));if(nr<1)throw new EOFException();
                    out.write(buf,0,nr);q.left-=nr;if(whole)md.update(buf,0,nr);
                }
                if(tmp.length()==total)out.getFD().sync();
            }
        }
        if(tmp.length()<total)return obj("offset",tmp.length());
        if(tmp.length()!=total||!h.equals(whole?hex(md.digest()):digest(tmp))){tmp.delete();throw new Failure(422,"校验失败");}
        tmp.setLastModified(Long.parseLong(name.substring(3,16)));
        synchronized(this){
            if(trashed(u,h)){tmp.delete();return obj("deleted",true,"offset",total);}
            check(!f.exists()&&tmp.renameTo(f),409);
        }
        media.prepare(f,true);return obj("offset",total);
    }
}
