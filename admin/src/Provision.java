package cn.home.shiguang.admin;

import android.content.*;
import android.os.Environment;
import android.security.keystore.*;
import cn.home.shiguang.link.HomeLink;
import java.io.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;
import org.json.*;
import static cn.home.shiguang.admin.Vault.*;

/** One local identity per new deployment. No private material appears in invitations. */
final class Provision {
    private static final String KEY="shiguang-tls-v3";
    static File folder(){
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),"ShiGuang");
    }
    static long reserve(File disk){
        return Math.max(1L<<30,Math.min(20L<<30,disk.getTotalSpace()/20));
    }
    static KeyStore store()throws Exception{
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");keys.load(null);
        return keys;
    }
    static X509Certificate certificate(KeyStore keys)throws Exception{
        X509Certificate cert=(X509Certificate)keys.getCertificate(KEY);
        if(cert==null)throw new KeyStoreException();
        cert.checkValidity();cert.verify(cert.getPublicKey());return cert;
    }
    static X509Certificate createIdentity()throws Exception{
        KeyStore existing=store();
        if(existing.containsAlias(KEY))return certificate(existing);
        long now=System.currentTimeMillis();
        KeyPairGenerator gen=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
        gen.initialize(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
            .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA384,KeyProperties.DIGEST_SHA512)
            .setCertificateSubject(new X500Principal("CN=ShiGuang Home"))
            .setCertificateSerialNumber(new java.math.BigInteger(128,rng).setBit(127))
            .setCertificateNotBefore(new Date(now-86400000L))
            .setCertificateNotAfter(new Date(now+20L*365*86400000L)).build());
        gen.generateKeyPair();return certificate(store());
    }
    static SSLContext context(String expected)throws Exception{
        KeyStore keys=store();
        X509Certificate cert=certificate(keys);
        if(!HomeLink.fingerprint(cert).equals(expected))throw new KeyStoreException();
        PrivateKey key=(PrivateKey)keys.getKey(KEY,null);
        X509ExtendedKeyManager manager=new X509ExtendedKeyManager(){
            public String chooseServerAlias(String type,Principal[] issuers,java.net.Socket socket){
                return "EC".equals(type)?KEY:null;
            }
            public String[] getServerAliases(String type,Principal[] issuers){return "EC".equals(type)?new String[]{KEY}:null;}
            public String[] getClientAliases(String type,Principal[] issuers){return null;}
            public String chooseClientAlias(String[] types,Principal[] issuers,java.net.Socket s){return null;}
            public X509Certificate[] getCertificateChain(String alias){return KEY.equals(alias)?new X509Certificate[]{cert}:null;}
            public PrivateKey getPrivateKey(String alias){return KEY.equals(alias)?key:null;}
        };
        SSLContext tls=SSLContext.getInstance("TLS");tls.init(new KeyManager[]{manager},null,rng);return tls;
    }
    static synchronized void create(Context ctx,String address,String admin,String user,String password)throws Exception{
        Accounts.need(!exists(ctx),"本机已有服务配置，请直接登录");
        Accounts.need(Host.storageReady(),"请先允许管理所有文件");
        Accounts.need(HomeLink.lan(ctx,address)!=null,"Wi-Fi 地址已变化，请返回上一步");
        Accounts.need(Accounts.name(user)&&!"manager".equals(user),"请更换个人账号名");
        Accounts.password(admin,10);Accounts.password(password,6);
        Accounts.need(!admin.equals(password),"请为管家和个人相册设置不同的密码");
        File dir=folder(),albums=new File(dir,"Albums"),home=new File(albums,user);
        Accounts.need(!dir.exists(),"Documents/ShiGuang 已存在，请先备份并移走这个目录，避免覆盖旧数据");
        String pin=HomeLink.fingerprint(createIdentity());
        context(pin);
        JSONObject users=obj(user,protect(password).put("changed",true),"manager",obj("unconfigured",true));
        JSONObject config=obj("format",3,"address",address,"fingerprint",pin,"admin",protect(admin),
            "users",users,"video",obj("mode","hd","cache",8),"live",true);
        File docs=dir.getParentFile();
        Accounts.need(docs.isDirectory()||docs.mkdirs(),"无法创建文档目录，请检查文件权限");
        Accounts.need(docs.getUsableSpace()>reserve(docs),"可用空间不足，请先清理手机存储");
        Accounts.need(dir.mkdir(),"无法新建相册目录，请检查存储权限或同名目录");
        try{
            Accounts.need(albums.mkdir()&&home.mkdir()&&home.canWrite(),"无法创建成员目录，请检查文件权限");
            save(ctx,config);
        }finally{
            if(!exists(ctx)){home.delete();albums.delete();dir.delete();}
        }
    }
}
