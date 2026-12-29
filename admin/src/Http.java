package cn.home.shiguang.admin;

import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.*;
import org.json.*;
import static cn.home.shiguang.admin.Accounts.*;
import static cn.home.shiguang.admin.Vault.*;

final class Http {
    final Host host;final int port;final SSLSocket socket;
    final InputStream in;final OutputStream out;
    final Map<String,String> headers=new HashMap<>();
    boolean post,head,close,sent;String path;int left;
    Http(Host h,int i,SSLSocket s)throws IOException{
        host=h;port=i;socket=s;in=new BufferedInputStream(s.getInputStream(),65536);out=new BufferedOutputStream(s.getOutputStream(),65536);
    }
    String line()throws IOException{
        StringBuilder b=new StringBuilder();
        for(int c;(c=in.read())>=0;){
            if(c==13){check(in.read()==10,400);return b.toString();}
            check(c>=32&&c<127&&b.length()<8192,400);b.append((char)c);
        }
        throw new EOFException();
    }
    void serve(){
        try{
            socket.setSoTimeout(10000);socket.startHandshake();
            for(int k=0;k<96;k++){
                sent=false;headers.clear();left=0;
                socket.setSoTimeout(12000);
                String[] first=line().split(" ",-1);
                check(first.length==3&&first[1].startsWith("/")&&first[2].equals("HTTP/1.1")&&first[0].matches("GET|HEAD|POST"),400);
                path=first[1];post=first[0].equals("POST");head=first[0].equals("HEAD");
                int len=0;
                while(true){
                    String s=line();if(s.isEmpty())break;
                    int at=s.indexOf(':');len+=s.length();check(at>0&&len<=24576&&headers.size()<64,400);
                    String name=s.substring(0,at).toLowerCase(Locale.ROOT);
                    check(name.matches("[a-z0-9_-]+")&&!headers.containsKey(name),400);headers.put(name,s.substring(at+1).trim());
                }
                check(!headers.containsKey("transfer-encoding")&&!headers.containsKey("expect"),400);
                String cl=headers.getOrDefault("content-length","0");check(cl.matches("[0-9]{1,8}"),400);left=Integer.parseInt(cl);
                check(left<=16777216&&(post||left==0),413);
                close=k==95||"close".equalsIgnoreCase(headers.get("connection"));
                socket.setSoTimeout(45000);
                if(port==2){
                    check(post&&path.equals("/control")&&"1".equals(headers.get("x-sg-admin"))&&!headers.containsKey("origin"),403);
                    try{json(host.accounts.control(new JSONObject(body(4096))));}
                    catch(Failure e){json(obj("error",e.getMessage()));}
                    catch(Exception e){json(obj("error","操作未完成，请刷新检查状态"));}
                }else host.album.handle(this);
                out.flush();if(close||left!=0)return;
            }
        }catch(Exception e){
            if(!sent&&!(e instanceof EOFException||e instanceof SocketException||e instanceof SocketTimeoutException||e instanceof SSLException)){
                try{
                    int code=e instanceof Failure?((Failure)e).code:e instanceof FileNotFoundException?404:400;
                    close=true;reply(code,"application/json",bytes("{}"));out.flush();
                }catch(Exception ignored){}
            }
        }finally{try{socket.close();}catch(Exception ignored){}}
    }
    String body(int max)throws IOException{
        check(left<=max,413);byte[] b=new byte[left];new DataInputStream(in).readFully(b);left=0;return str(b);
    }
    void start(int status,String type,long length,String extra)throws IOException{
        sent=true;close|=left!=0;
        String title=status==200?"OK":status==206?"Partial Content":"Error";
        out.write(bytes("HTTP/1.1 "+status+" "+title+"\r\nContent-Type: "+type+"\r\nContent-Length: "+length+"\r\n"+
                "X-Content-Type-Options: nosniff\r\nCache-Control: private, no-store\r\nConnection: "+(close?"close":"keep-alive")+"\r\n"+
                (status==401?"WWW-Authenticate: Basic realm=\"Shiguang\", charset=\"UTF-8\"\r\n":"")+extra+"\r\n"));
    }
    void reply(int code,String type,byte[] b)throws IOException{start(code,type,b.length,"");if(!head)out.write(b);}
    void json(JSONObject j)throws IOException{reply(200,"application/json; charset=utf-8",bytes(j.toString()));}
    void html(String html)throws IOException{reply(200,"text/html; charset=utf-8",bytes(html));}
    void stream(File file)throws Exception{
        try(RandomAccessFile f=new RandomAccessFile(file,"r")){
            long size=f.length(),lo=0,hi=size-1;
            String range=headers.get("range");
            String extra="Accept-Ranges: bytes\r\n";
            if(range!=null){
                check(range.matches("bytes=\\d+-\\d*"),416);
                String[] p=range.substring(6).split("-",-1);lo=Long.parseLong(p[0]);
                if(!p[1].isEmpty())hi=Math.min(hi,Long.parseLong(p[1]));
                check(lo<=hi,416);extra+="Content-Range: bytes "+lo+"-"+hi+"/"+size+"\r\n";
                f.seek(lo);
            }
            String type=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(Album.ext(file));
            long remaining=hi-lo+1;start(range==null?200:206,type==null?"application/octet-stream":type,remaining,extra);
            if(head)return;
            byte[] b=new byte[131072];while(remaining>0){
                int n=f.read(b,0,(int)Math.min(remaining,b.length));if(n<0)throw new EOFException();
                out.write(b,0,n);remaining-=n;
            }
        }
    }
}
