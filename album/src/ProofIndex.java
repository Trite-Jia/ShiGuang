package cn.home.shiguang;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.net.Uri;
import android.provider.MediaStore;
import java.util.*;
import org.json.*;
import cn.home.shiguang.Nas.Item;

/** Private, disposable display index. The trash authorization path never opens it. */
final class ProofIndex extends SQLiteOpenHelper {
    static final long TTL=10*60*1000L;
    private static ProofIndex instance;
    static volatile long epoch;
    static long remaining(long stamp){
        long age=System.currentTimeMillis()-stamp;
        return stamp>0&&age>=0?Math.max(0,TTL-age):0;
    }
    private final Context context;
    private String owner;
    private static synchronized ProofIndex get(Nas api){
        if(instance==null)instance=new ProofIndex(api.ctx);
        return instance;
    }
    private ProofIndex(Context app){
        super(app,"album-proofs.db",null,1);context=app;setWriteAheadLoggingEnabled(true);
    }
    public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE scope(session TEXT,stamp INTEGER)");
        db.execSQL("CREATE TABLE device(k TEXT PRIMARY KEY,hash TEXT)");
        db.execSQL("CREATE TABLE cloud(path TEXT PRIMARY KEY,sz INTEGER,ts INTEGER,hash TEXT)");
        db.execSQL("CREATE TABLE trash(path TEXT,hash TEXT,sz INTEGER,ts INTEGER)");
    }
    public void onUpgrade(SQLiteDatabase db,int before,int after){throw new IllegalStateException();}
    static String session(Nas api){
        SharedPreferences p=Nas.prefs(api.ctx);
        if("manager".equals(api.user)||!api.user.equals(p.getString("u","")))return "";
        return p.getString("session","");
    }
    private SQLiteDatabase open(String token){
        if(token.isEmpty()||!token.equals(Nas.prefs(context).getString("session","")))throw new IllegalStateException();
        SQLiteDatabase db=getWritableDatabase();
        if(!token.equals(owner)){
            try(Cursor c=db.rawQuery("SELECT session FROM scope",null)){
                if(!c.moveToFirst()||!token.equals(c.getString(0)))clear(db,token);
            }
            owner=token;epoch++;
        }
        return db;
    }
    private void clear(SQLiteDatabase db,String token){
        db.beginTransaction();
        try{
            for(String table:new String[]{"scope","device","cloud","trash"})db.delete(table,null,null);
            db.execSQL("INSERT INTO scope VALUES(?,0)",new Object[]{token});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    static synchronized void forget(Context c){
        try{
            if(!Nas.prefs(c).getString("session","").isEmpty())return;
            if(instance==null)instance=new ProofIndex(c.getApplicationContext());
            instance.clear(instance.getWritableDatabase(),"");
            instance.owner=null;epoch++;
        }catch(RuntimeException ignored){}
    }
    // A media database rebuild can recycle both IDs and generation numbers.
    static String key(String version,Uri uri,long gen,long size,long modified){
        return gen<=0||version==null?null:version+"|"+uri+"|"+gen+"|"+size+"|"+modified;
    }
    static final class Snapshot {
        String token;
        long revision,stamp;
        final Map<String,String> local=new HashMap<>(),remote=new HashMap<>();
        final Map<String,String> added=new HashMap<>(),verified=new HashMap<>();
        final List<Item> files=new ArrayList<>();
        final Set<String> bin=new HashSet<>();
        final Set<Long> binSizes=new HashSet<>();
        boolean unknownSize;
        boolean possibleBin(long size){return unknownSize||binSizes.contains(size);}
        void addTrash(String hash,long size){
            bin.add(hash);if(size<=0)unknownSize=true;else binSizes.add(size);
        }
        final Map<String,Long> sizes=new HashMap<>();
        boolean valid(){
            return remaining(stamp)>0;
        }
    }
    static synchronized Snapshot read(Nas api){
        try{
            Snapshot s=new Snapshot();s.token=session(api);
            SQLiteDatabase db=get(api).open(s.token);s.revision=epoch;
            try(Cursor c=db.rawQuery("SELECT stamp FROM scope",null)){if(c.moveToFirst())s.stamp=c.getLong(0);}
            try(Cursor c=db.rawQuery("SELECT k,hash FROM device",null)){
                while(c.moveToNext())s.local.put(c.getString(0),c.getString(1));
            }
            try(Cursor c=db.rawQuery("SELECT path,ts,sz,hash FROM cloud",null)){
                while(c.moveToNext()){
                    Item r=new Item(c.getString(0),c.getLong(1),c.getLong(2),false);
                    s.files.add(r);
                    if(!c.isNull(3)){s.remote.put(r.key(),c.getString(3));s.sizes.put(c.getString(3),r.size);}
                }
            }
            try(Cursor c=db.rawQuery("SELECT hash,sz FROM trash",null)){
                while(c.moveToNext()){
                    s.addTrash(c.getString(0),c.getLong(1));
                    if(c.getLong(1)>0)s.sizes.put(c.getString(0),c.getLong(1));
                }
            }
            return s;
        }catch(RuntimeException ex){return new Snapshot();}
    }
    static synchronized void inventory(Nas api,Snapshot s,List<Item> rows,JSONArray bin,boolean force){
        if(s.token==null||epoch!=s.revision)return;
        try{
            SQLiteDatabase db=get(api).open(s.token);
            db.beginTransaction();
            try{
                s.binSizes.clear();s.unknownSize=false;s.bin.clear();
                db.delete("cloud",null,null);db.delete("trash",null,null);
                for(Item r:rows)upsert(db,r.path,r.size,r.ts,force?null:s.remote.get(r.key()));
                for(int i=0;i<bin.length();i++){
                    JSONObject j=bin.getJSONObject(i);
                    String hash=j.getString("hash");
                    long size=s.sizes.getOrDefault(hash,0L);s.addTrash(hash,size);
                    db.execSQL("INSERT INTO trash VALUES(?,?,?,NULL)",new Object[]{j.getString("path"),hash,size>0?size:null});
                }
                s.stamp=System.currentTimeMillis();
                db.execSQL("UPDATE scope SET stamp=?",new Object[]{s.stamp});
                if(force)db.delete("device",null,null);
                db.execSQL("DELETE FROM device WHERE rowid < (SELECT max(rowid)-100000 FROM device)");
                db.setTransactionSuccessful();s.revision=++epoch;
            }finally{db.endTransaction();}
        }catch(Exception ex){invalidate(api);}
    }
    static synchronized void flush(Nas api,Snapshot s){
        if(s.token==null||s.added.isEmpty()&&s.verified.isEmpty())return;
        try{
            SQLiteDatabase db=get(api).open(s.token);
            db.beginTransaction();
            try{
                for(Map.Entry<String,String> e:s.added.entrySet())remember(db,e.getKey(),e.getValue());
                if(s.revision==epoch)for(Map.Entry<String,String> e:s.verified.entrySet())
                    db.execSQL("UPDATE cloud SET hash=? WHERE path=?",new Object[]{e.getValue(),e.getKey()});
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(RuntimeException ignored){}
        s.added.clear();s.verified.clear();
    }
    private static void remember(SQLiteDatabase db,String k,String hash){
        if(k!=null)db.execSQL("INSERT OR REPLACE INTO device VALUES(?,?)",new Object[]{k,hash});
    }
    private static void upsert(SQLiteDatabase db,String path,long size,long ts,String hash){
        db.execSQL("INSERT OR REPLACE INTO cloud VALUES(?,?,?,?)",new Object[]{path,size,ts,hash});
    }
    static synchronized void invalidate(Nas api){
        epoch++;
        try{get(api).open(session(api)).execSQL("UPDATE scope SET stamp=0");}catch(RuntimeException ignored){}
    }
    // The cloud page already fetched these entries. Reconcile external changes without another fetch on every tab switch.
    static synchronized void observe(Nas api,List<Item> rows){
        if("manager".equals(api.user))return;
        try{
            SQLiteDatabase db=get(api).open(session(api));
            Map<String,Item> files=new HashMap<>();
            for(Item m:rows)files.put(m.path,m);
            try(Cursor c=db.rawQuery("SELECT path,sz,ts FROM cloud",null)){
                if(c.getCount()!=rows.size()){invalidate(api);return;}
                while(c.moveToNext()){
                    Item m=files.get(c.getString(0));
                    if(m==null||m.size!=c.getLong(1)||m.ts!=c.getLong(2)){invalidate(api);return;}
                }
            }
        }catch(RuntimeException ignored){}
    }
    // Called only after the final chunk was accepted and SHA-256 verified on the server.
    static synchronized void uploaded(Nas api,String k,String name,long size,long ts,String hash){
        try{
            SQLiteDatabase db=get(api).open(session(api));epoch++;
            db.beginTransaction();
            try{
                remember(db,k,hash);upsert(db,api.root+Uri.encode(name),size,ts,hash);
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(RuntimeException ex){invalidate(api);}
    }
    static synchronized void moved(Nas api,Item m){
        try{
            SQLiteDatabase db=get(api).open(session(api));epoch++;
            db.beginTransaction();
            try{
                String hash=null;
                try(Cursor c=db.rawQuery("SELECT hash FROM cloud WHERE path=? AND sz=? AND ts=?",
                        new String[]{m.path,""+m.size,""+m.ts})){if(c.moveToFirst())hash=c.getString(0);}
                db.delete("cloud","path=?",new String[]{m.path});
                if(hash!=null)db.execSQL("INSERT INTO trash VALUES(?,?,?,?)",new Object[]{Uri.decode(m.path),hash,m.size,m.ts});
                else db.execSQL("UPDATE scope SET stamp=0");
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(RuntimeException ex){invalidate(api);}
    }
    static synchronized void restored(Nas api,String path,String hash){
        // /restore returns no file metadata. Keep the verified digest for the next cloud listing.
        try{
            SQLiteDatabase db=get(api).open(session(api));epoch++;
            db.beginTransaction();
            try{
                String[] args={path,hash};
                try(Cursor c=db.rawQuery("SELECT sz,ts FROM trash WHERE path=? AND hash=? LIMIT 1",args)){
                    if(c.moveToFirst()&&!c.isNull(0)&&!c.isNull(1)&&path.startsWith(api.root))
                        upsert(db,Uri.encode(path,"/"),c.getLong(0),c.getLong(1),hash);
                    else db.execSQL("UPDATE scope SET stamp=0");
                }
                db.delete("trash","path=? AND hash=?",args);
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(RuntimeException ex){invalidate(api);}
    }
}
