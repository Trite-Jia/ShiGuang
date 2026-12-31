package cn.home.shiguang.admin;

import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.util.*;
import static cn.home.shiguang.admin.Vault.*;

final class Accounts {
    static class Failure extends IOException{int code;Failure(int code,String s){super(s);this.code=code;}}
    static void check(boolean b,int code)throws Failure{if(!b)throw new Failure(code,"请求未完成");}
    static void need(boolean b,String s)throws Failure{if(!b)throw new Failure(400,s);}
    static boolean name(String u){return u.matches("[a-z][a-z0-9_]{0,19}")&&!u.matches("con|prn|aux|nul");}
    static void password(String p,int n)throws Failure{
        need(p.codePointCount(0,p.length())>=n&&p.equals(p.trim())&&bytes(p).length<=64&&!p.matches("(?s).*\\p{Cntrl}.*"),"密码至少 "+n+" 位、最多 64 字节，不含首尾空格或控制字符");
    }
    final Host host;
    JSONObject state;
    final byte[] pepper=rand(32);
    final Map<String,String> recent=new HashMap<>();
    final LinkedHashMap<String,Long> sessions=new LinkedHashMap<>();
    final ArrayDeque<Long> bad=new ArrayDeque<>(),adminBad=new ArrayDeque<>();
    String pair="";
    long until;
    Accounts(Host h,JSONObject j){
        host=h;state=j;
        JSONObject video=video();
        if(video!=null&&!"manual".equals(video.optString("mode")))
            try{video.put("mode","hd");}catch(JSONException ignored){}
    }
    static long now(){return SystemClock.elapsedRealtime();}
    synchronized boolean live(){return state.optBoolean("live",true);}
    synchronized JSONObject users(){return state.optJSONObject("users");}
    synchronized JSONObject video(){return state.optJSONObject("video");}
    synchronized List<String> names(){List<String> all=new ArrayList<>();users().keys().forEachRemaining(all::add);return all;}
    synchronized boolean owner(String u){return !u.equals("manager")&&users().has(u);}
    synchronized String makePair(){
        pair=String.format(Locale.US,"%08d",rng.nextInt(100000000));until=now()+600000;return pair;
    }
    void attempt(ArrayDeque<Long> q,int max)throws Failure{
        while(!q.isEmpty()&&now()-q.peek()>60000)q.remove();
        if(q.size()>=max)throw new Failure(429,"尝试次数较多，请等一分钟");
        q.add(now());
    }
    synchronized String auth(String a)throws Exception{
        check(a!=null&&a.startsWith("Basic ")&&a.length()<512,401);
        String[] parts=str(decode(a.substring(6))).split(":",2);
        check(parts.length==2&&name(parts[0]),401);
        String u=parts[0];
        JSONObject r=users().optJSONObject(u);
        check(r!=null&&!r.optBoolean("blocked"),401);
        String tag=hex(sha(bytes(b64(pepper)+a)));
        if(!same(tag,recent.getOrDefault(u,""))){
            attempt(bad,16);
            check(verify(r,u,parts[1],state.optString("salt")),401);
            bad.removeLast();recent.put(u,tag);
        }
        return u;
    }
    synchronized void commit(JSONObject next)throws Exception{
        save(host,next);state=next;recent.clear();
    }
    synchronized void change(String header,String user,String pw)throws Exception{
        check(auth(header).equals(user),401);
        password(pw,6);JSONObject j=new JSONObject(state.toString());
        j.getJSONObject("users").put(user,protect(pw).put("changed",true));
        commit(j);
    }
    synchronized void rebind(String password,String address)throws Exception{
        need(host.portable&&host.active,"仅新建的本机服务支持修改地址");
        need(cn.home.shiguang.link.HomeLink.lan(host,address)!=null,"请重新连接家庭 Wi-Fi");
        attempt(adminBad,5);
        need(verify(state.getJSONObject("admin"),"",password,""),"管理密码有误");
        adminBad.removeLast();
        commit(new JSONObject(state.toString()).put("address",address));
        sessions.clear();
        synchronized(host){
            host.closePorts(true);
            host.link=cn.home.shiguang.link.HomeLink.pinned(address,host.link.pin);
        }
        host.tick();
    }
    synchronized JSONObject control(JSONObject d)throws Exception{
        String op=d.getString("op"),token=d.optString("token");
        long t=now();
        sessions.values().removeIf(v->v<t);
        if(op.equals("pair")||op.equals("login")||op.equals("admin")){
            if(op.equals("admin"))need(sessions.containsKey(token),"请重新登录");
            attempt(adminBad,5);
            if(op.equals("pair"))need(!pair.isEmpty()&&until>t&&same(pair,d.optString("code")),"配对码有误或过期，请在服务端手机上重新生成");
            else{
                need(state.has("admin"),"请先在服务端手机上配对");
                need(verify(state.getJSONObject("admin"),"",d.optString("password"),""),"管理密码有误");
            }
            if(!op.equals("login")){
                String p=d.getString("new");password(p,10);
                commit(new JSONObject(state.toString()).put("admin",protect(p)));
                sessions.clear();pair="";
            }
            adminBad.removeLast();token=hex(rand(32));
            if(sessions.size()>=8)sessions.remove(sessions.keySet().iterator().next());
        }else need(sessions.containsKey(token),"请重新登录");
        if(op.equals("logout")){sessions.remove(token);return new JSONObject();}
        sessions.put(token,now()+600000);
        JSONObject next=new JSONObject(state.toString());
        JSONObject rows=next.getJSONObject("users");
        String u=d.optString("user");
        if(op.matches("add|password|enable|disable")){
            need(name(u),"账号格式有误");
            boolean add=op.equals("add");
            File dir=new File(host.root,u);
            need(add?(!rows.has(u)&&!dir.exists()&&!u.equals("manager")):rows.has(u),"账号或目录已存在，或成员已变更");
            if(op.equals("password")||add){
                String p=d.getString("new");password(p,6);
                need(add||!rows.getJSONObject(u).optBoolean("blocked"),"请先启用成员");
                rows.put(u,protect(p).put("changed",true));
                if(add)need(dir.mkdir(),"无法创建成员目录，请检查存储权限");
                try{commit(next);}catch(Exception x){if(add)dir.delete();throw x;}
            }else{
                need(!u.equals("manager"),"保留账号");
                rows.getJSONObject(u).put("blocked",op.equals("disable"));commit(next);
            }
        }else if(op.equals("video")){
            String mode=d.getString("mode");int cache=d.getInt("cache");
            need(mode.matches("hd|smooth|both|manual")&&Arrays.asList(8,12,16,24).contains(cache),"不支持的设置");
            commit(next.put("video",obj("mode",mode.equals("manual")?"manual":"hd","cache",cache)));host.media.rescan();
        }else if(op.matches("start|stop|restart")){
            commit(next.put("live",!op.equals("stop")));host.syncPorts(op.equals("restart"));
            if(live())host.media.rescan();
        }else need(op.matches("status|admin|login|pair"),"不支持此操作");
        JSONArray list=new JSONArray();
        for(String n:names()){
            JSONObject r=users().getJSONObject(n);
            list.put(obj("name",n,"unconfigured",r.optBoolean("unconfigured"),"changed",r.optBoolean("changed"),"blocked",r.optBoolean("blocked")));
        }
        return obj("token",token,"users",list,"reserve",host.reserve,"video",video(),"main",host.up(0),"ext",host.up(1),"supervisor",live(),
            "free",host.root.getUsableSpace(),"total",host.root.getTotalSpace(),"hd",host.media.count("-hd.mp4"),"thumbs",host.media.count(".jpg"));
    }
}
