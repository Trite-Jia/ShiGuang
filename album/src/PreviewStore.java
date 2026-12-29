package cn.home.shiguang;

import android.content.*;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

final class PreviewStore {
    private final Context context;
    private final File folder;
    private final String session;
    private SecretKey key;
    private int writes=0;
    private static final String SLOT="preview-key-v1";
    private static final long LIMIT=192L*1024*1024;

    PreviewStore(Context c){
        context=c.getApplicationContext();
        session=Nas.prefs(c).getString("session","");
        folder=new File(new File(c.getCacheDir(),"preview14"),session);
    }
    private boolean active(){
        return !session.isEmpty()&&session.equals(Nas.prefs(context).getString("session",""));
    }
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static String filename(String id)throws Exception{
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes(id)),Base64.NO_WRAP|Base64.URL_SAFE|Base64.NO_PADDING);
    }
    private SecretKey getKey()throws Exception{
        synchronized(Nas.class){
            if(!active())throw new IOException();
            if(key!=null)return key;
            SharedPreferences prefs=Nas.prefs(context);
            String saved=prefs.getString(SLOT,"");
            byte[] aad=bytes("thumbnail:"+session);
            if(!saved.isEmpty()){
                try{
                    byte[] raw=decode(Nas.secret(),aad,Base64.decode(saved,Base64.NO_WRAP));
                    key=new SecretKeySpec(raw,"AES");return key;
                }catch(Exception invalid){/* A password change starts a new session. */}
            }
            KeyGenerator gen=KeyGenerator.getInstance("AES");gen.init(256);
            SecretKey fresh=gen.generateKey();
            String blob=Base64.encodeToString(encode(Nas.secret(),aad,fresh.getEncoded()),Base64.NO_WRAP);
            if(!prefs.edit().putString(SLOT,blob).commit())throw new IOException();
            return key=fresh;
        }
    }
    private static byte[] encode(SecretKey k,byte[] aad,byte[] data)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,k);
        cipher.updateAAD(aad);
        byte[] iv=cipher.getIV();
        if(iv.length!=12)throw new IOException();
        byte[] all=Arrays.copyOf(iv,iv.length+cipher.getOutputSize(data.length));
        cipher.doFinal(data,0,data.length,all,iv.length);
        return all;
    }
    private static byte[] decode(SecretKey k,byte[] aad,byte[] data)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,k,new GCMParameterSpec(128,data,0,12));
        cipher.updateAAD(aad);
        return cipher.doFinal(data,12,data.length-12);
    }
    byte[] read(String id){
        try{
            File f=new File(folder,filename(id));
            long n=f.length();if(n<28||n>3000028)return null;
            byte[] data=new byte[(int)n];
            try(DataInputStream in=new DataInputStream(new FileInputStream(f))){in.readFully(data);}
            byte[] plain=decode(getKey(),bytes(id),data);
            if(System.currentTimeMillis()-f.lastModified()>3600000)f.setLastModified(System.currentTimeMillis());
            return plain;
        }catch(Exception e){return null;}
    }
    void write(String id,byte[] data){
        File tmp=null;
        try{
            if(!active()||folder.getParentFile().getParentFile().getUsableSpace()<256L*1024*1024)return;
            byte[] encrypted=encode(getKey(),bytes(id),data);
            folder.mkdirs();
            File f=new File(folder,filename(id));
            tmp=File.createTempFile("pre",".part",folder);
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(encrypted);}
            if(active()&&tmp.renameTo(f)&&writes++%48==0)trim();
        }catch(Exception ignored){}
        finally{if(tmp!=null)tmp.delete();}
    }
    private void trim(){
        File[] files=folder.listFiles();
        if(files==null)return;
        long total=0;
        for(File f:files)total+=f.length();
        if(total<LIMIT)return;
        Arrays.sort(files,Comparator.comparingLong(File::lastModified));
        for(File f:files){
            if(total<LIMIT*9/10)break;
            long n=f.length();if(f.delete())total-=n;
        }
    }
    void clear(){
        if(session.isEmpty())return;
        File[] files=folder.listFiles();if(files!=null)for(File f:files)f.delete();
        folder.delete();
    }
}
