package cn.home.shiguang;
import android.content.*;
public final class Rearm extends BroadcastReceiver {
    public void onReceive(Context c,Intent i){cn.home.shiguang.update.UpdateJob.schedule(c);BackupJob.schedule(c,true);}
}
