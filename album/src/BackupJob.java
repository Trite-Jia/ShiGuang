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
        final Map<Future<Void>,List<Prepared>> pending=new HashMap<>();
        final Set<Long> knownSizes=new HashSet<>();
        boolean batch,stage;
        String device;
        int limit=1;
        volatile int lanes=1;
        final List<Prepared> group=new ArrayList<>();
        int groupBytes;
        final Set<String> sending=new HashSet<>();
        final ArrayDeque<byte[]> buffers=new ArrayDeque<>();
        CompletionService<Void> results;
        final Meter meter=new Meter();
        final class Meter {
            // Sample aggregate payload over five seconds of active requests.
            final ArrayDeque<long[]> samples=new ArrayDeque<>();
            long bytes,activeMs,start,reported,adjusted,cooldown;
            synchronized void slowDown(){
                lanes=1;cooldown=SystemClock.elapsedRealtime()+8000;
            }
            // Hysteresis prevents a single short fluctuation from changing the pool.
            void adapt(long now,long elapsed,double rate){
                if(limit<3||elapsed<1500||now<cooldown||now-adjusted<2500)return;
                adjusted=now;
                if(rate<1.5)lanes=1;
                else if(lanes==1&&rate>3)lanes=2;
                else if(lanes==2&&rate>=10)lanes=3;
                else if(lanes==3&&rate<7)lanes=2;
            }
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
                if(active>0&&elapsed>=500&&bytes>first[1]){
                    double rate=(bytes-first[1])*1000.0/elapsed/1048576;
                    adapt(now,elapsed,rate);
                    info=String.format(Locale.ROOT,"上传 %.1f MiB/s",rate);
                }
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
            Media item;String key,name,sha,result;byte[] small;
            boolean staged;Exception error;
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
            count=data.size();
            status("发现 "+data.size()+" 项，正在连接 A97");
            JSONObject page=nas.list(nas.root);guard();
            JSONArray arr=page.getJSONArray("files");
            for(int i=0;i<arr.length();i++){
                JSONObject o=arr.getJSONObject(i);
                remote.put(Uri.decode(o.getString("href").split("\\?",2)[0]),o.optLong("sz"));
            }
            knownSizes.addAll(remote.values());
            JSONArray trash;
            boolean legacy;
            try{
                JSONObject index=nas.post("/bin",new JSONObject());
                if(index.optInt("chunk")==16777216)chunkSize=16777216;
                limit=Math.min(3,Math.max(1,index.optInt("parallel",1)));
                lanes=Math.min(2,limit);
                batch=index.optInt("batch")==1;
                legacy=index.optBoolean("legacyPartials");
                // Give old content-addressed partials a full recovery pass.
                // An orphan left by another device must not disable streaming forever.
                stage=index.optInt("staging")==1&&(!legacy||
                    p.getBoolean("legacyChecked_"+nas.user,false));
                if(stage){
                    device=p.getString("uploadDevice",null);
                    if(device==null){
                        device=UUID.randomUUID().toString();
                        synchronized(gate){guard();p.edit().putString("uploadDevice",device).apply();}
                    }
                }
                trash=index.getJSONArray("items");
            }
            catch(Nas.Fail error){throw error;}
            catch(IOException error){throw new Nas.Fail(503,"发现 "+data.size()+" 项，无法连接 A97 备份服务（3924）");}
            for(int i=0;i<trash.length();i++){
                JSONObject item=trash.getJSONObject(i);
                bin.add(item.getString("hash"));knownSizes.add(item.optLong("size"));
            }
            ExecutorService pool=Executors.newFixedThreadPool(limit);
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
                    try{
                        if(stage&&m.size>chunkSize&&old.isEmpty()&&!knownSizes.contains(m.size)){
                            f.staged=true;
                            f.key=hex(MessageDigest.getInstance("SHA-256").digest(
                                (device+"|"+m.cache+"|"+m.proofKey).getBytes(StandardCharsets.UTF_8)));
                        }else{prepare(f);f.key=f.sha;}
                    }
                    catch(InterruptedException e){throw e;}
                    catch(Exception e){recycle(f);failure(e);continue;}
                    if(sending.contains(f.key)){
                        flush();
                        while(sending.contains(f.key)&&!stop)finish();
                    }
                    if(stop){recycle(f);break;}
                    if(!f.staged&&bin.contains(f.sha)){success(f,f.sha);recycle(f);continue;}
                    if(!f.staged&&remote.getOrDefault(f.name,-1L)==m.size){success(f,f.name);recycle(f);continue;}
                    boolean pack=batch&&f.small!=null&&m.size<=(2<<20)&&
                        m.ext.matches("jpe?g|png|heic|heif|webp|gif|bmp|avif|dng|jxl|tiff?");
                    if(!pack||groupBytes+m.size>(6<<20))flush();
                    if(stop){recycle(f);break;}
                    group.add(f);groupBytes+=(int)Math.min(6<<20,m.size);sending.add(f.key);
                    if(!pack||group.size()>=8||groupBytes>=(6<<20))flush();
                }
                flush();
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
                SharedPreferences.Editor saved=p.edit().putString("status",s).putLong("last",System.currentTimeMillis());
                if(legacy&&errors==0)saved.putBoolean("legacyChecked_"+nas.user,true);
                saved.apply();
            }
            return errors>0;
        }
        void flush()throws InterruptedException{
            if(group.isEmpty())return;
            while(!stop&&pending.size()>=lanes)finish();
            if(stop)return;
            guard();
            List<Prepared> files=new ArrayList<>(group);
            group.clear();groupBytes=0;
            pending.put(results.submit(()->{
                guard();
                if(files.size()>1)uploadBatch(files);
                else{
                    Prepared f=files.get(0);
                    f.result=upload(f);
                }
                return null;
            }),files);
        }
        void finish()throws InterruptedException{
            Future<Void> job=results.take();
            List<Prepared> files=pending.remove(job);
            Exception problem=null;
            try{job.get();}
            catch(ExecutionException e){
                Throwable cause=e.getCause();
                if(cause instanceof InterruptedException)throw (InterruptedException)cause;
                if(cause instanceof Error)throw (Error)cause;
                problem=(Exception)cause;
            }
            for(Prepared f:files){
                sending.remove(f.key);meter.finished(f);
                if(problem!=null||f.error!=null)failure(problem!=null?problem:f.error);
                else{
                    guard();
                    if(f.result.length()!=64)
                        ProofIndex.uploaded(nas,f.item.proofKey,f.name,f.item.size,f.item.date/1000,f.sha);
                    success(f,f.result);
                }
                recycle(f);
            }
        }
        void recycle(Prepared f){
            if(f.small!=null&&f.small.length==8388608)buffers.add(f.small);
            f.small=null;
        }
        void failure(Exception ex){
            done++;errors++;meter.slowDown();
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
            if(cached){
                if(batch&&m.size<=(2<<20))f.small=new byte[(int)m.size];
                else f.small=buffers.isEmpty()?new byte[8388608]:buffers.removeFirst();
            }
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
            if(!cached)recycle(f);
            identify(f,id);
        }
        static String hex(byte[] digest){
            StringBuilder s=new StringBuilder(64);
            for(byte b:digest)s.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
            return s.toString();
        }
        void identify(Prepared f,MessageDigest id){
            f.sha=hex(id.digest());
            f.name="SG_"+String.format(Locale.ROOT,"%013d",f.item.date)+"_"+f.sha.substring(0,24)+"."+f.item.ext;
        }
        JSONObject response(HttpsURLConnection h)throws Exception{
            return new JSONObject(new String(Nas.read(h,8192),StandardCharsets.UTF_8));
        }
        void configure(HttpsURLConnection h,long n){
            h.setDoOutput(true);h.setFixedLengthStreamingMode(n);
            h.setRequestProperty("Content-Type","application/octet-stream");
        }
        void uploadBatch(List<Prepared> files)throws Exception{
            JSONArray rows=new JSONArray();
            int bytes=0;
            for(Prepared f:files){
                rows.put(new JSONObject().put("name",f.name).put("sha",f.sha).put("size",f.item.size));
                bytes+=(int)f.item.size;
            }
            byte[] header=rows.toString().getBytes(StandardCharsets.UTF_8);
            HttpsURLConnection h=nas.side("/batch");
            meter.begin(files.get(0),0);
            try{
                configure(h,4+header.length+bytes);
                try(DataOutputStream out=new DataOutputStream(h.getOutputStream())){
                    out.writeInt(header.length);out.write(header);
                    for(Prepared f:files){
                        int pos=0;
                        while(pos<f.item.size){
                            guard();int n=Math.min(131072,(int)f.item.size-pos);
                            out.write(f.small,pos,n);pos+=n;meter.sent(f,n,pos);
                        }
                    }
                }
                JSONArray replies=response(h).getJSONArray("items");
                if(replies.length()!=files.size())throw new IOException();
                for(int i=0;i<files.size();i++){
                    Prepared f=files.get(i);JSONObject r=replies.getJSONObject(i);
                    if(!f.sha.equals(r.getString("sha")))throw new IOException();
                    if(r.has("error")){
                        int code=r.getInt("error");
                        f.error=new Nas.Fail(code,code==507?"A97 可用空间不足":code==422?"照片校验失败":"照片上传失败，稍后重试");
                    }else if(r.getLong("offset")!=f.item.size)throw new IOException();
                    else f.result=r.optBoolean("deleted")?f.sha:f.name;
                }
            }finally{meter.end();h.disconnect();}
        }
        // Staged transfers have no final name until both peers have hashed
        // the original bytes. Re-read a resumed prefix locally, never re-send it.
        String upload(Prepared f)throws Exception{
            Media m=f.item;long total=m.size,pos=0;
            byte[] buf=new byte[131072];
            MessageDigest digest=f.staged?MessageDigest.getInstance("SHA-256"):null;
            try(InputStream in=f.small!=null?new ByteArrayInputStream(f.small,0,(int)total):stream(m)){
                boolean init=chunkSize==4194304||total>chunkSize;
                while(pos<total){
                    guard();
                    long len=init?0:Math.min(chunkSize,total-pos);
                    HttpsURLConnection h=nas.side(f.staged?"/stage":"/chunk");
                    if(len>0)meter.begin(f,pos);
                    try{
                        configure(h,len);
                        if(f.staged)h.setRequestProperty("X-Upload-Id",f.key);
                        else{
                            h.setRequestProperty("X-Name",f.name);
                            h.setRequestProperty("X-Sha256",f.sha);
                        }
                        h.setRequestProperty("X-Total",Long.toString(total));
                        h.setRequestProperty("X-Offset",Long.toString(pos));
                        try(OutputStream out=h.getOutputStream()){
                            long remain=len;
                            while(remain>0){
                                guard();int n=in.read(buf,0,(int)Math.min(buf.length,remain));
                                if(n<=0)throw new EOFException();
                                if(digest!=null)digest.update(buf,0,n);
                                out.write(buf,0,n);remain-=n;
                                meter.sent(f,n,pos+len-remain);
                            }
                        }
                        JSONObject reply=response(h);
                        if(!f.staged&&reply.optBoolean("deleted"))return f.sha;
                        long next=reply.getLong("offset");
                        if(next<0||next>total||!init&&next!=pos+len)throw new IOException();
                        if(init&&(f.staged||next<total)){
                            while(pos<next){
                                guard();
                                if(digest!=null){
                                    int n=in.read(buf,0,(int)Math.min(buf.length,next-pos));
                                    if(n<=0)throw new EOFException();
                                    digest.update(buf,0,n);pos+=n;meter.report(0);
                                }else{
                                    long n=in.skip(next-pos);
                                    if(n<=0){if(in.read()==-1)throw new EOFException();n=1;}pos+=n;
                                }
                            }
                        }
                        init=false;pos=next;
                    }finally{if(len>0)meter.end();h.disconnect();}
                }
                if(f.staged&&in.read()!=-1)throw new EOFException();
            }
            guard();
            if(f.staged){
                identify(f,digest);
                HttpsURLConnection h=nas.side("/seal");
                try{
                    configure(h,0);
                    h.setRequestProperty("X-Upload-Id",f.key);
                    h.setRequestProperty("X-Name",f.name);
                    h.setRequestProperty("X-Sha256",f.sha);
                    h.setRequestProperty("X-Total",Long.toString(total));
                    h.setRequestProperty("X-Offset",Long.toString(total));
                    h.getOutputStream().close();
                    JSONObject reply=response(h);
                    if(reply.getLong("offset")!=total)throw new IOException();
                    if(reply.optBoolean("deleted"))return f.sha;
                }finally{h.disconnect();}
            }
            return f.name;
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
