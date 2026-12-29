package cn.home.shiguang.admin;

import android.os.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.spec.*;
import javax.net.ssl.*;
import org.json.*;
import static cn.home.shiguang.admin.Vault.*;

final class Transfer {
    // The public key is passed via the USB operator. The device-only private key is ephemeral.
    static void receive(Host h)throws Exception{
        KeyPairGenerator gen=KeyPairGenerator.getInstance("EC");gen.initialize(new ECGenParameterSpec("secp256r1"));
        h.migration=gen.generateKeyPair();h.status("等待本机迁移 · 原服务不受影响");
        while(!h.closed&&!h.active){
            try(Socket raw=new Socket()){
                raw.connect(new InetSocketAddress("127.0.0.1",3936),2000);raw.setSoTimeout(150000);
                SSLSocketFactory sf=(SSLSocketFactory)SSLSocketFactory.getDefault();
                try(SSLSocket s=(SSLSocket)sf.createSocket(raw,Host.IP,3936,true)){
                    SSLParameters p=s.getSSLParameters();p.setEndpointIdentificationAlgorithm("HTTPS");s.setSSLParameters(p);s.startHandshake();
                    DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream(),131072));
                    DataOutputStream out=new DataOutputStream(s.getOutputStream());
                    byte[] nonce=new byte[32];in.readFully(nonce);
                    Signature auth=Signature.getInstance("SHA256withECDSA");auth.initSign(h.migration.getPrivate());
                    auth.update(bytes("SGHost-v2"));auth.update(nonce);byte[] sig=auth.sign();
                    out.writeShort(sig.length);out.write(sig);out.flush();
                    int n=in.readInt();if(n<=0||n>1048576)throw new IOException();
                    byte[] b=new byte[n];in.readFully(b);JSONObject j=new JSONObject(str(b));h.load(j);
                    h.status("正在接收本机预览缓存");h.imported=0;
                    byte[] buf=new byte[262144];
                    for(;;){
                        String name=in.readUTF();if(name.isEmpty())break;
                        long length=in.readLong();
                        if(!name.matches("[0-9a-f]{64}(-hd)?\\.(mp4|jpg)")||length<=0||length>(5L<<30)||h.root.getUsableSpace()-length<Album.RESERVE)throw new IOException();
                        File dst=new File(h.media.dir,name),tmp=new File(h.media.dir,"incoming.tmp");
                        try(FileOutputStream stream=new FileOutputStream(tmp)){
                            while(length>0){int nr=in.read(buf,0,(int)Math.min(length,buf.length));if(nr<0)throw new EOFException();stream.write(buf,0,nr);length-=nr;}
                        }
                        if(!tmp.renameTo(dst))throw new IOException();
                        h.imported++;
                    }
                    // The source retains its configuration and private cache for rollback.
                    Vault.secret(true);h.status("正在交接相册端口");out.writeByte('R');out.flush();
                    if(in.readByte()!='G')throw new IOException();
                    h.syncPorts(false);
                    if(!h.up(2)||(h.accounts.live()&&(!h.up(0)||!h.up(1)))){h.closePorts(true);throw new BindException();}
                    try{save(h,j);}catch(Exception e){h.closePorts(true);throw e;}
                    h.activate();out.writeByte('L');out.flush();
                    return;
                }
            }catch(ConnectException ignored){}
            catch(Exception e){
                if(h.active)return;
                h.status("迁移中断 · "+e.getClass().getSimpleName());
                android.util.Log.w("SGHost","import "+e.getClass().getSimpleName()+" "+e.getStackTrace()[0]);
            }
            Thread.sleep(1600);
        }
    }
}
