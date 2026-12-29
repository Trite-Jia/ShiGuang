package cn.home.shiguang.admin;

import android.content.*;
import android.security.keystore.*;
import android.util.AtomicFile;
import android.util.Base64;
import java.io.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.*;
import javax.crypto.spec.*;
import javax.net.ssl.*;
import org.json.*;
import com.lambdaworks.crypto.SCrypt;
import java.util.*;

final class Vault {
    static final String ALIAS="shiguang-host-state-v2";
    static final SecureRandom rng=new SecureRandom();
    static final java.nio.charset.Charset UTF=StandardCharsets.UTF_8;
    static byte[] bytes(String s){return s.getBytes(UTF);}
    static String str(byte[] b){return new String(b,UTF);}
    static String b64(byte[] b){return Base64.encodeToString(b,Base64.NO_WRAP);}
    static byte[] decode(String s){return Base64.decode(s,Base64.DEFAULT);}
    static byte[] rand(int n){byte[] b=new byte[n];rng.nextBytes(b);return b;}
    static String hex(byte[] b){
        StringBuilder s=new StringBuilder();for(byte x:b)s.append("0123456789abcdef".charAt((x>>4)&15)).append("0123456789abcdef".charAt(x&15));return s.toString();
    }
    static byte[] unhex(String s){byte[] b=new byte[s.length()/2];for(int i=0;i<b.length;i++)b[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16);return b;}
    static byte[] sha(byte[] b)throws Exception{return MessageDigest.getInstance("SHA-256").digest(b);}
    static boolean same(String a,String b){return MessageDigest.isEqual(bytes(a),bytes(b));}
    static JSONObject obj(Object... kv)throws JSONException{
        JSONObject o=new JSONObject();for(int i=0;i<kv.length;i+=2)o.put((String)kv[i],kv[i+1]);return o;
    }
    static AtomicFile file(Context c){return new AtomicFile(new File(c.getNoBackupFilesDir(),"server.v2"));}
    static boolean exists(Context c){return file(c).getBaseFile().isFile();}
    static SecretKey secret(boolean create)throws Exception{
        KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);
        if(k.containsAlias(ALIAS))return (SecretKey)k.getKey(ALIAS,null);
        if(!create)throw new KeyStoreException();
        KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
        return g.generateKey();
    }
    static synchronized void save(Context c,JSONObject j)throws Exception{
        Cipher v=Cipher.getInstance("AES/GCM/NoPadding");v.init(Cipher.ENCRYPT_MODE,secret(true));
        byte[] buf=v.doFinal(bytes(j.toString()));AtomicFile f=file(c);FileOutputStream o=f.startWrite();
        try{o.write(v.getIV());o.write(buf);f.finishWrite(o);}catch(Throwable e){f.failWrite(o);throw e;}
    }
    static synchronized JSONObject read(Context c)throws Exception{
        byte[] all=file(c).readFully();Cipher v=Cipher.getInstance("AES/GCM/NoPadding");
        v.init(Cipher.DECRYPT_MODE,secret(false),new GCMParameterSpec(128,all,0,12));
        return new JSONObject(str(v.doFinal(all,12,all.length-12)));
    }
    static SSLContext tls(Context c,JSONObject j)throws Exception{
        CertificateFactory cf=CertificateFactory.getInstance("X.509");
        X509Certificate cert=(X509Certificate)cf.generateCertificate(new ByteArrayInputStream(decode(j.getString("cert"))));
        try(InputStream in=c.getResources().openRawResource(R.raw.homeca)){cert.verify(cf.generateCertificate(in).getPublicKey());}
        cert.checkValidity();
        PrivateKey key=KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(decode(j.getString("pk"))));
        Signature sign=Signature.getInstance("SHA256withECDSA");byte[] nonce=rand(32);
        sign.initSign(key);sign.update(nonce);byte[] proof=sign.sign();sign.initVerify(cert);sign.update(nonce);
        if(!sign.verify(proof))throw new GeneralSecurityException();
        char[] pw=hex(rand(16)).toCharArray();
        KeyStore ks=KeyStore.getInstance(KeyStore.getDefaultType());ks.load(null,null);
        ks.setKeyEntry("host",key,pw,new java.security.cert.Certificate[]{cert});
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(ks,pw);
        SSLContext tls=SSLContext.getInstance("TLS");tls.init(km.getKeyManagers(),null,rng);return tls;
    }
    static JSONObject protect(String pw)throws Exception{
        byte[] salt=rand(16);
        return obj("salt",hex(salt),"v2",b64(SCrypt.scryptJ(bytes(pw),salt,32768,8,1,32)));
    }
    static boolean verify(JSONObject rec,String u,String pw,String salt)throws Exception{
        if(pw.length()==0||pw.length()>128)return false;
        if(rec.has("legacy")){
            byte[] v=bytes(u+":"+pw);
            for(int i=0;i<2;i++)v=SCrypt.scryptJ(v,bytes(salt),16384,8,4,24);
            return same(rec.getString("legacy"),"+"+Base64.encodeToString(v,Base64.NO_WRAP|Base64.URL_SAFE));
        }
        if(!rec.has("salt"))return false;
        byte[] v=SCrypt.scryptJ(bytes(pw),unhex(rec.getString("salt")),32768,8,1,32);
        return rec.has("v2")?same(rec.getString("v2"),b64(v)):same(rec.getString("key"),hex(v));
    }
}
