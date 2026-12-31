package cn.home.shiguang.link;

import android.content.*;
import android.net.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.*;
import java.util.Locale;
import javax.net.ssl.*;

/** A pairing pins one certificate, independent of the app's GitHub HTTPS policy. */
public final class HomeLink {
    public static final String ORIGINAL="192.168.0.100";
    public final String ip,pin;
    private volatile SSLSocketFactory sockets;
    private final HostnameVerifier verifier=this::matches;
    private HomeLink(String ip,String pin){this.ip=ip;this.pin=pin;}
    public static HomeLink original(){return new HomeLink(ORIGINAL,"");}
    public static HomeLink pinned(String ip,String pin){
        if(!privateIP(ip)||!pin.matches("[0-9a-f]{64}"))throw new IllegalArgumentException();
        return new HomeLink(ip,pin);
    }
    public String identity(){return pin.isEmpty()?"original":pin;}
    public String invitation(){return "SG1 "+ip+" "+pin;}
    public String shortCode(){return pin.isEmpty()?"旧版服务":pin.substring(0,16).toUpperCase(Locale.ROOT).replaceAll("(.{4})(?!$)","$1 ");}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("shiguang_link",0);}
    public void save(Context c){
        prefs(c).edit().putString("ip",ip).putString("pin",pin).apply();
    }
    public static HomeLink saved(Context c){
        SharedPreferences p=prefs(c);
        String ip=p.getString("ip",""),pin=p.getString("pin","");
        if(ORIGINAL.equals(ip)&&pin.isEmpty())return original();
        return privateIP(ip)&&pin.matches("[0-9a-f]{64}")?pinned(ip,pin):null;
    }
    public static boolean privateIP(String ip){
        if(ip==null||ip.length()>15)return false;
        String[] octets=ip.split("\\.",-1);
        if(octets.length!=4)return false;
        for(String s:octets)if(!s.matches("0|[1-9][0-9]{0,2}")||Integer.parseInt(s)>255)return false;
        int b=Integer.parseInt(octets[1]);
        return octets[0].equals("10")||octets[0].equals("192")&&b==168||octets[0].equals("172")&&b>=16&&b<=31;
    }
    public static final class Lan {
        public final Network network;
        public final String ip;
        public final int prefix;
        Lan(Network n,LinkAddress a){network=n;ip=a.getAddress().getHostAddress();prefix=a.getPrefixLength();}
        public boolean contains(String other){
            if(!privateIP(other)||prefix<=0)return false;
            String[] l=ip.split("\\."),r=other.split("\\.");
            for(int i=0;i<4&&prefix>8*i;i++){
                int bits=Math.min(8,prefix-i*8);
                if(((Integer.parseInt(l[i])^Integer.parseInt(r[i]))>>(8-bits))!=0)return false;
            }
            return true;
        }
    }
    public static Lan lan(Context c,String required){
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        for(Network n:cm.getAllNetworks()){
            NetworkCapabilities cap=cm.getNetworkCapabilities(n);
            LinkProperties props=cm.getLinkProperties(n);
            if(cap==null||props==null||!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||
               cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)||!cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))continue;
            for(LinkAddress a:props.getLinkAddresses()){
                String ip=a.getAddress().getHostAddress();
                if(privateIP(ip)&&(required==null||required.equals(ip)))return new Lan(n,a);
            }
        }
        return null;
    }
    public static String fingerprint(X509Certificate cert)throws CertificateException{
        try{
            byte[] b=MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
            StringBuilder s=new StringBuilder();
            for(byte x:b)s.append(Character.forDigit((x>>>4)&15,16)).append(Character.forDigit(x&15,16));
            return s.toString();
        }catch(GeneralSecurityException e){throw new CertificateException(e);}
    }
    private static final class Trust implements X509TrustManager {
        final String expected;
        Trust(String s){
            if(!s.matches("[0-9a-f]{16}|[0-9a-f]{64}"))throw new IllegalArgumentException();
            expected=s;
        }
        public void checkClientTrusted(X509Certificate[] c,String t)throws CertificateException{throw new CertificateException();}
        public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
        public void checkServerTrusted(X509Certificate[] chain,String type)throws CertificateException{
            if(chain==null||chain.length==0)throw new CertificateException();
            chain[0].checkValidity();
            if(!fingerprint(chain[0]).startsWith(expected))throw new CertificateException("家庭服务器校验码不匹配");
        }
        SSLSocketFactory factory()throws GeneralSecurityException{
            SSLContext context=SSLContext.getInstance("TLS");
            context.init(null,new TrustManager[]{this},null);
            return context.getSocketFactory();
        }
    }
    // Pairing is a TLS handshake without HTTP, cookies or credentials. Only
    // the full pinned certificate is used for authenticated requests afterwards.
    public static HomeLink pair(Context c,String ip,String code,int port)throws Exception{
        if(!privateIP(ip))throw new IllegalArgumentException();
        Trust trust=new Trust(code);
        Lan wifi=lan(c,null);
        if(wifi==null)throw new IOException("Wi-Fi");
        try(Socket raw=wifi.network.getSocketFactory().createSocket()){
            raw.connect(new InetSocketAddress(ip,port),5500);
            try(SSLSocket s=(SSLSocket)trust.factory().createSocket(raw,ip,port,true)){
                s.setSoTimeout(6500);s.startHandshake();
                X509Certificate peer=(X509Certificate)s.getSession().getPeerCertificates()[0];
                trust.checkServerTrusted(new X509Certificate[]{peer},"EC");
                return pinned(ip,fingerprint(peer));
            }
        }
    }
    private boolean matches(String host,SSLSession session){
        if(!ip.equals(host))return false;
        try{
            X509Certificate leaf=(X509Certificate)session.getPeerCertificates()[0];
            leaf.checkValidity();return pin.equals(fingerprint(leaf));
        }catch(Exception e){return false;}
    }
    public HttpsURLConnection open(Network n,int port,String path)throws IOException{
        if(!path.startsWith("/")||path.contains("\\")||path.contains("#"))throw new IOException();
        URL url=new URL("https://"+ip+":"+port+path);
        HttpsURLConnection h=(HttpsURLConnection)n.openConnection(url,java.net.Proxy.NO_PROXY);
        h.setInstanceFollowRedirects(false);h.setUseCaches(false);
        if(!pin.isEmpty()){
            try{
                if(sockets==null)synchronized(this){if(sockets==null)sockets=new Trust(pin).factory();}
                h.setSSLSocketFactory(sockets);
                h.setHostnameVerifier(verifier);
            }catch(GeneralSecurityException e){throw new IOException(e);}
        }
        return h;
    }
}
