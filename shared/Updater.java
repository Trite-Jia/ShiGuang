package cn.home.shiguang.update;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import cn.home.shiguang.update.UpdateSource.Release;

/** The only interactive step after verification is Android's installer. */
public final class Updater {
    static WeakReference<Updater> foreground=new WeakReference<>(null);
    final Activity a;
    final Handler ui=new Handler(Looper.getMainLooper());
    final UpdateSource source;
    boolean active,busy;
    final Runnable auto=()->check(false);

    public Updater(Activity activity){
        a=activity;source=new UpdateSource(activity);
        UpdateJob.schedule(a);
    }
    public void resume(){
        active=true;foreground=new WeakReference<>(this);
        later(1400);
    }
    public void pause(){
        active=false;ui.removeCallbacks(auto);
        if(foreground.get()==this)foreground.clear();
    }
    public void close(){
        pause();source.closed=true;ui.removeCallbacksAndMessages(null);
    }
    boolean visible(){return active&&!source.closed&&!a.isFinishing()&&!a.isDestroyed();}
    void later(long delay){
        ui.removeCallbacks(auto);
        if(visible()&&source.enabled())ui.postDelayed(auto,delay);
    }
    static void backgroundReady(UpdateSource source,Release r){
        Updater u=foreground.get();
        if(u!=null&&u.visible())u.later(250);
        else UpdateJob.notifyReady(source,r);
    }
    void message(String s){if(visible())Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    public void settings(){
        String[] option={"自动检查、下载并提示安装"};
        boolean[] enabled={source.enabled()};
        new AlertDialog.Builder(a).setTitle(source.name+" "+source.installed.versionName)
            .setMultiChoiceItems(option,enabled,(d,i,b)->{
                source.prefs.edit().putBoolean("enabled",b).apply();
                UpdateJob.schedule(a);later(500);
            })
            .setPositiveButton("立即检查",(d,i)->check(true))
            .setNeutralButton("发布页",(d,i)->page()).setNegativeButton("关闭",null).show();
    }
    void page(){
        try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/"+UpdateSource.REPO+"/releases")));}
        catch(ActivityNotFoundException e){message("请在浏览器打开 github.com/"+UpdateSource.REPO);}
    }
    void error(String s){
        if(visible())new AlertDialog.Builder(a).setTitle("暂时无法更新").setMessage(s)
            .setPositiveButton("知道了",null).setNeutralButton("发布页",(d,i)->page()).show();
    }
    void check(boolean manual){
        if(!visible()||(!manual&&!source.enabled()))return;
        if(busy){if(manual)message("正在检查或下载，请稍候");return;}
        busy=true;
        if(manual)message("正在检查更新，有新版将自动下载…");
        UpdateSource.IO.execute(()->{
            try{
                Release r=source.prepare(manual,true);
                ui.post(()->{
                    busy=false;
                    if(source.closed||(!manual&&!source.enabled()))return;
                    later(30*60000L);
                    if(r==null){if(manual)message("当前已是最新版本");return;}
                    if(!visible()){UpdateJob.notifyReady(source,r);return;}
                    if(!manual&&source.snoozed(r))return;
                    // A permission prompt or another dialog may be covering the app.
                    if(!manual&&!a.hasWindowFocus()){later(1800);return;}
                    install(r);
                });
            }catch(Exception e){
                ui.post(()->{
                    busy=false;later(5*60000L);
                    if(manual)error(e instanceof SecurityException?"安装包校验未通过，已阻止安装。":
                        "无法完成更新，请检查 GitHub 连接和存储空间。");
                });
            }
        });
    }
    void install(Release r){
        // Avoid an immediate relaunch on returning from the installer, even
        // if Android recreated our process. A higher version is never muted.
        try{
            Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateFile.uri(a),UpdateFile.MIME);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
            source.prefs.edit().putLong("promptCode",r.code)
                .putLong("promptTime",System.currentTimeMillis()).apply();
            UpdateJob.dismiss(a);
        }catch(RuntimeException e){error("无法打开系统安装器，请从发布页下载安装包。");}
    }
}
