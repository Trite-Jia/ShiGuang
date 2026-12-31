package cn.home.shiguang.admin;

import android.app.*;
import cn.home.shiguang.link.HomeLink;
import android.content.*;
import android.net.*;
import android.net.wifi.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.json.*;
import static cn.home.shiguang.admin.Vault.*;

public final class Host extends Service {
    static final boolean LAB=false;
    static final String IP=LAB?"127.0.0.1":HomeLink.ORIGINAL;
    static volatile Host current;
    static final String CHANNEL="host";
    File root;
    volatile HomeLink link=HomeLink.original();
    volatile boolean portable;
    volatile long reserve=Album.RESERVE;
    volatile HomeLink.Lan lan;
    String address(){return LAB?IP:link.ip;}
    Accounts accounts;Previews media;Album album;
    volatile SSLContext tls;
    final ServerSocket[] ports=new ServerSocket[3];
    final ThreadPoolExecutor pool=new ThreadPoolExecutor(0,16,30,TimeUnit.SECONDS,new SynchronousQueue<>());
    final Set<Socket> clients=ConcurrentHashMap.newKeySet();
    final ScheduledExecutorService clock=Executors.newSingleThreadScheduledExecutor();
    volatile String stage="服务启动中",codecError="";
    volatile boolean active,closed;
    volatile boolean waitingForStorage;
    volatile int imported,converted;
    volatile KeyPair migration;
    PowerManager.WakeLock wake;
    WifiManager.WifiLock wifi;
    ConnectivityManager.NetworkCallback callback;
    final long created=SystemClock.elapsedRealtime();
    static void launch(Context c){
        try{c.startForegroundService(new Intent(c,Host.class));}catch(RuntimeException ignored){}
    }
    static boolean migrating(Context c){return c.getSharedPreferences("migration",0).getBoolean("legacy",false)&&!exists(c);}
    static boolean configured(Context c){return LAB||exists(c)||migrating(c);}
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int f,int id){return START_STICKY;}
    @Override public void onCreate(){
        super.onCreate();current=this;
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"家庭相册运行状态",NotificationManager.IMPORTANCE_LOW));
        startForeground(3923,note(stage));
        root=LAB?new File(getFilesDir(),"lab/Albums"):new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),"A97Albums");
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Shiguang:HomeNAS");wake.acquire();
        wifi=getApplicationContext().getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"Shiguang:WiFi");
        try{wifi.acquire();}catch(Exception ignored){}
        callback=new ConnectivityManager.NetworkCallback(){
            public void onLost(Network n){tick();}
            public void onLinkPropertiesChanged(Network n,LinkProperties p){tick();}
            public void onAvailable(Network n){tick();}
        };
        try{getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),callback);}catch(Exception ignored){}
        clock.execute(this::init);
        clock.scheduleWithFixedDelay(this::watch,5,12,TimeUnit.SECONDS);
        clock.scheduleWithFixedDelay(()->{if(active&&accounts.live())media.scan();},15,15,TimeUnit.MINUTES);
    }
    static boolean storageReady(){
        return LAB||(Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())&&Environment.isExternalStorageManager());
    }
    void tick(){if(!closed)try{clock.execute(this::watch);}catch(Exception ignored){}}
    Notification note(String s){
        Intent action=new Intent(this,Main.class);
        if(!LAB&&!Environment.isExternalStorageManager())action=new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,android.net.Uri.parse("package:"+getPackageName()));
        PendingIntent p=PendingIntent.getActivity(this,0,action,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setContentTitle("拾光管家 · 家庭相册").setContentText(s).setSmallIcon(android.R.drawable.stat_sys_upload_done).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(p).build();
    }
    void status(String s){
        if(!s.equals(stage)){
            stage=s;try{getSystemService(NotificationManager.class).notify(3923,note(s));}catch(Exception ignored){}
        }
    }
    void init(){
        try{
            if(!storageReady()){waitingForStorage=true;status("等待存储 · 点此检查文件权限");return;}
            waitingForStorage=false;
            if(LAB&&!exists(this)){
                root.mkdirs();new File(root,"me").mkdirs();
                try(InputStream in=getAssets().open("lab.json")){
                    ByteArrayOutputStream buf=new ByteArrayOutputStream();byte[] b=new byte[4096];for(int n;(n=in.read(b))>0;)buf.write(b,0,n);
                    save(this,new JSONObject(str(buf.toByteArray())));
                }
            }
            if(exists(this)){load(read(this));activate();}
            else if(migrating(this))Transfer.receive(this);
            else stopSelf();
        }catch(Throwable e){waitingForStorage=true;status("本机初始化重试中 · "+e.getClass().getSimpleName());android.util.Log.w("SGHost","init "+e.getClass().getSimpleName()+" "+e.getStackTrace()[0]);}
    }
    void load(JSONObject j)throws Exception{
        portable=j.optInt("format")==3;
        if(portable){
            link=HomeLink.pinned(j.getString("address"),j.getString("fingerprint"));
            root=new File(Provision.folder(),"Albums");
            reserve=Provision.reserve(root);
        }
        root=root.getCanonicalFile();
        if(!root.isDirectory()||!root.canWrite()||!root.canRead())throw new IOException();
        tls=portable?Provision.context(link.pin):tls(this,j);accounts=new Accounts(this,j);
        for(String u:accounts.names())if(!Accounts.name(u)||(!u.equals("manager")&&!new File(root,u).isDirectory()))throw new IOException();
        if(media==null)media=new Previews(this);
        album=new Album(this);
    }
    void activate(){
        active=true;migration=null;watch();if(accounts.live())media.scan();
    }
    boolean network(){
        if(LAB)return true;
        try{lan=HomeLink.lan(this,address());}catch(Exception ignored){lan=null;}
        return lan!=null;
    }
    void watch(){
        if(closed)return;
        if(!active){
            if(waitingForStorage&&storageReady())init();
            return;
        }
        try{
            if(!storageReady()||!root.canRead()||!root.canWrite()){
                closePorts(true);waitingForStorage=true;status("等待存储 · 点此检查文件权限");return;
            }
            if(waitingForStorage){waitingForStorage=false;media.rescan();}
            if(!network()){closePorts(true);status("等待家庭 Wi-Fi · "+address());return;}
            syncPorts(false);
            status(!up(2)?"管理端口未就绪":!accounts.live()?"相册已暂停 · 管家在线":up(0)&&up(1)?"家庭相册在线 · "+address():"正在恢复相册端口");
        }catch(Exception e){status("正在重新连接");}
    }
    synchronized boolean up(int i){return ports[i]!=null&&!ports[i].isClosed();}
    synchronized void closePorts(boolean all){
        for(int i=0;i<(all?3:2);i++){
            if(ports[i]!=null)try{ports[i].close();}catch(IOException ignored){}
            ports[i]=null;
        }
        for(Socket s:clients)if(all||s.getLocalPort()!=3925)try{s.close();}catch(Exception ignored){}
    }
    void syncPorts(boolean restart){
        boolean live=accounts.live();if(!network()||closed||!storageReady())return;
        synchronized(this){
            if(restart||!live)closePorts(false);
            for(int i=live?0:2;i<3;i++)if(!up(i))listen(i);
        }
    }
    void listen(int i){
        ServerSocket s=null;
        try{
            SSLServerSocket server=(SSLServerSocket)tls.getServerSocketFactory().createServerSocket();s=server;
            server.setReuseAddress(true);server.setEnabledProtocols(new String[]{"TLSv1.2","TLSv1.3"});
            server.bind(new InetSocketAddress(address(),3923+i),28);ports[i]=server;
            new Thread(()->{
                try{
                    while(!server.isClosed()){
                        SSLSocket client=(SSLSocket)server.accept();
                        String who=client.getInetAddress().getHostAddress();
                        HomeLink.Lan local=lan;
                        if(!(LAB?client.getInetAddress().isLoopbackAddress():
                            portable?local!=null&&local.contains(who):who.startsWith("192.168.0."))){client.close();continue;}
                        clients.add(client);
                        try{pool.execute(()->{
                            try{client.setTcpNoDelay(true);new Http(this,i,client).serve();}
                            catch(Exception ignored){}finally{clients.remove(client);try{client.close();}catch(Exception ignored){}}
                        });}catch(RejectedExecutionException e){clients.remove(client);client.close();}
                    }
                }catch(Exception ignored){}finally{try{server.close();}catch(IOException ignored){}}
            },"Album-"+i).start();
        }catch(Exception e){if(s!=null)try{s.close();}catch(Exception ignored){}}
    }
    @Override protected void dump(FileDescriptor fd,PrintWriter out,String[] args){
        out.println("SGHost "+stage+" active="+active+" uptime="+((SystemClock.elapsedRealtime()-created)/1000)+"s ports="+up(0)+"/"+up(1)+"/"+up(2)+" transferred="+imported+" encoded="+converted+" codec="+codecError);
        if(migration!=null)out.println("SGPUB="+b64(migration.getPublic().getEncoded()));
        if(active)out.println("SGStatus accounts="+accounts.names().size()+" thumbs="+media.count(".jpg")+" hd="+media.count("-hd.mp4")+" smooth="+(media.count(".mp4")-media.count("-hd.mp4"))+" pending="+media.jobs.size());
    }
    @Override public void onDestroy(){
        closed=true;active=false;current=null;clock.shutdownNow();closePorts(true);pool.shutdownNow();
        if(media!=null)media.shutdown();
        try{getSystemService(ConnectivityManager.class).unregisterNetworkCallback(callback);}catch(Exception ignored){}
        if(wake!=null&&wake.isHeld())wake.release();
        if(wifi!=null&&wifi.isHeld())wifi.release();
        super.onDestroy();
    }
}
