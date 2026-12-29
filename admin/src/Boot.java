package cn.home.shiguang.admin;

import android.content.*;
public final class Boot extends BroadcastReceiver {
    public void onReceive(Context c,Intent i){
        cn.home.shiguang.update.UpdateJob.schedule(c);
        if((Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())||Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction()))&&Vault.exists(c))
            Host.launch(c);
    }
}
