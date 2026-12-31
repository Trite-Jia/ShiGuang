package cn.home.shiguang.admin;

import android.graphics.*;
import android.media.*;
import android.util.Size;
import org.json.*;
import java.util.*;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.*;
import static cn.home.shiguang.admin.Vault.*;
import static cn.home.shiguang.admin.Album.*;

final class Previews {
    final Host h;final File dir;
    final ExecutorService scans=Executors.newSingleThreadExecutor(),images=Executors.newSingleThreadExecutor();
    final LinkedBlockingDeque<Encode> videos=new LinkedBlockingDeque<>();
    final ConcurrentHashMap<String,Encode> jobs=new ConcurrentHashMap<>();
    final Set<String> original=ConcurrentHashMap.newKeySet(),seen=ConcurrentHashMap.newKeySet();
    final Map<String,Long> failed=new ConcurrentHashMap<>();
    final Thread worker;
    final java.util.concurrent.atomic.AtomicInteger transfers=new java.util.concurrent.atomic.AtomicInteger();
    volatile long quietAfter;
    void beginTransfer(){transfers.incrementAndGet();}
    void endTransfer(){
        quietAfter=android.os.SystemClock.elapsedRealtime()+12000;
        transfers.decrementAndGet();
    }
    boolean busy(){return transfers.get()>0||android.os.SystemClock.elapsedRealtime()<quietAfter;}
    // Old smooth copies are generated files in our private preview folder only.
    void retireSmooth(){
        java.util.regex.Pattern old=java.util.regex.Pattern.compile("[a-f0-9]{64}\\.mp4(?:\\.tmp)?");
        for(File f:files(dir)){
            if(old.matcher(f.getName()).matches()&&!Files.isSymbolicLink(f.toPath())&&f.isFile())f.delete();
        }
    }
    Previews(Host h){
        this.h=h;dir=new File(h.getNoBackupFilesDir(),"preview");dir.mkdirs();
        worker=new Thread(()->{
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            while(!Thread.interrupted()&&!h.closed)try{
                Encode job=videos.takeFirst();
                if(!job.urgent&&busy()){
                    videos.offerLast(job);
                    Thread.sleep(250);
                }else job.run();
            }catch(InterruptedException x){break;}catch(Exception ignored){}
        });
        scans.execute(this::retireSmooth);
        worker.start();
    }
    void shutdown(){worker.interrupt();scans.shutdownNow();images.shutdownNow();}
    int count(String s){int n=0;for(File f:files(dir))if(f.getName().endsWith(s))n++;return n;}
    String id(File f)throws Exception{
        String path=f.getAbsolutePath().substring(h.root.getAbsolutePath().length());
        return hex(sha(bytes(path+":"+f.length()+":"+f.lastModified()/1000)));
    }
    File copy(File f)throws Exception{return new File(dir,id(f)+"-hd.mp4");}
    File[] cache(File f)throws Exception{return new File[]{new File(dir,id(f)+".jpg"),copy(f)};}
    void rescan(){seen.clear();scan();}
    void scan(){
        scans.execute(()->{
            try{
                if(!h.accounts.live())return;
                for(String u:h.accounts.names())if(!u.equals("manager"))walk(new File(h.root,u),0);
                trim(0,false);trim(0,true);
            }catch(Exception ignored){}
        });
    }
    // Only scheduled work waits. Requests for visible items still use thumb() directly.
    boolean idle()throws InterruptedException{
        while(busy()&&!h.closed&&h.accounts.live())Thread.sleep(350);
        return !h.closed&&h.accounts.live()&&!Thread.currentThread().isInterrupted();
    }
    void walk(File d,int depth)throws Exception{
        if(depth>24||!d.getCanonicalFile().equals(d))return;
        File[] fs=files(d);Arrays.sort(fs,(a,b)->Long.compare(b.lastModified(),a.lastModified()));
        for(File f:fs){
            if(!idle())return;
            if(!safe(f.getName())||!f.getCanonicalFile().equals(f))continue;
            if(f.isDirectory())walk(f,depth+1);
            else if(media(f)&&seen.add(id(f)))prepare(f,false);
        }
    }
    void prepare(File f,boolean upload){
        try{
            File out=new File(dir,id(f)+".jpg");
            if(!out.isFile())images.execute(()->{
                try{if(idle()&&f.isFile())thumb(f);}
                catch(InterruptedException e){Thread.currentThread().interrupt();}
                catch(Exception ignored){}
            });
            if(video(f)&&(upload||f.length()<(256L<<20))){
                String mode=h.accounts.video().optString("mode");
                if(!mode.equals("manual"))enqueue(f,false);
            }
        }catch(Exception ignored){}
    }
    byte[] thumb(File f)throws Exception{
        String k=id(f);File dst=new File(dir,k+".jpg");
        if(dst.isFile()&&dst.length()<=262144)return Files.readAllBytes(dst.toPath());
        synchronized(images){
            if(dst.isFile()&&dst.length()<=262144)return Files.readAllBytes(dst.toPath());
            if(!f.isFile()||h.root.getUsableSpace()<h.reserve)return new byte[0];
            Bitmap bmp=null;
            try{
                if(video(f))bmp=ThumbnailUtils.createVideoThumbnail(f,new Size(448,448),null);
                else bmp=ImageDecoder.decodeBitmap(ImageDecoder.createSource(f),(d,i,s)->{
                    d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int w=i.getSize().getWidth(),y=i.getSize().getHeight(),m=Math.max(w,y);
                    if(m>448)d.setTargetSize(Math.max(1,w*448/m),Math.max(1,y*448/m));
                });
                ByteArrayOutputStream out=new ByteArrayOutputStream();bmp.compress(Bitmap.CompressFormat.JPEG,82,out);
                byte[] buf=out.toByteArray();if(buf.length>262144)return new byte[0];
                if(f.exists()&&id(f).equals(k)){
                    File temp=new File(dir,k+".tmp");Files.write(temp.toPath(),buf);temp.renameTo(dst);
                }
                return buf;
            }catch(Exception bad){return new byte[0];}finally{if(bmp!=null)bmp.recycle();}
        }
    }
    JSONObject play(File f)throws Exception{
        File out=copy(f);String k=out.getName();if(!out.isFile())enqueue(f,true);
        long n=out.length();
        return obj("size",n,"quality","hd","status",n>0?"ready":jobs.containsKey(k)?"waiting":"original");
    }
    void enqueue(File f,boolean urgent)throws Exception{
        File dst=copy(f);String k=dst.getName();
        if(dst.isFile()||original.contains(k)||failed.getOrDefault(k,0L)>System.currentTimeMillis())return;
        Encode job=new Encode(f,dst,urgent);
        Encode existing=jobs.putIfAbsent(k,job);
        if(existing!=null){
            if(urgent){
                existing.urgent=true;
                if(videos.remove(existing))videos.offerFirst(existing);
            }
        }else if(urgent)videos.offerFirst(job);
        else videos.offerLast(job);
    }
    final class Encode {
        final File f,dst;
        volatile boolean urgent;
        Encode(File source,File target,boolean now){f=source;dst=target;urgent=now;}
        void run(){
            String k=dst.getName();
            File tmp=new File(dir,k+".tmp");
            try{
                if(h.closed||!h.accounts.live()||!f.exists()||!dst.equals(copy(f)))return;
                if(!urgent&&"manual".equals(h.accounts.video().optString("mode")))return;
                if(!Transcode.run(Previews.this,f,tmp)){original.add(k);return;}
                if(f.exists()&&dst.equals(copy(f))&&tmp.length()>0&&tmp.renameTo(dst)){h.converted++;trim(0,false);}
            }catch(Exception e){failed.put(k,System.currentTimeMillis()+1800000);h.codecError=e.getClass().getSimpleName();}
            finally{tmp.delete();jobs.remove(k,this);}
        }
    }
    void trim(long incoming,boolean jpg){
        long budget=jpg?1L<<30:(long)h.accounts.video().optInt("cache",8)<<30;
        File[] fs=dir.listFiles((d,n)->n.endsWith(jpg?".jpg":"-hd.mp4"));if(fs==null)return;
        long total=incoming;for(File f:fs)total+=f.length();
        if(total<=budget)return;
        Arrays.sort(fs,Comparator.comparingLong(File::lastModified));
        for(File f:fs){if(total<=budget)break;long n=f.length();if(f.delete())total-=n;}
    }
}
