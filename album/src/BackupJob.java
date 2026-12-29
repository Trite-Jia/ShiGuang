package cn.home.shiguang;
import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.*;
import android.database.Cursor;
import android.os.*;
import android.provider.MediaStore;
import android.util.Base64;
import android.Manifest;
import java.io.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;

public final class BackupJob extends JobService {
    static final int PERIOD=97, ONCE=98;
    static final AtomicBoolean running=new AtomicBoolean();
    static final Object gate=new Object();
    static boolean auto(Context c){return Nas.prefs(c).getBoolean("auto",false);}
    static boolean has(Context c,String p){return c.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}
    static boolean full(Context c){
        if(Build.VERSION.SDK_INT<33)return has(c,Manifest.permission.READ_EXTERNAL_STORAGE);
        return has(c,Manifest.permission.READ_MEDIA_IMAGES)&&has(c,Manifest.permission.READ_MEDIA_VIDEO);
    }
    static boolean allowed(Context c){
        return full(c)||(Build.VERSION.SDK_INT>=33&&(has(c,Manifest.permission.READ_MEDIA_IMAGES)||has(c,Manifest.permission.READ_MEDIA_VIDEO)))
            ||(Build.VERSION.SDK_INT>=34&&has(c,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED));
    }
    static JobInfo.Builder builder(Context c,int id){
        return new JobInfo.Builder(id,new ComponentName(c,BackupJob.class))
            .setRequiredNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build())
            .setBackoffCriteria(60000L,JobInfo.BACKOFF_POLICY_EXPONENTIAL);
    }

    static final int WATCH=99, WATCH_NEXT=100;
    static final AtomicBoolean again=new AtomicBoolean();
    static boolean schedule(Context c,boolean now){
        if(!auto(c)||!allowed(c))return false;
        JobScheduler q=c.getSystemService(JobScheduler.class);
        try{
            if(q.getPendingJob(PERIOD)==null)q.schedule(builder(c,PERIOD).setPeriodic(900000).setPersisted(true).build());
        }catch(RuntimeException ignored){}
        try{if(q.getPendingJob(WATCH)==null&&q.getPendingJob(WATCH_NEXT)==null)watch(c,WATCH);}catch(RuntimeException ignored){}
        if(!now)return true;
        if(running.get()){again.set(true);return true;}
        try{
            return q.getPendingJob(ONCE)!=null||q.schedule(builder(c,ONCE).setMinimumLatency(0).build())==JobScheduler.RESULT_SUCCESS;
        }catch(RuntimeException e){return false;}
    }
    static void watch(Context c,int id){
        if(!auto(c)||!allowed(c))return;
        try{
            JobInfo.TriggerContentUri trigger=new JobInfo.TriggerContentUri(Uri.parse("content://media"),
                JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS);
            c.getSystemService(JobScheduler.class).schedule(builder(c,id).addTriggerContentUri(trigger)
                .setTriggerContentUpdateDelay(4000).setTriggerContentMaxDelay(25000).build());
        }catch(RuntimeException ignored){}
    }
    static void change(Context c,boolean on){
        synchronized(gate){
            Nas.prefs(c).edit().putBoolean("auto",on).putString("ticket",UUID.randomUUID().toString())
                .putString("status",on?"正在准备备份":"已暂停自动备份").apply();
            if(on)start(c);
            else{
                JobScheduler q=c.getSystemService(JobScheduler.class);q.cancel(PERIOD);q.cancel(ONCE);q.cancel(WATCH);q.cancel(WATCH_NEXT);
            }
        }
    }
    static void start(Context context){
        Context c=context.getApplicationContext();
        if(!auto(c)||!allowed(c))return;
        schedule(c,false);
        if(Nas.wifi(c)==null){schedule(c,true);return;}
        begin(c,null,null);
    }
    Work current;
    public boolean onStartJob(JobParameters params){
        // Replacing a running content job cancels its transfer. Arm the other ID instead.
        int id=params.getJobId();
        if(id==WATCH||id==WATCH_NEXT){
            if(running.get()){
                again.set(true);
                new Handler(getMainLooper()).postDelayed(()->schedule(this,false),500);
                return false;
            }
            watch(this,id==WATCH?WATCH_NEXT:WATCH);
        }
        return begin(this,params,this);
    }
    static boolean begin(Context c,JobParameters params,BackupJob service){
        if(!auto(c)||!allowed(c))return false;
        if(!running.compareAndSet(false,true)){again.set(true);return false;}
        Work w=new Work(c.getApplicationContext());
        if(service!=null){service.current=w;w.jobId=params.getJobId();}
        new Thread(()->{
            boolean retry=false;
            try{retry=w.process();}
            catch(InterruptedException e){retry=true;}
            catch(Exception e){
                retry=!(e instanceof Nas.Fail&&((Nas.Fail)e).code==401);
                w.status(Nas.hint(e)+(retry?" · 稍后重试":""));
            }finally{
                boolean later=retry;
                new Handler(Looper.getMainLooper()).post(()->{
                    running.set(false);
                    if(service!=null&&service.current==w){
                        service.current=null;service.jobFinished(params,params.getJobId()==ONCE&&later&&auto(c));
                    }
                    if(params!=null&&params.getJobId()>=WATCH)
                        new Handler(Looper.getMainLooper()).postDelayed(()->schedule(c,false),750);
                    if(again.getAndSet(false))schedule(c,true);
                    else if(later&&params==null&&auto(c)){
                        try{c.getSystemService(JobScheduler.class).schedule(builder(c,ONCE).setMinimumLatency(60000).build());}
                        catch(RuntimeException ignored){}
                    }
                });
            }
        },"album-sync").start();
        return true;
    }
    public boolean onStopJob(JobParameters params){
        if(current!=null&&current.jobId==params.getJobId()){current.status("等待系统继续备份");current.cancelled=true;current=null;}
        return auto(this)&&params.getJobId()==ONCE;
    }
    static final class Media {
        long size,modified,date; Uri uri;String ext,cache,proofKey;File file;
    }
    static final class Work {
        final Context c;final SharedPreferences p;final String ticket;
        volatile boolean cancelled;int jobId;
        Nas nas;
        int chunkSize=4194304;
        final byte[] block=new byte[131072];
        // Only the coordinator touches the index, counters and in-flight map.
        int done,added,errors,skipped,count;
        String reason="";
        boolean stop;
        final Map<String,Long> remote=new HashMap<>();
        final Set<String> bin=new HashSet<>();
        final Map<Future<String>,Prepared> pending=new HashMap<>();
        final Set<String> sending=new HashSet<>();
        final ArrayDeque<byte[]> buffers=new ArrayDeque<>();
        CompletionService<String> results;
        final Meter meter=new Meter();
        final class Meter {
            // Sample aggregate payload over five seconds of active requests.
            final ArrayDeque<long[]> samples=new ArrayDeque<>();
            long bytes,activeMs,start,reported;
            int active,completed;
            final LinkedHashMap<Prepared,Long> large=new LinkedHashMap<>();
            synchronized void progress(int n){completed=n;report(0);}
            synchronized void begin(Prepared f,long pos){
                if(active++==0)start=SystemClock.elapsedRealtime();
                if(f.item.size>chunkSize)large.put(f,pos);
                report(0);
            }
            synchronized void sent(Prepared f,int n,long pos){
                if(f.item.size>chunkSize)large.put(f,pos);
                report(n);
            }
            synchronized void finished(Prepared f){large.remove(f);}
            synchronized void end(){
                if(--active==0)activeMs+=SystemClock.elapsedRealtime()-start;
                report(0);
            }
            synchronized void report(int n){
                bytes+=n;
                long now=SystemClock.elapsedRealtime();
                long t=activeMs+(active>0?now-start:0);
                if(samples.isEmpty()||t-samples.getLast()[0]>=250)samples.add(new long[]{t,bytes});
                while(samples.size()>1&&t-samples.getFirst()[0]>5000)samples.removeFirst();
                if(now-reported<650)return;
                reported=now;
                long[] first=samples.getFirst();
                long elapsed=t-first[0];
                String info=active==0?"准备文件":"正在上传";
                if(active>0&&elapsed>=500&&bytes>first[1])
                    info=String.format(Locale.ROOT,"上传 %.1f MiB/s",(bytes-first[1])*1000.0/elapsed/1048576);
                if(!large.isEmpty()){
                    StringJoiner values=new StringJoiner("、");
                    for(Map.Entry<Prepared,Long> e:large.entrySet())
                        values.add(e.getValue()*100/e.getKey().item.size+"%");
                    info+=" · 大文件 "+values;
                }
                status("备份中  "+completed+" / "+count+" · "+info);
            }
        }
        static final class Prepared {
            Media item;String name,sha;byte[] small;
        }
        Work(Context c){this.c=c;p=Nas.prefs(c);ticket=p.getString("ticket","");}
        boolean valid(){return !cancelled&&auto(c)&&ticket.equals(p.getString("ticket",""));}
        void guard()throws InterruptedException{if(!valid())throw new InterruptedException();}
        void status(String s){synchronized(gate){if(valid())p.edit().putString("status",s).apply();}}
        String ext(String n){
            String e=n.substring(n.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
            return e.matches("jpe?g|png|heic|heif|webp|gif|bmp|avif|dng|mp4|mov|m4v|3gp|webm|mkv|avi|mts|3gpp|ts|jxl|tiff?")?e:null;
        }
        void visit(File folder,Map<String,Media> data,int depth)throws Exception{
            if(depth>8||java.nio.file.Files.isSymbolicLink(folder.toPath()))return;
            File[] files=folder.listFiles();if(files==null)return;
            for(File f:files){
                guard();
                if(f.isHidden()||java.nio.file.Files.isSymbolicLink(f.toPath()))continue;
                if(f.isDirectory()){visit(f,data,depth+1);continue;}
                String suffix=ext(f.getName());
                if(suffix==null||f.length()<=0)continue;
                String key=f.getAbsolutePath().toLowerCase(Locale.ROOT);
                Media m=data.get(key);
                if(m!=null){m.file=f;continue;}
                if(System.currentTimeMillis()-f.lastModified()<10000)continue;
                m=new Media();m.file=f;m.date=f.lastModified();m.ext=suffix;m.size=f.length();
                m.cache="fs"+key+"_"+m.date+"_"+m.size;data.put(key,m);
            }
        }
        List<Media> scan()throws Exception{
            LinkedHashMap<String,Media> data=new LinkedHashMap<>();
            if(!allowed(c))throw new Nas.Fail(403,"请重新允许访问照片和视频");
            Map<String,String> versions=new HashMap<>();
            int queries=0;
            for(int i=0;i<2;i++){
                if(Build.VERSION.SDK_INT>=33&&!has(c,i==0?Manifest.permission.READ_MEDIA_IMAGES:Manifest.permission.READ_MEDIA_VIDEO)
                    &&!has(c,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))continue;
                Uri base=i==0?MediaStore.Images.Media.EXTERNAL_CONTENT_URI:MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                String[] cols={"_id","_size","date_modified","datetaken","_display_name","relative_path","_data","generation_modified","volume_name"};
                try(Cursor cur=c.getContentResolver().query(base,cols,"is_pending=0 AND is_trashed=0",null,"date_modified DESC")){
                    if(cur==null)continue;
                    queries++;
                    while(cur.moveToNext()){
                        guard();
                        String rel=cur.getString(5),n=cur.getString(4),path=cur.getString(6);
                        if(n==null||n.startsWith("."))continue;
                        if(rel==null||rel.isEmpty())continue;
                        rel=(rel.replace('\\','/')+"/").replaceAll("/+","/").toLowerCase(Locale.ROOT);
                        if(!rel.startsWith("dcim/camera/")||rel.contains("/."))continue;
                        Media m=new Media();
                        m.uri=ContentUris.withAppendedId(base,cur.getLong(0));m.size=cur.getLong(1);
                        m.modified=cur.getLong(2);m.date=cur.getLong(3);
                        if(m.date<=0||m.date>System.currentTimeMillis()+86400000L)m.date=m.modified*1000L;
                        if(m.date<0||m.date>9999999999999L)m.date=0;
                        m.ext=ext(n);if(m.ext==null)m.ext=i==0?"jpg":"mp4";
                        String volume=cur.getString(8);
                        if(volume!=null){
                            Uri table=i==0?MediaStore.Images.Media.getContentUri(volume):MediaStore.Video.Media.getContentUri(volume);
                            String version=versions.computeIfAbsent(volume,v->BackupProof.version(c,v));
                            m.proofKey=ProofIndex.key(version,ContentUris.withAppendedId(table,cur.getLong(0)),cur.getLong(7),m.size,m.modified);
                        }
                        m.cache="v3_"+i+"_"+cur.getLong(0)+"_"+cur.getLong(7)+"_"+m.size+"_"+m.modified+"_"+m.date;
                        data.put(path==null?m.uri.toString():path.toLowerCase(Locale.ROOT),m);
                    }
                }catch(RuntimeException ignored){}
            }
            if(full(c))visit(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),"Camera"),data,0);
            if(queries==0&&data.isEmpty())throw new Nas.Fail(403,"无法读取相机目录，请检查媒体权限");
            List<Media> list=new ArrayList<>(data.values());
            Collections.sort(list,(a,b)->Long.compare(b.date,a.date));
            return list;
        }
        boolean process()throws Exception{
            guard();nas=Nas.restore(c);
            if(nas==null||nas.user.equals("manager"))return false;
            status("正在扫描 DCIM/Camera");
            List<Media> data=scan();
            int lanes=1;count=data.size();
            status("发现 "+data.size()+" 项，正在连接 A97");
            JSONObject page=nas.list(nas.root);guard();
            JSONArray arr=page.getJSONArray("files");
            for(int i=0;i<arr.length();i++){
                JSONObject o=arr.getJSONObject(i);
                remote.put(Uri.decode(o.getString("href").split("\\?",2)[0]),o.optLong("sz"));
            }
            JSONArray trash;
            try{
                JSONObject index=nas.post("/bin",new JSONObject());
                if(index.optInt("chunk")==16777216)chunkSize=16777216;
                if(index.optInt("parallel")>=2)lanes=2;
                trash=index.getJSONArray("items");
            }
            catch(Nas.Fail error){throw error;}
            catch(IOException error){throw new Nas.Fail(503,"发现 "+data.size()+" 项，无法连接 A97 备份服务（3924）");}
            for(int i=0;i<trash.length();i++)bin.add(trash.getJSONObject(i).getString("hash"));
            ExecutorService pool=Executors.newFixedThreadPool(lanes);
            results=new ExecutorCompletionService<>(pool);
            try{
                for(Media m:data){
                    guard();
                    if(stop)break;
                    meter.progress(done);
                    String old=p.getString(m.cache,"");
                    if(old.length()==64&&bin.contains(old)){skipped++;done++;continue;}
                    if(remote.getOrDefault(old,-1L)==m.size&&m.size>0){done++;continue;}
                    Prepared f=new Prepared();f.item=m;
                    try{prepare(f);}
                    catch(InterruptedException e){throw e;}
                    catch(Exception e){recycle(f);failure(e);continue;}
                    // One file may be hashing while both workers are busy. Never
                    // submit the same digest twice to a shared partial file.
                    while(pending.size()>=lanes||sending.contains(f.sha))finish();
                    if(stop){recycle(f);break;}
                    if(bin.contains(f.sha)){success(f,f.sha);recycle(f);}
                    else if(remote.getOrDefault(f.name,-1L)==m.size){success(f,f.name);recycle(f);}
                    else{
                        sending.add(f.sha);
                        pending.put(results.submit(()->upload(f)),f);
                    }
                }
                while(!pending.isEmpty())finish();
                errors+=count-done;
            }finally{
                if(!pending.isEmpty())cancelled=true;
                pool.shutdownNow();
            }
            synchronized(gate){
                guard();
                String s=data.isEmpty()?"未找到可访问的相机照片或视频":"相机 "+data.size()+" 项 · 已备份 "+(data.size()-errors-skipped)+" 项";
                if(added>0)s+="（新增 "+added+"）";
                if(skipped>0)s+="\n已跳过回收站 "+skipped+" 项";
                if(errors>0)s+="\n"+errors+" 项未完成 · "+reason;
                p.edit().putString("status",s).putLong("last",System.currentTimeMillis()).apply();
            }
            return errors>0;
        }
        void finish()throws InterruptedException{
            Future<String> job=results.take();
            Prepared f=pending.remove(job);sending.remove(f.sha);meter.finished(f);
            try{success(f,job.get());}
            catch(ExecutionException e){
                Throwable cause=e.getCause();
                if(cause instanceof InterruptedException)throw (InterruptedException)cause;
                if(cause instanceof Error)throw (Error)cause;
                failure((Exception)cause);
            }finally{recycle(f);}
        }
        void recycle(Prepared f){if(f.small!=null)buffers.add(f.small);}
        void failure(Exception ex){
            done++;errors++;
            reason=ex instanceof FileNotFoundException||ex instanceof EOFException?"文件正在写入或暂时无法读取":Nas.hint(ex);
            if(Nas.wifi(c)==null||ex instanceof Nas.Fail&&Arrays.asList(401,403,507).contains(((Nas.Fail)ex).code))stop=true;
        }
        void success(Prepared f,String result)throws InterruptedException{
            synchronized(gate){guard();p.edit().putString(f.item.cache,result).apply();}
            if(result.length()==64){skipped++;bin.add(result);}
            else if(remote.put(result,f.item.size)==null)added++;
            meter.progress(++done);
        }
        void prepare(Prepared f)throws Exception{
            Media m=f.item;
            byte[] buf=block;
            boolean cached=chunkSize>4194304&&m.size>0&&m.size<=8388608&&Runtime.getRuntime().maxMemory()>=(192L<<20);
            if(cached)f.small=buffers.isEmpty()?new byte[8388608]:buffers.removeFirst();
            byte[] small=f.small;
            MessageDigest id=MessageDigest.getInstance("SHA-256");
            long total=0;
            try(InputStream in=stream(m)){
                int n;
                while((n=in.read(buf))!=-1){
                    guard();meter.report(0);id.update(buf,0,n);
                    if(cached&&total+n<=small.length)System.arraycopy(buf,0,small,(int)total,n);
                    else cached=false;
                    total+=n;
                }
            }
            if(total==0)throw new EOFException();
            m.size=total;
            StringBuilder sig=new StringBuilder();
            for(byte b:id.digest())sig.append(String.format(Locale.ROOT,"%02x",b&255));
            if(!cached){recycle(f);f.small=null;}
            f.sha=sig.toString();
            f.name="SG_"+String.format(Locale.ROOT,"%013d",m.date)+"_"+f.sha.substring(0,24)+"."+m.ext;
        }
        String upload(Prepared f)throws Exception{
            Media m=f.item;String name=f.name,sha=f.sha;long total=m.size;
            byte[] buf=new byte[131072],small=f.small;
            boolean cached=small!=null;
            long pos=0;
            try(InputStream in=cached?new ByteArrayInputStream(small,0,(int)total):stream(m)){
                boolean init=chunkSize==4194304||total>chunkSize;
                while(pos<total){
                    guard();
                    long len=init?0:Math.min(chunkSize,total-pos);
                    HttpsURLConnection h=nas.side("/chunk");
                    if(len>0)meter.begin(f,pos);
                    try{
                        h.setDoOutput(true);h.setFixedLengthStreamingMode(len);
                        h.setRequestProperty("Content-Type","application/octet-stream");
                        h.setRequestProperty("X-Name",name);h.setRequestProperty("X-Sha256",sha);
                        h.setRequestProperty("X-Total",Long.toString(total));h.setRequestProperty("X-Offset",Long.toString(pos));
                        try(OutputStream out=h.getOutputStream()){
                            long remain=len;
                            while(remain>0){
                                guard();int n=in.read(buf,0,(int)Math.min(buf.length,remain));if(n<=0)throw new EOFException();
                                out.write(buf,0,n);remain-=n;
                                meter.sent(f,n,pos+len-remain);
                            }
                        }
                        JSONObject reply=new JSONObject(new String(Nas.read(h,4096),StandardCharsets.UTF_8));
                        if(reply.optBoolean("deleted"))return sha;
                        long next=reply.getLong("offset");
                        if(next<0||next>total||!init&&next!=pos+len)throw new IOException();
                        if(init&&next<total){
                            while(pos<next){
                                guard();long n=in.skip(next-pos);
                                if(n<=0){if(in.read()==-1)throw new EOFException();n=1;}pos+=n;
                            }
                        }
                        init=false;pos=next;
                    }finally{if(len>0)meter.end();h.disconnect();}
                }
            }
            guard();
            ProofIndex.uploaded(nas,m.proofKey,name,total,m.date/1000,sha);
            return name;
        }
        InputStream stream(Media m)throws IOException{
            if(m.uri!=null)try{
                InputStream in=c.getContentResolver().openInputStream(m.uri);if(in!=null)return in;
            }catch(FileNotFoundException|SecurityException e){if(m.file==null)throw e;m.proofKey=null;}
            if(m.file!=null)return new FileInputStream(m.file);
            throw new FileNotFoundException();
        }
    }
}
