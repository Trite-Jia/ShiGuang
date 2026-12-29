package cn.home.shiguang.update;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.os.*;

/** Background work never starts the installer over another app. */
public final class UpdateJob extends JobService {
    static final int ID=7421;
    static final String CHANNEL="shiguang_updates";
    UpdateSource running;

    public static void schedule(Context c){
        try{
            JobScheduler scheduler=c.getSystemService(JobScheduler.class);
            if(!c.getSharedPreferences("app_updates",MODE_PRIVATE).getBoolean("enabled",true)){
                scheduler.cancel(ID);dismiss(c);return;
            }
            if(scheduler.getPendingJob(ID)==null)
                scheduler.schedule(new JobInfo.Builder(ID,new ComponentName(c,UpdateJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPeriodic(6*UpdateSource.HOUR).setPersisted(true).build());
        }catch(RuntimeException ignored){} // Foreground checks work without JobScheduler.
    }
    static void dismiss(Context c){
        c.getSystemService(NotificationManager.class).cancel(ID);
    }
    static void notifyReady(UpdateSource source,UpdateSource.Release r){
        Context c=source.a;
        try{
            NotificationManager n=c.getSystemService(NotificationManager.class);
            if(!n.areNotificationsEnabled()||source.snoozed(r)||!source.enabled())return;
            n.createNotificationChannel(new NotificationChannel(CHANNEL,"应用更新",NotificationManager.IMPORTANCE_DEFAULT));
            Intent open=c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            if(open==null)return;
            open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent action=PendingIntent.getActivity(c,ID,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            n.notify(ID,new Notification.Builder(c,CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(source.name+" "+r.version+" 已就绪")
                .setContentText(source.admin?"点此确认安装，A97 服务会短暂重启":"点此确认安装")
                .setContentIntent(action).setAutoCancel(true).setOnlyAlertOnce(true).build());
        }catch(RuntimeException ignored){}
    }
    @Override public boolean onStartJob(JobParameters params){
        UpdateSource source=new UpdateSource(this);
        if(!source.enabled())return false;
        running=source;
        Handler main=new Handler(getMainLooper());
        UpdateSource.IO.execute(()->{
            UpdateSource.Release r=null;
            try{r=source.prepare(false,false);}catch(Exception ignored){}
            UpdateSource.Release ready=r;
            main.post(()->{
                if(running!=source)return;
                running=null;
                if(ready!=null&&source.enabled())Updater.backgroundReady(source,ready);
                jobFinished(params,false);
            });
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params){
        if(running!=null)running.closed=true;
        running=null;return false;
    }
}
