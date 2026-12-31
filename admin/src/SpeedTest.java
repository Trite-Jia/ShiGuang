package cn.home.shiguang.admin;

import android.os.SystemClock;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static cn.home.shiguang.admin.Accounts.check;
import static cn.home.shiguang.admin.Vault.obj;

// Authenticated diagnostics on the backup listener. Never accept file names or sizes.
final class SpeedTest {
    static final int SIZE=8<<20;
    final AtomicBoolean testing=new AtomicBoolean();
    long nextWrite;

    void run(Album album,Http q,String path)throws Exception{
        check(!q.head,400);
        if(path.equals("/speed/ping")){
            check(q.post&&q.left==0,400);q.json(obj("bytes",SIZE));return;
        }
        check(testing.compareAndSet(false,true),429);
        try{
            synchronized(album){check(album.active.isEmpty(),429);}
            album.media.beginTransfer();
            try{measure(album,q,path);}finally{album.media.endTransfer();}
        }finally{testing.set(false);}
    }
    void measure(Album album,Http q,String path)throws Exception{
        byte[] b=new byte[131072];
        switch(path){
            case "/speed/upload":
                check(q.post&&q.left==SIZE,400);
                while(q.left>0){
                    int n=q.in.read(b,0,Math.min(b.length,q.left));
                    if(n<=0)throw new EOFException();
                    q.left-=n;
                }
                q.json(obj("bytes",SIZE));return;
            case "/speed/download":
                check(!q.post,400);
                q.start(200,"application/octet-stream",SIZE,"");
                for(int i=0;i<SIZE;i+=b.length)q.out.write(b);
                return;
            case "/speed/write":
                check(q.post&&q.left==0,400);
                check(SystemClock.elapsedRealtime()>=nextWrite,429);
                check(album.part.getUsableSpace()>album.host.reserve+SIZE,507);
                nextWrite=SystemClock.elapsedRealtime()+15000;
                new java.util.Random().nextBytes(b);
                File temp=File.createTempFile(".speed-",".tmp",album.part);
                long ns;
                try{
                    long start=System.nanoTime();
                    try(FileOutputStream out=new FileOutputStream(temp)){
                        for(int i=0;i<SIZE;i+=b.length)out.write(b);
                        out.getFD().sync();
                    }
                    ns=System.nanoTime()-start;
                }finally{if(!temp.delete())throw new IOException();}
                q.json(obj("bytes",SIZE,"ns",ns));return;
            default:check(false,404);
        }
    }
}
