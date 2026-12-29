package cn.home.shiguang;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;
import cn.home.shiguang.Nas.Item;

// The only operation on the server here is reading live inventory and content digests.
final class BackupProof {
    final ContentResolver resolver;
    final Context context;
    BackupProof(Context app){context=app;resolver=app.getContentResolver();}
    static String version(Context c,String volume){
        try{return MediaStore.getVersion(c,volume);}catch(RuntimeException ignored){return null;}
    }
    String generation(){
        if(!BackupJob.full(context))return null;
        try{
            StringBuilder token=new StringBuilder();
            for(String vol:new TreeSet<>(MediaStore.getExternalVolumeNames(context))){
                String v=version(context,vol);if(v==null)return null;
                token.append(vol).append('/').append(v).append('/').append(MediaStore.getGeneration(context,vol)).append(';');
            }
            return token.length()==0?null:token.toString();
        }catch(RuntimeException e){return null;}
    }
    static final String[] COLS={"_id","_size","date_modified","datetaken","_display_name",
        "relative_path","generation_modified","volume_name","is_trashed","is_pending"};
    static void active()throws InterruptedException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
    }
    static boolean eligible(Cursor c){
        String folder=c.getString(5);
        if(folder==null||c.getLong(1)<=0||c.getInt(8)!=0||c.getInt(9)!=0)return false;
        String lower=folder.toLowerCase(Locale.ROOT);
        return !lower.startsWith("documents/a97albums/")&&!lower.startsWith("documents/.a97-media/");
    }
    List<Item> scan()throws Exception{
        ArrayList<Item> rows=new ArrayList<>();Map<String,String> versions=new HashMap<>();
        for(boolean video:new boolean[]{false,true}){
            Uri table=video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            try(Cursor c=resolver.query(table,COLS,"is_trashed=0 AND is_pending=0",null,null)){
                if(c==null)throw new IOException();
                while(c.moveToNext()){
                    active();if(!eligible(c))continue;
                    String vol=c.getString(7);
                    Uri base=video?MediaStore.Video.Media.getContentUri(vol):MediaStore.Images.Media.getContentUri(vol);
                    Uri uri=ContentUris.withAppendedId(base,c.getLong(0));
                    Item m=new Item(uri.toString(),c.getLong(2),c.getLong(1),video);
                    m.local=uri;m.name=c.getString(4);m.generation=c.getLong(6);
                    String v=versions.computeIfAbsent(vol,n->version(context,n));
                    m.proofKey=ProofIndex.key(v,uri,m.generation,m.size,m.ts);
                    if(c.getLong(3)>0)m.time=c.getLong(3);
                    rows.add(m);
                }
            }catch(SecurityException denied){
                // The user may grant video and photo access separately.
                if(video&&rows.isEmpty())throw denied;
            }
        }
        rows.sort((x,y)->x.time==y.time?y.path.compareTo(x.path):Long.compare(y.time,x.time));
        return rows;
    }
    boolean current(Item m){
        try(Cursor c=resolver.query(m.local,COLS,null,null,null)){
            return c!=null&&c.moveToFirst()&&eligible(c)&&c.getLong(1)==m.size&&c.getLong(2)==m.ts
                &&c.getLong(6)==m.generation&&Objects.equals(c.getString(4),m.name);
        }
    }
    String hash(Item m,ProofIndex.Snapshot index)throws Exception{
        String key=m.proofKey;
        if(index!=null&&key!=null){
            String known=index.local.get(key);if(known!=null)return known;
        }
        if(!current(m))return null;
        MessageDigest sha=MessageDigest.getInstance("SHA-256");long bytes=0;
        try(InputStream in=resolver.openInputStream(m.local)){
            if(in==null)return null;
            byte[] block=new byte[131072];
            for(int n;(n=in.read(block))>0;){active();sha.update(block,0,n);bytes+=n;}
        }
        if(bytes!=m.size||!current(m))return null;
        StringBuilder hex=new StringBuilder();
        for(byte b:sha.digest())hex.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        String value=hex.toString();
        if(index!=null&&key!=null)index.added.put(key,value);
        return value;
    }
    interface Progress {void done(Item m,int state);}
    // Group by size to avoid hashing unrelated originals. A size match alone never grants approval.
    ProofIndex.Snapshot compare(Nas api,List<Item> rows,boolean fresh,boolean manual,Progress progress)throws Exception{
        if("manager".equals(api.user))throw new Nas.Fail(403,"请切换到个人账号");
        ProofIndex.Snapshot index=fresh?null:ProofIndex.read(api);
        List<Item> files;
        Set<String> bin;
        if(index!=null&&!manual&&index.valid()){
            files=index.files;bin=index.bin;
        }else{
            JSONObject reply=api.post("/bin",new JSONObject());
            if(reply.optInt("fingerprints")!=1)throw new Nas.Fail(0,"请将 A97 拾光管家升级到 2.0.2");
            bin=new HashSet<>();JSONArray entries=reply.getJSONArray("items");
            for(int i=0;i<entries.length();i++)bin.add(entries.getJSONObject(i).getString("hash"));
            files=api.gallery(api.list(api.root));active();
            if(index!=null){
                if(manual){index.local.clear();index.remote.clear();}
                ProofIndex.inventory(api,index,files,entries,manual);
            }
        }
        try{
            match(api,rows,fresh,manual,progress,index,files,bin);
        }finally{if(index!=null)ProofIndex.flush(api,index);}
        return index;
    }
    void match(Nas api,List<Item> rows,boolean fresh,boolean manual,Progress progress,
               ProofIndex.Snapshot index,List<Item> files,Set<String> bin)throws Exception{
        Map<Long,List<Item>> bySize=new HashMap<>();
        for(Item r:files){
            if(!r.path.startsWith(api.root))throw new IOException();
            bySize.computeIfAbsent(r.size,n->new ArrayList<>()).add(r);
        }
        Map<String,Item> live=new HashMap<>();
        Set<Long> uncertain=new HashSet<>(),queued=new HashSet<>();
        Set<String> required=new HashSet<>();
        boolean unknownTrash=index==null||!index.bin.equals(bin);
        int next=0;
        for(Item m:rows){
            active();
            if(next<rows.size()&&rows.get(next)==m){
                List<Item> batch=new ArrayList<>();long total=0;
                while(next<rows.size()&&batch.size()<24&&total<(128L<<20)){
                    Item local=rows.get(next++);
                    List<Item> group=bySize.get(local.size);
                    if(group==null||!queued.add(local.size))continue;
                    for(Item r:group){
                        String known=index==null?null:index.remote.get(r.key());
                        if(known!=null){live.put(known,r);continue;}
                        if(batch.size()==24||total>=(128L<<20)){
                            fetch(api,batch,fresh||manual,live,uncertain,index);batch.clear();total=0;
                        }
                        batch.add(r);total+=r.size;
                    }
                }
                if(!batch.isEmpty())fetch(api,batch,fresh||manual,live,uncertain,index);
            }
            int state=Local.NO;
            if(bySize.containsKey(m.size)||!bin.isEmpty()&&(unknownTrash||index.possibleBin(m.size))){
                String digest=null;
                try{digest=hash(m,index);}catch(IOException|SecurityException unreadable){}
                if(digest==null)state=Local.UNKNOWN;
                else if(live.containsKey(digest)&&live.get(digest).size==m.size){
                    state=Local.YES;if(fresh)required.add(live.get(digest).key());
                }else if(uncertain.contains(m.size))state=Local.UNKNOWN;
                else if(bin.contains(digest))state=Local.BIN;
            }
            if(index!=null&&index.added.size()+index.verified.size()>=64)ProofIndex.flush(api,index);
            progress.done(m,state);
            if(fresh&&state!=Local.YES)throw new Nas.Fail(0,state==Local.BIN?
                "原件在云端回收站，请先恢复。":"有项目找不到内容一致的云端原件，或文件已经变化。");
        }
        if(fresh){
            for(Item m:rows){active();if(!current(m))throw new Nas.Fail(0,"本机文件已变化，请重新选择。");}
            for(Item r:api.gallery(api.list(api.root)))required.remove(r.key());
            if(!required.isEmpty())throw new Nas.Fail(0,"云端原件已变化，请重新核对。");
        }
    }
    static void fetch(Nas api,List<Item> batch,boolean fresh,Map<String,Item> live,Set<Long> uncertain,ProofIndex.Snapshot index)throws Exception{
        active();JSONArray requests=new JSONArray();
        for(Item r:batch)requests.put(new JSONObject().put("path",Uri.decode(r.path)).put("size",r.size).put("ts",r.ts));
        JSONObject reply=api.post("/fingerprints",new JSONObject().put("fresh",fresh).put("items",requests));
        JSONArray results=reply.getJSONArray("hashes");
        if(!api.user.equals(reply.getString("acct"))||reply.getBoolean("fresh")!=fresh||results.length()!=batch.size())throw new IOException();
        for(int j=0;j<batch.size();j++){
            Item r=batch.get(j);String value=results.optString(j);
            if(value==null||!value.matches("[a-f0-9]{64}"))uncertain.add(r.size);
            else{
                live.put(value,r);
                if(index!=null)index.verified.put(r.path,value);
            }
        }
    }
}
