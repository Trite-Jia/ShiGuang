package cn.home.shiguang.admin;

import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;
import static cn.home.shiguang.admin.Accounts.*;
import static cn.home.shiguang.admin.Vault.*;

// Keep digest state only while the partial on disk still matches its stamp.
// After process death the first append rebuilds it from the saved prefix.
final class Uploads {
    final Album a;
    Uploads(Album album){a=album;}
    static final class Prefix {
        final String stamp;
        final MessageDigest hash;
        Prefix(String s,MessageDigest h){stamp=s;hash=h;}
    }
    final Map<File,Prefix> prefixes=Collections.synchronizedMap(new LinkedHashMap<File,Prefix>(){
        protected boolean removeEldestEntry(Map.Entry<File,Prefix> e){return size()>16;}
    });
    MessageDigest resume(File file,long offset,byte[] buf)throws Exception{
        Prefix last=prefixes.remove(file);
        if(offset>0&&last!=null&&last.stamp.equals(a.signature(file)))return last.hash;
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        if(offset>0){
            String before=a.signature(file);
            try(InputStream in=new FileInputStream(file)){
                for(int n;(n=in.read(buf))>0;)hash.update(buf,0,n);
            }
            check(file.length()==offset&&before.equals(a.signature(file)),409);
        }
        return hash;
    }
    static void validate(String name,String hash)throws Exception{
        check(hash!=null&&hash.matches("[a-f0-9]{64}")&&name!=null&&
            name.matches("SG_[0-9]{13}_"+hash.substring(0,24)+"\\.[a-z0-9]{2,5}"),400);
    }
    JSONObject handle(Http q,String u,String path)throws Exception{
        a.media.beginTransfer();
        try{
            byte[] buf=new byte[131072];
            if(path.equals("/batch"))return batch(q,u,buf);
            boolean stage=path.equals("/stage"),seal=path.equals("/seal");
            String name=q.headers.get("x-name"),hash=q.headers.get("x-sha256");
            if(!stage)validate(name,hash);
            String key=hash;
            if(stage||seal){
                String id=q.headers.get("x-upload-id");
                check(id!=null&&id.matches("[a-f0-9]{64}"),400);
                key="stage-"+id;
            }
            long total=Long.parseLong(q.headers.get("x-total"));
            long offset=Long.parseLong(q.headers.get("x-offset"));
            check(!seal||q.left==0&&offset==total,400);
            return accept(q,u,key,name,hash,total,offset,q.left,stage,seal,buf);
        }finally{a.media.endTransfer();}
    }
    // Four-byte big-endian JSON length, UTF-8 metadata, then the original
    // bytes in order. Each item is checked and acknowledged independently.
    JSONObject batch(Http q,String u,byte[] buf)throws Exception{
        check(q.left>=6&&q.left<=(6<<20)+8196,400);
        DataInputStream in=new DataInputStream(q.in);
        int len=in.readInt();q.left-=4;
        check(len>0&&len<=8192&&len<q.left,400);
        byte[] header=new byte[len];in.readFully(header);q.left-=len;
        JSONArray items=new JSONArray(str(header)),results=new JSONArray();
        check(items.length()>=1&&items.length()<=8,400);
        long bytes=0;
        for(int i=0;i<items.length();i++){
            JSONObject r=items.getJSONObject(i);
            validate(r.getString("name"),r.getString("sha"));
            long n=r.getLong("size");check(n>0&&n<=(2<<20),400);bytes+=n;
        }
        check(bytes==q.left&&bytes<=(6<<20),400);
        for(int i=0;i<items.length();i++){
            JSONObject r=items.getJSONObject(i);
            String hash=r.getString("sha");
            int n=r.getInt("size"),after=q.left-n;
            JSONObject reply;
            try{reply=accept(q,u,hash,r.getString("name"),hash,n,0,n,false,false,buf);}
            catch(Failure e){reply=obj("error",e.code);}
            drain(q,q.left-after,buf);
            results.put(reply.put("sha",hash));
        }
        return obj("items",results);
    }
    void drain(Http q,int count,byte[] buf)throws IOException{
        while(count>0){
            int nr=q.in.read(buf,0,Math.min(count,buf.length));
            if(nr<1)throw new EOFException();
            q.left-=nr;count-=nr;
        }
    }
    JSONObject accept(Http q,String u,String key,String name,String hash,long total,long offset,
                      int n,boolean stage,boolean seal,byte[] buf)throws Exception{
        check(total>0&&total<=(200L<<30)&&offset>=0&&offset<=total-n,400);
        key=u+"-"+key;
        synchronized(a){
            check(!a.active.contains(key),409);
            if(n>0)check(a.root.getUsableSpace()>total-offset+a.reserved+a.host.reserve,507);
            a.active.add(key);a.reserved+=n;
        }
        try{
            File tmp=new File(a.part,key);
            check(!Files.isSymbolicLink(tmp.toPath())&&tmp.equals(tmp.getCanonicalFile()),403);
            File dst=stage?null:a.locate(u,"/"+u+"/"+name,false);
            if(!stage&&!seal&&(a.trashed(u,hash)||dst.exists())){
                drain(q,n,buf);
                return existing(u,dst,hash,total);
            }
            boolean whole=offset==0&&n==total;
            if(seal)check(tmp.length()==total,409);
            if(n>0){
                check(whole||tmp.length()==offset,409);
                MessageDigest md=resume(tmp,offset,buf);
                try(FileOutputStream out=new FileOutputStream(tmp,!whole)){
                    int remaining=n;
                    while(remaining>0){
                        int nr=q.in.read(buf,0,Math.min(remaining,buf.length));
                        if(nr<1)throw new EOFException();
                        out.write(buf,0,nr);md.update(buf,0,nr);
                        q.left-=nr;remaining-=nr;
                    }
                    if(offset+n==total)out.getFD().sync();
                }
                check(tmp.length()==offset+n,409);
                prefixes.put(tmp,new Prefix(a.signature(tmp),md));
            }
            long size=tmp.length();
            check(size<=total,409);
            if(stage||size<total)return obj("offset",size);
            String stamp=a.signature(tmp);
            String actual=hex(resume(tmp,total,buf).digest());
            check(stamp.equals(a.signature(tmp)),409);
            if(!hash.equals(actual)){tmp.delete();throw new Failure(422,"校验失败");}
            tmp.setLastModified(Long.parseLong(name.substring(3,16)));
            boolean created;
            synchronized(a){
                if(a.trashed(u,hash)){tmp.delete();return obj("deleted",true,"offset",total);}
                created=!dst.exists();
                if(created)check(tmp.renameTo(dst),409);
            }
            if(created){
                a.media.prepare(dst,true);
                return obj("offset",total);
            }
            JSONObject result=existing(u,dst,hash,total);
            tmp.delete();return result;
        }finally{
            synchronized(a){a.active.remove(key);a.reserved-=n;}
        }
    }
    JSONObject existing(String u,File dst,String hash,long size)throws Exception{
        if(a.trashed(u,hash))return obj("deleted",true,"offset",size);
        check(dst.isFile()&&dst.length()==size&&hash.equals(Album.digest(dst)),409);
        return obj("offset",size);
    }
}
