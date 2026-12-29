package cn.home.shiguang;
import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.widget.*;
import java.io.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

final class Actions {
    final Main a;
    Actions(Main a){this.a=a;}
    boolean working;
    void ask(List<Nas.Item> items,boolean delete){
        if(working||items.isEmpty()){a.toast(working?"请等待当前任务完成":"请先选择项目");return;}
        if(delete&&a.nas.user.equals("manager"))return;
        if(a.viewer!=null)a.viewer.pause();
        if(delete)new AlertDialog.Builder(a).setTitle("从 A97 删除 "+items.size()+" 项？")
            .setMessage("移入个人回收站，可在「备份」中恢复。手机原件会保留，自动备份会跳过已删除的内容。")
            .setNegativeButton("取消",null).setPositiveButton("移入回收站",(d,i)->run(items,true,null)).show();
        else run(items,false,null);
    }
    void run(List<Nas.Item> items,boolean del,List<JSONObject> restore){
        if(working)return;
        working=true;
        Nas api=a.nas;
        int total=restore!=null?restore.size():items.size();
        String verb=restore!=null?"恢复":del?"移入回收站":"下载";
        TextView prog=a.label("",16,Main.INK,false);a.pad(prog,24,20);
        AlertDialog d=new AlertDialog.Builder(a).setTitle(verb).setView(prog).setCancelable(false).setNegativeButton("停止",null).show();
        java.util.concurrent.atomic.AtomicBoolean stop=new java.util.concurrent.atomic.AtomicBoolean();
        d.getButton(-2).setOnClickListener(v->{stop.set(true);prog.setText("正在停止…");});
        a.io.submit(()->{
            int ok=0;String err="";
            for(int i=0;i<total&&!stop.get()&&!Thread.currentThread().isInterrupted();i++){
                String info="正在"+verb+"   "+(i+1)+" / "+total;
                a.ui.post(()->prog.setText(info));
                try{
                    if(restore!=null){
                        JSONObject entry=restore.get(i);
                        api.post("/restore",new JSONObject().put("id",entry.getString("id")));
                        ProofIndex.restored(api,entry.getString("path"),entry.getString("hash"));
                    }
                    else{
                        Nas.Item m=items.get(i);
                        if(del){api.post("/move",new JSONObject().put("path",Uri.decode(m.path)).put("size",m.size).put("ts",m.ts));
                            ProofIndex.moved(api,m); }
                        else save(api,m,stop,prog,info);
                    }
                    ok++;
                }catch(Exception ex){
                    if(del||restore!=null)ProofIndex.invalidate(api);
                    err=ex instanceof Nas.Fail?ex.getMessage():del||restore!=null?"请检查 A97 连接": "请检查网络和手机可用空间";
                    if(Nas.wifi(a)==null)break;
                }
            }
            int done=ok;
            String result=(stop.get()?"已停止 · ":"")+verb+" "+ok+" / "+total+" 项"+(ok==total||stop.get()?"":"\n"+err)
                +(ok>0&&!del&&restore==null?"\n原件已存入系统相册「拾光相册」":"");
            a.ui.post(()->{
                working=false;
                if(a.isDestroyed()||api!=a.nas)return;
                d.dismiss();
                if(done>0){
                    if(del&&a.viewer!=null)a.viewer.close();
                    if(a.selecting)a.endSelection();
                    if(del||restore!=null){a.thumbs.evictAll();a.refresh(true);}
                }
                a.toast(result);
            });
        });
    }
    void save(Nas nas,Nas.Item m,java.util.concurrent.atomic.AtomicBoolean stop,TextView prog,String info)throws Exception{
        ContentResolver r=a.getContentResolver();
        ContentValues v=new ContentValues();
        v.put("_display_name",m.name);
        v.put("relative_path",(m.video?Environment.DIRECTORY_MOVIES:Environment.DIRECTORY_PICTURES)+"/拾光相册/");
        String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(m.name.substring(m.name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT));
        if(mime!=null)v.put("mime_type",mime);
        v.put("datetaken",m.time);v.put("is_pending",1);
        Uri dest=r.insert(m.video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
        if(dest==null)throw new IOException();
        boolean saved=false;
        try{
            HttpsURLConnection h=nas.open(m.path);
            try{
                Nas.check(h);
                long count=0,last=0;
                try(InputStream in=h.getInputStream();OutputStream out=r.openOutputStream(dest)){
                    byte[] buffer=new byte[131072];int n;
                    while((n=in.read(buffer))!=-1){
                        if(stop.get()||Thread.interrupted())throw new InterruptedException();
                        out.write(buffer,0,n);count+=n;
                        if(count-last>=1048576){
                            last=count;String s=info+" · "+count*100/m.size+"%";a.ui.post(()->prog.setText(s));
                        }
                    }
                }
                if(count!=m.size)throw new IOException();
            }finally{h.disconnect();}
            v.clear();v.put("is_pending",0);
            if(r.update(dest,v,null,null)!=1)throw new IOException();
            saved=true;
        }finally{if(!saved)r.delete(dest,null,null);}
    }
    void bin(){
        Nas api=a.nas;
        a.io.submit(()->{
            try{
                JSONArray rows=api.post("/bin",new JSONObject()).getJSONArray("items");
                String[] titles=new String[rows.length()];JSONObject[] ids=new JSONObject[rows.length()];
                for(int i=0;i<rows.length();i++){
                    JSONObject o=rows.getJSONObject(i);String path=o.getString("path");
                    ids[i]=o;
                    String file=path.substring(path.lastIndexOf('/')+1);
                    if(file.matches("SG_[0-9]{13}_[a-f0-9]{24}\\..+"))
                        file=Main.fmt("yyyy年M月d日 HH:mm:ss",Long.parseLong(file.substring(3,16)))+" · "+file.substring(file.lastIndexOf('.')+1);
                    titles[i]=file+"\n"+Main.fmt("M月d日 HH:mm",o.getLong("time"))+" 删除";
                }
                a.ui.post(()->{
                    if(a.nas!=api||a.isDestroyed())return;
                    if(ids.length==0){a.toast("回收站是空的");return;}
                    List<JSONObject> selected=new ArrayList<>();
                    AlertDialog dialog=new AlertDialog.Builder(a).setTitle("回收站 · 选择要恢复的内容")
                        .setMultiChoiceItems(titles,null,(d,i,b)->{if(b)selected.add(ids[i]);else selected.remove(ids[i]);})
                        .setNegativeButton("取消",null).setPositiveButton("恢复",(d,i)->{
                            if(!selected.isEmpty())run(null,false,selected);
                        }).show();
                    dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                });
            }catch(Exception e){a.ui.post(()->a.toast(Nas.hint(e)));}
        });
    }
}
