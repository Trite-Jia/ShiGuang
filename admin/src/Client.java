package cn.home.shiguang.admin;

import android.content.Context;
import android.net.*;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

final class Client {
    static JSONObject call(Context c, JSONObject payload) throws Exception {
        ConnectivityManager manager=c.getSystemService(ConnectivityManager.class);
        Network wifi=null;
        for(Network n:manager.getAllNetworks()){
            NetworkCapabilities caps=manager.getNetworkCapabilities(n);
            if(caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                && !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)){wifi=n;break;}
        }
        if(wifi==null) return new JSONObject().put("error","请先连接家中 Wi-Fi");
        URL url=new URL("https://192.168.0.100:3925/control");
        HttpsURLConnection h=(HttpsURLConnection)wifi.openConnection(url,java.net.Proxy.NO_PROXY);
        try{
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(5000);
            h.setReadTimeout(135000);
            h.setUseCaches(false);
            h.setRequestMethod("POST");
            h.setRequestProperty("X-SG-Admin","1");
            h.setRequestProperty("Content-Type","application/json");
            h.setDoOutput(true);
            byte[] body=payload.toString().getBytes(StandardCharsets.UTF_8);
            h.setFixedLengthStreamingMode(body.length);
            try(OutputStream out=h.getOutputStream()){out.write(body);}
            if(h.getResponseCode()!=200)throw new IOException();
            try(InputStream in=h.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] data=new byte[4096];int n;
                while((n=in.read(data))!=-1){
                    bytes.write(data,0,n);
                    if(bytes.size()>262144)throw new IOException();
                }
                return new JSONObject(bytes.toString("UTF-8"));
            }
        }finally{h.disconnect();}
    }
}
