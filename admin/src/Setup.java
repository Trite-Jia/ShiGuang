package cn.home.shiguang.admin;

import android.app.*;
import android.graphics.Typeface;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;
import android.view.*;
import cn.home.shiguang.link.*;
import java.io.File;
import static cn.home.shiguang.admin.Main.*;

final class Setup {
    final Main a;
    int step;
    String selected;
    Setup(Main activity){a=activity;}
    HomeLink.Lan wifi(){
        try{return HomeLink.lan(a,null);}catch(Exception ignored){return null;}
    }
    void start(){
        if(a.local()||HomeLink.saved(a)!=null)a.login(false);
        else choose();
    }
    void choose(){
        step=1;
        a.page("这部手机用来做什么？");
        LinearLayout c=a.card(0xff094f44);
        ImageView mark=new ImageView(a);mark.setImageResource(R.drawable.icon);
        c.addView(mark,a.dp(54),a.dp(54));
        a.add(c,a.text("把旧手机变成家庭相册",21,WHITE,true),16);
        a.add(c,a.text("原件保存在这部手机上。家人连上家庭 Wi-Fi，就能用拾光相册备份和浏览。",15,0xffcfede2,false),8);
        a.add(c,a.button("在本机创建服务器",false,this::prepare),20);
        c=a.card(WHITE);
        a.add(c,a.text("管理已有服务器",19,INK,true),0);
        a.add(c,a.text("用另一部手机管理家庭账号和服务，无需授予文件管理权限。",14,MUTED,false),8);
        a.add(c,a.button("连接已有服务器",false,this::join),16);
        a.add(a.body,a.text("只想看照片或备份？请在日常手机安装「拾光相册」。",14,MUTED,false),20);
        a.add(a.body,a.button("检查更新",false,a.updates::settings),14);
        if(HomeLink.saved(a)!=null)a.add(a.body,a.button("返回登录",false,()->a.login(false)),10);
    }
    void join(){
        step=2;a.page("连接已有服务器");
        a.add(a.card(WHITE),new JoinPanel(a,true,()->a.login(false)),0);
        a.add(a.body,a.button("返回",false,this::choose),12);
    }
    void prepare(){
        step=3;a.page("准备这部手机");
        a.add(a.body,a.text("第 1 步 / 共 3 步     网络和存储",14,GREEN,true),3);
        HomeLink.Lan lan=wifi();
        boolean allowed=Host.storageReady();
        LinearLayout c=a.card(WHITE);
        a.add(c,a.text(lan==null?"请连接家庭 Wi-Fi":"家庭 Wi-Fi  ·  "+lan.ip,18,lan==null?RED:INK,true),0);
        a.add(c,a.text("支持 10.x、172.16–31.x 和 192.168.x 家庭网段。建议在路由器为本机保留该地址。离开此地址时会暂停监听。",14,MUTED,false),8);
        a.add(c,a.button(lan==null?"前往 Wi-Fi 设置":"刷新网络",false,()->{
            if(lan==null)settings(new Intent(Settings.ACTION_WIFI_SETTINGS));else prepare();
        }),12);
        c=a.card(WHITE);
        a.add(c,a.text(allowed?"存储权限已就绪":"允许管理所有文件",18,INK,true),0);
        a.add(c,a.text("照片存入 Documents/ShiGuang/Albums，回收站和续传文件保存在同级隐藏目录。此权限也覆盖其他共享文件。",14,MUTED,false),8);
        boolean available=false;
        if(!allowed){
            a.add(c,a.button("前往授权",true,()->settings(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                android.net.Uri.parse("package:"+a.getPackageName())))),12);
        }else{
            File disk=Environment.getExternalStorageDirectory();
            long reserve=Provision.reserve(disk);
            available=!Provision.folder().exists()&&disk.getUsableSpace()>reserve;
            a.add(c,a.text(Provision.folder().exists()?"Documents/ShiGuang 已存在。请先备份并移走同名目录，管家不会覆盖它。":
                a.gib(disk.getUsableSpace())+" GiB 可用  ·  预留 "+a.gib(reserve)+" GiB"+(available?"":"，请先释放空间"),14,available?GREEN:RED,true),12);
        }
        if(Build.VERSION.SDK_INT>=33&&a.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED){
            a.add(c,a.button("允许运行通知（推荐）",false,()->a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},3923)),12);
        }
        if(allowed&&available&&lan!=null)a.add(a.body,a.button("下一步 · 设置账号",true,()->{selected=lan.ip;accounts();}),18);
        if(allowed&&new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),"A97Albums").isDirectory()){
            a.add(a.body,a.button("从旧版 Termux 服务迁移",false,()->a.show(new AlertDialog.Builder(a)
                .setTitle("已有旧版相册服务？").setMessage("仅供保留了原始账号、证书和迁移脚本的旧部署。普通新用户请使用上面的创建流程。")
                .setPositiveButton("等待本机迁移",(dialog,index)->{
                    a.getSharedPreferences("migration",0).edit().putBoolean("legacy",true).apply();
                    a.ensureHost();a.login(false);
                }).setNegativeButton("返回",null))),12);
        }
        a.add(a.body,a.button("返回",false,this::choose),12);
    }
    void settings(Intent i){
        try{a.startActivity(i);}catch(RuntimeException e){a.message("请在系统设置中手动开启对应权限后返回");}
    }
    void accounts(){
        step=4;a.page("设置家庭账号");
        a.add(a.body,a.text("第 2 步 / 共 3 步     "+selected,14,GREEN,true),3);
        LinearLayout c=a.card(WHITE);
        a.add(c,a.text("管家管理密码",18,INK,true),0);
        a.add(c,a.text("仅用于管理服务器和成员，请勿分发给家人。",14,MUTED,false),6);
        EditText admin=a.password(c,"管理密码，至少 10 位");
        EditText confirm=a.password(c,"再次输入管理密码");
        c=a.card(WHITE);
        a.add(c,a.text("第一个个人相册",18,INK,true),0);
        a.add(c,a.text("用这个账号登录拾光相册，以后可以继续添加家人。",14,MUTED,false),6);
        EditText user=a.field(c,"账号，如 me",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText pass=a.password(c,"个人密码，至少 6 位");
        EditText again=a.password(c,"再次输入个人密码");
        a.add(c,a.text("全家只读账号 manager 默认无法登录。管理员可在「账号」单独为它设置密码。",13,MUTED,false),12);
        a.add(a.body,a.button("创建并启动",true,()->{
            String u=a.value(user).trim(),pw=a.value(pass),master=a.value(admin);
            if(!a.matches(admin,confirm,10)){a.message("两次管理密码必须一致，至少 10 位，最长 64 字节");return;}
            if(!Accounts.name(u)||u.equals("manager")){a.message("账号用小写字母开头，只含小写字母、数字和下划线，最多 20 位，不能使用保留名");return;}
            if(!a.matches(pass,again,6)||pw.equals(master)){a.message("两次个人密码必须一致，至少 6 位，且与管理密码不同");return;}
            a.hide();a.busy=true;a.tip.setTextColor(GREEN);a.message("正在生成本机证书和账号…");
            new Thread(()->{
                try{
                    Provision.create(a.getApplicationContext(),selected,master,u,pw);
                    a.runOnUiThread(()->{
                        if(a.isFinishing()||a.isDestroyed())return;
                        a.busy=false;step=5;a.ensureHost();ready(u,0);
                    });
                }catch(Exception e){
                    a.runOnUiThread(()->{
                        a.busy=false;a.tip.setTextColor(RED);
                        a.message(e instanceof Accounts.Failure?e.getMessage():"创建失败，请检查设备时间、存储和系统密钥库（"+e.getClass().getSimpleName()+"）");
                    });
                }
            },"create-home").start();
        }),18);
        a.add(a.body,a.button("上一步",false,this::prepare),12);
    }
    void ready(String user,int attempt){
        if(step!=5||a.isFinishing()||a.isDestroyed())return;
        if(attempt==0){
            a.page("启动家庭相册");
            a.add(a.body,a.text("第 3 步 / 共 3 步     正在检查服务端口…",15,GREEN,true),12);
        }
        Host h=Host.current;
        if(h!=null&&h.active&&h.up(0)&&h.up(1)&&h.up(2)){
            a.page("家庭相册已上线");
            a.add(a.body,a.text("第 3 步 / 共 3 步     设置完成",14,GREEN,true),3);
            a.add(a.body,a.text("家人手机连接同一 Wi-Fi，打开拾光相册，粘贴连接信息。第一个个人账号为 "+user+"。",15,INK,false),15);
            connection(h.link);
            a.add(a.body,a.text("建议允许管家自启动和后台运行。使用管理密码登录后，可在概览再次查看连接信息。",14,MUTED,false),14);
            a.add(a.body,a.button("完成 · 登录管家",true,()->a.login(false)),16);
        }else if(attempt<30)a.timer.postDelayed(()->ready(user,attempt+1),450);
        else{
            a.message("配置已保存。"+(h==null?"服务未启动":h.stage)+"，请检查 Wi-Fi、文件权限和端口占用。");
            a.add(a.body,a.button("返回管家",false,()->a.login(false)),18);
        }
    }
    void connection(HomeLink link){
        LinearLayout c=a.card(0xff094f44);
        a.add(c,a.text("连接信息",18,WHITE,true),0);
        a.add(c,a.text("服务器地址",13,0xffb9dfd0,false),16);
        a.add(c,a.text(link.ip,24,WHITE,true),5);
        if(!link.pin.isEmpty()){
            a.add(c,a.text("校验码",13,0xffb9dfd0,false),14);
            TextView pin=a.text(link.shortCode(),18,WHITE,true);
            pin.setTypeface(Typeface.MONOSPACE);pin.setTextIsSelectable(true);a.add(c,pin,5);
            a.add(c,a.button("复制连接信息",false,()->{
                a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("拾光连接信息",link.invitation()));
                a.toast("已复制地址和证书指纹，不含密码");
            }),14);
            a.add(c,a.text("可发给家人，也可以手输地址和校验码。请另行告知个人账号和密码。",13,0xffc7e9dd,false),10);
        }else a.add(c,a.text("已使用原版证书。家人首次连接时选择「连接旧版固定地址服务」。",14,WHITE,false),10);
    }
    void address(){
        Host h=Host.current;HomeLink.Lan now=wifi();
        if(h==null||!h.active){a.message("请等本机服务启动后再试");return;}
        if(!h.portable){a.message("旧版证书绑定了原地址，请在路由器恢复原 IP");return;}
        if(now==null){a.message("请先连接家庭 Wi-Fi");return;}
        if(now.ip.equals(h.address())){a.toast("当前地址与服务地址一致");return;}
        LinearLayout pane=a.box(false);a.pad(pane,20,8);
        EditText pw=a.password(pane,"输入管理密码");
        a.show(new AlertDialog.Builder(a).setTitle("更新本机地址？")
            .setMessage(h.address()+" → "+now.ip+"\n仅在家中操作。现有连接将断开，家人需重新连接，文件和账号保持不变。")
            .setView(pane).setNegativeButton("取消",null).setPositiveButton("更新地址",(d,i)->{
                String password=a.value(pw);a.busy=true;
                new Thread(()->{
                    try{h.accounts.rebind(password,now.ip);a.runOnUiThread(()->{a.busy=false;a.login(false);a.toast("地址已更新，请重新登录");});}
                    catch(Exception e){a.runOnUiThread(()->{a.busy=false;a.message(e instanceof Accounts.Failure?e.getMessage():"地址更新失败");});}
                },"change-address").start();
            }));
    }
    boolean back(){
        if(step==0)return false;
        if(step==1){if(HomeLink.saved(a)!=null)a.login(false);else a.finish();}
        else if(step==4)prepare();
        else if(step==5)a.login(false);
        else choose();
        return true;
    }
}
