package cn.home.shiguang;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import cn.home.shiguang.Nas.Item;
import java.util.*;
import java.util.concurrent.*;
import static android.view.ViewGroup.LayoutParams.*;
import static cn.home.shiguang.Main.*;

final class Local {
    static final int UNKNOWN=0, YES=1, NO=2, BIN=3, CHECK=4, PERSONAL=5, TRASH=31;
    final Main a;
    final ExecutorService pool=Executors.newFixedThreadPool(2);
    BackupProof proof;
    List<Item> items=Collections.emptyList();
    int filter,serial;
    boolean scanning,dirty,system;
    Future<?> job;
    AlertDialog verifying;
    String line="正在读取本机…";
    Local(Main activity){a=activity;}
    boolean personal(){return !a.nas.user.equals("manager");}
    static String caption(Item m){
        switch(m.state){
            case YES:return "已备份";
            case NO:return "未备份";
            case BIN:return "云端回收站";
            case CHECK:return "核对中";
            case PERSONAL:return "仅浏览";
            default:return "待核对";
        }
    }
    static int color(Item m){
        switch(m.state){
            case YES:return 0xf0067058;
            case NO:return 0xef8c4a08;
            case BIN:return 0xf0a23933;
            default:return 0xc5263431;
        }
    }
    boolean accept(Item m){
        return filter==0||filter==1&&!m.video||filter==2&&m.video||
            filter==3&&m.state==YES||filter==4&&m.state==NO||filter==5&&m.state==BIN||
            filter==6&&(m.state==UNKNOWN||m.state==CHECK);
    }
    void filters(){
        HorizontalScrollView scroll=new HorizontalScrollView(a);scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout box=a.box(false);a.pad(box,16,8);scroll.addView(box);a.page.addView(scroll,MATCH_PARENT,WRAP_CONTENT);
        String[] titles={"全部","照片","视频","已备份","未备份","云端回收站","待核对"};
        for(int i=0;i<(personal()?titles.length:3);i++){
            int k=i;boolean selected=k==filter;
            TextView chip=a.label(titles[k],14,selected?WHITE:MUTED,selected);
            chip.setBackground(a.bg(selected?GREEN:GREY,20));chip.setSelected(selected);a.pad(chip,14,0);
            chip.setOnClickListener(v->{filter=k;a.home();});
            box.addView(chip,WRAP_CONTENT,a.dp(39));a.gap(box,7);
            if(selected)scroll.post(()->scroll.scrollTo(Math.max(0,chip.getLeft()-a.dp(125)),0));
        }
        if(BackupJob.allowed(a)&&!BackupJob.full(a)){
            TextView more=a.label("仅显示已授权的项目   ·   管理权限",14,GREEN,true);a.pad(more,20,8);
            more.setOnClickListener(v->a.permission(22));a.page.addView(more);
        }
    }
    void status(){if(a.detail!=null)a.detail.setText(line);}
    void empty(){
        LinearLayout box=a.box(true);box.setGravity(Gravity.CENTER);a.pad(box,22,18);
        if(!BackupJob.allowed(a)){
            box.addView(a.label("查看这台手机上的照片和视频",18,INK,true));a.gap(box,10);
            box.addView(a.label("浏览本机不会开启自动备份",14,MUTED,false));a.gap(box,22);
            box.addView(a.button("允许访问照片和视频",true,v->a.permission(22)));a.gap(box,10);
            box.addView(a.button("打开系统设置",false,v->a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+a.getPackageName())))));
        }else if(scanning)box.addView(new ProgressBar(a));
        else{
            box.addView(a.label(filter==0?"暂无可见的照片或视频":"没有符合条件的项目",17,INK,true));
            a.gap(box,14);box.addView(a.button(filter==0?"刷新":"查看全部",false,v->{filter=0;a.home();reload();}));
        }
        a.body.addView(box);
    }
    void selection(LinearLayout bar){
        bar.addView(a.button("仅选已备份",false,v->{
            a.selected.clear();
            for(Item m:a.shown)if(m.state==YES&&a.selected.size()<2000)a.selected.put(m.key(),m);
            if(a.selected.isEmpty())a.toast("还没有核对成功的项目");
            a.updateSelection();
        }),a.stretch());a.gap(bar,10);
        TextView trash=a.button("删除本机",false,v->ask(new ArrayList<>(a.selected.values())));
        trash.setTextColor(ERR);trash.setBackground(a.bg(0xffffeee9,15));bar.addView(trash,a.stretch());
    }
    void cancel(){
        serial++;
        if(job!=null)job.cancel(true);
        job=null;scanning=false;
        if(verifying!=null){verifying.dismiss();verifying=null;}
    }
    List<Item> previous=Collections.emptyList();
    String generation,summary;
    long lastEpoch=-1,lastStamp;
    android.net.Network lastNetwork;
    boolean quick(){
        if(lastEpoch!=ProofIndex.epoch||lastNetwork==null||!lastNetwork.equals(Nas.wifi(a)))return false;
        long delay=ProofIndex.remaining(lastStamp);if(delay==0)return false;
        a.ui.removeCallbacks(expiry);a.ui.postDelayed(expiry,delay+50);
        line=summary;scanning=false;paint(true);
        return true;
    }
    final Runnable expiry=()->expire();
    void expire(){
        if(a.foreground&&a.tab==2&&a.nas!=null&&!system&&verifying==null&&Nas.wifi(a)!=null)changed();
    }
    boolean queued;
    final Runnable incremental=()->onUpload();
    void onUpload(){
        queued=false;
        if(a.foreground&&a.tab==2&&a.nas!=null&&!scanning&&lastEpoch!=ProofIndex.epoch)changed();
    }
    void uploadProgress(){
        if(!queued&&lastEpoch!=ProofIndex.epoch){
            queued=true;a.ui.postDelayed(incremental,1800);
        }
    }
    void uploadComplete(){
        queued=false;a.ui.removeCallbacks(incremental);
        if(lastEpoch!=ProofIndex.epoch)changed();
    }
    void leave(){
        queued=false;a.ui.removeCallbacks(incremental);
        cancel();a.ui.removeCallbacks(expiry);filter=0;dirty=system=false;
        items=Collections.emptyList();line="正在读取本机…";
    }
    void reset(){
        cancel();filter=0;dirty=system=false;items=Collections.emptyList();line="正在读取本机…";
        queued=false;a.ui.removeCallbacks(incremental);
        lastEpoch=-1;a.ui.removeCallbacks(expiry);proof=null;generation=null;previous=Collections.emptyList();
    }
    void shutdown(){reset();pool.shutdownNow();}
    void paint(boolean rebuild){
        status();
        if(a.viewer!=null)a.viewer.status();
        if(a.viewer==null&&!a.selecting&&(rebuild||filter>=3))a.grid();
        else if(a.body.getChildAt(0) instanceof ListView)((ListView)a.body.getChildAt(0)).invalidateViews();
    }
    void pending(String message){
        lastEpoch=-1;
        for(Item m:items)m.state=UNKNOWN;
        line=message;paint(false);
    }
    void offline(){
        if(!personal()||system)return;
        if(verifying!=null)a.toast("连接中断，未删除本机文件");
        cancel();pending("未连接家中 Wi-Fi · 待核对");dirty=true;
        // Android may briefly return the just-lost Wi-Fi from getAllNetworks().
        int id=serial;
        a.ui.postDelayed(()->{
            if(id!=serial||a.tab!=2||a.nas==null||!a.foreground)return;
            if(Nas.wifi(a)!=null)connected();
            else if(a.viewer==null&&!a.selecting)reload();
        },1500);
    }
    void connected(){
        if(system||verifying!=null)return;
        if(a.viewer!=null||a.selecting){dirty=true;checkAgain();}
        else reload();
    }
    void closed(){if(dirty&&!system)reload();}
    void resume(){
        if(system||verifying!=null)return;
        if(!BackupJob.allowed(a)){
            a.selected.clear();a.selecting=false;
            if(a.viewer!=null){dirty=false;a.viewer.close();}
            reset();a.home();reload();return;
        }
        if(a.viewer!=null||a.selecting){dirty=true;checkAgain();}
        else reload();
    }
    void changed(){
        if(system||verifying!=null){dirty=true;return;}
        if(a.viewer!=null||a.selecting){dirty=true;checkAgain();return;}
        reload();
    }
    void reload(){reload(false);}
    void reload(boolean manual){
        if(a.nas==null||a.tab!=2||system||verifying!=null)return;
        if(a.viewer!=null||a.selecting){dirty=true;return;}
        cancel();dirty=false;
        if(!BackupJob.allowed(a)){
            items=Collections.emptyList();line="需要照片和视频权限";paint(true);return;
        }
        if(proof==null)proof=new BackupProof(a.getApplicationContext());
        BackupProof reader=proof;int id=serial;
        String last=generation;List<Item> memory=previous;
        scanning=true;
        if(items.isEmpty()){line="正在读取本机…";paint(true);}
        job=pool.submit(()->{
            try{
                String current=reader.generation();
                boolean reuse=!manual&&current!=null&&current.equals(last);
                List<Item> found=reuse?memory:reader.scan();
                a.ui.post(()->{
                    if(id!=serial)return;
                    if(a.viewer!=null||a.selecting){dirty=true;checkAgain();return;}
                    generation=current;previous=found;
                    boolean rebuild=found!=items;
                    items=found;scanning=false;
                    if(reuse&&quick())return;
                    lastEpoch=-1;
                    if(rebuild){
                        for(Item m:items)m.state=CHECK;
                        paint(true);
                    }
                    checkAgain(manual);
                });
            }catch(Exception e){a.ui.post(()->{if(id==serial){
                scanning=false;items=Collections.emptyList();line="无法读取本机，请检查相册权限";paint(true);
            }});}
        });
    }
    void checkAgain(){checkAgain(false);}
    void checkAgain(boolean manual){
        if(system||verifying!=null||a.tab!=2)return;
        cancel();
        lastEpoch=-1;
        if(!personal()){
            for(Item m:items)m.state=PERSONAL;
            line="切换到个人账号可核对备份";paint(false);return;
        }
        if(items.isEmpty()){line="本机 0 项";paint(true);return;}
        android.net.Network wifi=Nas.wifi(a);
        if(wifi==null){pending("未连接家中 Wi-Fi · 待核对");paint(false);return;}
        int id=serial;Nas api=a.nas;List<Item> rows=items;BackupProof reader=proof;
        scanning=true;line="核对中 · "+api.user;
        for(Item m:rows)if(manual||m.state==UNKNOWN)m.state=CHECK;
        paint(false);
        job=pool.submit(()->{
            try{
                class Batch implements BackupProof.Progress {
                    long last=SystemClock.elapsedRealtime();int count,yes;
                    Map<Item,Integer> changes=new HashMap<>();
                    public void done(Item m,int state){
                        changes.put(m,state);count++;if(state==YES)yes++;
                        if(SystemClock.elapsedRealtime()-last>=400||count==rows.size()){
                            last=SystemClock.elapsedRealtime();
                            Map<Item,Integer> delta=changes;changes=new HashMap<>();
                            int n=count,ok=yes;
                            a.ui.post(()->{
                                if(id!=serial||api!=a.nas)return;
                                delta.forEach((item,value)->item.state=value);
                                scanning=n!=rows.size();
                                line=(scanning?"正在核对 "+n:"已备份 "+ok)+" / "+rows.size()+" · "+api.user;
                                paint(false);
                            });
                        }
                    }
                }
                ProofIndex.Snapshot snapshot=reader.compare(api,rows,false,manual,new Batch());
                long revision=snapshot.revision,stamp=snapshot.stamp;
                a.ui.post(()->{
                    if(id==serial){
                        a.ui.removeCallbacks(expiry);
                        long remaining=ProofIndex.remaining(stamp);
                        if(remaining>0){
                            if(revision==ProofIndex.epoch&&rows.stream().noneMatch(m->m.state==UNKNOWN)){
                                lastEpoch=revision;lastStamp=stamp;summary=line;lastNetwork=wifi;
                            }
                            a.ui.postDelayed(expiry,remaining+50);
                        }
                    }
                });
            }catch(Exception e){a.ui.post(()->{if(id==serial){
                scanning=false;pending(Nas.hint(e));
            }});}
        });
    }

    void ask(List<Item> selected){
        if(!personal()||system||verifying!=null)return;
        if(selected.isEmpty()){a.toast("请先选择照片或视频");return;}
        if(selected.size()>2000){a.toast("每次最多选择 2000 项");return;}
        for(Item m:selected)if(m.local==null||m.state!=YES){
            a.toast(m.state==BIN?"请先从云端回收站恢复原件":"只能删除已核对的备份，请先连接家中 Wi-Fi 并核对");return;
        }
        new AlertDialog.Builder(a).setTitle("删除本机的 "+selected.size()+" 项？")
            .setMessage("将重新核对 "+a.nas.user+" 的 A97 原件。全部一致后，请在系统窗口确认移入本机回收站。\n\n云端原件保留。本机回收站清空后才会释放空间。")
            .setNegativeButton("取消",null).setPositiveButton("核对并继续",(d,i)->verify(selected)).show();
    }
    void verify(List<Item> selected){
        cancel();dirty=true;lastEpoch=-1;
        Nas api=a.nas;int id=serial;BackupProof reader=proof;
        if(!personal()||reader==null||selected.isEmpty()||a.tab!=2)return;
        verifying=new AlertDialog.Builder(a).setTitle("正在核对两端原件")
            .setMessage("大视频可能需要一些时间…").setNegativeButton("取消",(d,i)->stopVerify())
            .setOnCancelListener(d->stopVerify()).show();
        job=pool.submit(()->{
            try{
                ArrayList<Uri> uris=new ArrayList<>();
                reader.compare(api,selected,true,false,(m,state)->{
                    if(state==YES)uris.add(m.local);
                    int count=uris.size();
                    a.ui.post(()->{if(id==serial&&verifying!=null)verifying.setMessage("已核对 "+count+" / "+selected.size());});
                });
                BackupProof.active();
                if(uris.size()!=selected.size())throw new Nas.Fail(0,"部分文件尚未完成备份");
                PendingIntent request=MediaStore.createTrashRequest(reader.resolver,uris,true);
                a.ui.post(()->{
                    if(id!=serial||a.nas!=api||a.tab!=2)return;
                    cancel();
                    if(!a.foreground||Nas.wifi(a)==null){failed("连接中断或已离开相册");return;}
                    try{
                        system=true;
                        a.startIntentSenderForResult(request.getIntentSender(),TRASH,null,0,0,0);
                    }catch(Exception e){system=false;failed("系统回收站不可用");}
                });
            }catch(Exception e){
                a.ui.post(()->{if(id==serial)failed(Nas.hint(e));});
            }
        });
    }
    void stopVerify(){cancel();a.toast("已取消，未删除本机文件");checkAgain();}
    void failed(String reason){
        cancel();pending("请重新核对");
        if(a.foreground)new AlertDialog.Builder(a).setTitle("未删除任何本机文件").setMessage(reason)
            .setPositiveButton("知道了",null).show();
        checkAgain(true);
    }
    void result(boolean ok){
        system=false;dirty=true;
        if(ok){
            a.toast("已移入本机回收站，云端原件保留");
            if(a.viewer!=null)a.viewer.close();
            if(a.selecting)a.endSelection();
        }else a.toast("未确认删除，已保留本机文件");
    }
}
