package cn.home.shiguang.admin;

import android.app.*;
import cn.home.shiguang.link.HomeLink;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class Main extends Activity {
    cn.home.shiguang.update.Updater updates;
    static final int GREEN=0xff076554,INK=0xff193832,MUTED=0xff556d67,BG=0xfff2f5f2,
            WHITE=0xffffffff,MINT=0xffe1f2eb,RED=0xffad3f30,AMBER=0xffffe2a0;
    static final String[] TABS={"服务器概览","家庭账号","管理设置"};
    static final String[] MODES={"hd","manual"};
    static final String[] NAMES={"提前生成高清 1080p","播放时按需生成高清版"};
    final Setup setup=new Setup(this);
    boolean local(){return Host.configured(this);}
    HomeLink target(){
        if(!local())return HomeLink.saved(this);
        Host h=Host.current;
        return h!=null&&h.active?h.link:null;
    }
    void ensureHost(){
        if(!local())return;
        if(!Host.LAB&&!Environment.isExternalStorageManager())return;
        Host h=Host.current;if(h==null)Host.launch(this);else h.tick();
    }
    void initHost(){
        if(!Host.LAB&&!Environment.isExternalStorageManager()){
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                android.net.Uri.parse("package:"+getPackageName())));return;
        }
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},3923);
        ensureHost();
        Host h=Host.current;
        toast(h==null?"正在启动管家":h.stage);
    }
    void localCode(){
        Host h=Host.current;
        if(h==null||!h.active){initHost();return;}
        KeyguardManager k=getSystemService(KeyguardManager.class);
        if(k.isDeviceSecure()){
            Intent i=k.createConfirmDeviceCredentialIntent("生成配对码","验证本机所有者身份");
            if(i!=null)startActivityForResult(i,77);
        }else reveal();
    }
    void reveal(){
        Host h=Host.current;
        if(h==null||!h.active)return;
        show(new AlertDialog.Builder(this).setTitle("管家配对码").setMessage(h.accounts.makePair()+"\n\n10 分钟内有效。请勿转发，凭此码可以重设管家密码。").setPositiveButton("知道了",null));
    }
    @Override public void onActivityResult(int r,int c,Intent i){super.onActivityResult(r,c,i);if(r==77&&c==RESULT_OK)reveal();}

    JSONObject data;
    String token="";
    boolean busy;
    int tab;
    long validUntil;
    TextView hostButton,hostAddress;
    final Runnable hostStatus=new Runnable(){public void run(){
        if(hostButton!=null&&hostButton.isAttachedToWindow()){
            Host h=Host.current;
            if(hostAddress!=null&&h!=null&&h.active)hostAddress.setText(h.address()+"    ·    家庭 Wi-Fi");
            hostButton.setText((h==null?"启用本机服务":h.stage)+"   ›");
        }
        timer.postDelayed(this,4000);
    }};
    LinearLayout root,body;
    TextView tip;
    AlertDialog dialog;
    Handler timer=new Handler(Looper.getMainLooper());
    Runnable timeout=()->{if(!busy&&!token.isEmpty())lock("登录已过期，请重新登录");};
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    GradientDrawable shape(int color,int r){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(r));return g;
    }
    LinearLayout box(boolean row){
        LinearLayout l=new LinearLayout(this);l.setOrientation(row?0:1);
        if(row)l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    void add(LinearLayout p,View v,int top){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(top);p.addView(v,lp);
    }
    void flex(LinearLayout p,View v){p.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
    void gap(LinearLayout p){p.addView(new View(this),dp(10),1);}
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);t.setLineSpacing(0,1.09f);return t;
    }
    TextView button(String s,boolean primary,Runnable fn){
        TextView t=text(s,15,primary?WHITE:GREEN,true);t.setGravity(Gravity.CENTER);
        t.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x27000000),shape(primary?GREEN:MINT,14),null));
        pad(t,13,11);t.setMinHeight(dp(48));t.setFocusable(true);t.setOnClickListener(v->{if(!busy)fn.run();});return t;
    }
    LinearLayout card(int bg){
        LinearLayout c=box(false);c.setBackground(shape(bg,22));pad(c,19,18);add(body,c,13);return c;
    }
    EditText field(LinearLayout p,String hint,int input){
        EditText e=new EditText(this);e.setInputType(input);e.setSingleLine(true);e.setHint(hint);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);
        e.setTextColor(INK);e.setHintTextColor(MUTED);e.setTextSize(16);e.setBackground(shape(BG,12));
        pad(e,13,13);e.setMinHeight(dp(50));add(p,e,12);return e;
    }
    EditText password(LinearLayout p,String hint){return field(p,hint,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);}
    String value(EditText e){return e.getText().toString();}
    void hide(){
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(),0);
        if(dialog!=null){dialog.dismiss();dialog=null;}
    }
    void page(String title){
        hide();root.removeAllViews();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body=box(false);pad(body,20,16);scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        LinearLayout header=box(true);add(body,header,4);
        LinearLayout brand=box(false);flex(header,brand);
        add(brand,text("拾光管家     /     家庭相册",13,GREEN,true),0);
        add(brand,text(title,28,INK,true),5);
        if(!token.isEmpty()&&title.equals(TABS[tab]))header.addView(button("刷新",false,()->send("status")));
        tip=text("",14,RED,false);tip.setVisibility(View.GONE);add(body,tip,8);
    }
    void message(String s){
        tip.setText(s);tip.setVisibility(View.VISIBLE);
        ((ScrollView)body.getParent()).smoothScrollTo(0,0);
    }
    void lock(String s){
        timer.removeCallbacks(timeout);data=null;token="";tab=0;login(false);
        if(!s.isEmpty())message(s);
    }
    void login(boolean pair){
        setup.step=0;
        if(!local()&&HomeLink.saved(this)==null){setup.choose();return;}
        page(pair?"首次配对":"管理家庭相册");
        LinearLayout c=card(WHITE);
        ImageView image=new ImageView(this);image.setImageResource(R.drawable.icon);
        c.addView(image,dp(62),dp(62));
        add(c,text(local()?"本机服务器":"远程管理",20,INK,true),16);
        HomeLink destination=target();
        hostAddress=text(destination==null?"正在读取服务配置…":destination.ip+"    ·    家庭 Wi-Fi",14,MUTED,false);
        add(c,hostAddress,4);
        if(pair){
            c.setTag("pair");
            add(c,text("在服务端手机的管家中点「生成配对码」。配对码 10 分钟内有效，重新配对会重设管理密码。",14,MUTED,false),16);
            if(local())add(c,button("生成配对码",false,this::localCode),10);
        }
        EditText code=pair?field(c,"8 位配对码",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD):null;
        EditText pw=password(c,pair?"设置管理密码，至少 10 位":"输入管理密码");
        EditText confirm=pair?password(c,"再次输入管理密码"):null;
        Runnable go=()->{
            if(pair){
                if(!value(code).matches("[0-9]{8}")){message("请输入 8 位配对码");return;}
                if(!matches(pw,confirm,10)){message("两次密码须一致，至少 10 位且不超过 64 字节");return;}
                send("pair","code",value(code),"new",value(pw));
            }else if(value(pw).isEmpty())message("请输入管理密码");
            else send("login","password",value(pw));
        };
        add(c,button(pair?"完成配对":"登录管家",true,go),16);
        add(c,button(pair?"返回登录":"首次配对 / 忘记密码",false,()->login(!pair)),10);
        add(body,text("管家使用独立密码。相册账号 manager 仍仅可浏览全家相册。离开管理页面后请记得退出。",14,MUTED,false),17);
        if(local()&&!pair){
            Host h=Host.current;
            String info=h==null?"本机相册服务":h.stage;
            hostButton=button(info+"   ›",false,this::initHost);add(body,hostButton,14);
            add(body,button("生成配对码",false,this::localCode),10);
        }
        if(!pair){
            if(Host.migrating(this))add(body,button("退出等待迁移",false,()->{
                Host h=Host.current;
                if(Vault.exists(this)||h!=null&&h.accounts!=null){toast("正在交接服务，请等待完成");return;}
                getSharedPreferences("migration",0).edit().remove("legacy").apply();
                stopService(new Intent(this,Host.class));setup.choose();
            }),10);
            else if(local())add(body,button("检查或更新本机地址",false,setup::address),10);
            else add(body,button("切换服务器或在本机创建",false,setup::choose),10);
        }
        add(body,button("连接帮助",false,this::help),15);
        add(body,button("检查更新",false,updates::settings),10);
    }
    void help(){
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("连接帮助").setMessage("只有提供存储的服务器手机需要文件管理权限。请在服务器上允许管家显示运行通知、自启动和后台运行。重启后先解锁一次，等待家庭 Wi-Fi 连接。若显示等待存储，可点运行通知检查文件权限。若系统结束管家，打开本应用即可重新启动服务。").setPositiveButton("知道了",null);
        show(b);
    }
    void show(AlertDialog.Builder b){
        dialog=b.create();dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);dialog.show();
    }
    void draw(){
        page(TABS[tab]);
        if(tab==0)overview();else if(tab==1)people();else settings();
        LinearLayout nav=box(true);nav.setBackgroundColor(WHITE);pad(nav,15,10);
        String[] labels={"概览","账号","设置"};
        for(int i=0;i<3;i++){
            final int j=i;
            if(i>0)gap(nav);flex(nav,button(labels[i],tab==i,()->{tab=j;draw();}));
        }
        root.addView(nav,-1,-2);
    }
    String gib(long b){return String.format(Locale.CHINA,"%.1f",b/1073741824.0);}
    void metric(LinearLayout p,String label,String val,int color){
        LinearLayout r=box(true);add(p,r,12);
        flex(r,text(label,15,MUTED,false));r.addView(text(val,15,color,true));
    }
    void section(String label){add(body,text(label,17,INK,true),22);}
    void overview(){
        boolean m=data.optBoolean("main"),e=data.optBoolean("ext"),s=data.optBoolean("supervisor");
        long free=data.optLong("free"),total=data.optLong("total");
        LinearLayout c=card(0xff094f44);
        add(c,text("●   "+(m&&e&&s?"服务运行正常":m||e||s?"部分服务未就绪":"相册已停止"),15,AMBER,true),0);
        add(c,text(gib(free)+" GiB 可用",28,WHITE,true),16);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);bar.setProgress((int)((total-free)*1000/Math.max(total,1)));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(AMBER));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff438476));add(c,bar,8);
        add(c,text("已用 "+gib(total-free)+" GiB    /    共 "+gib(total)+" GiB",14,WHITE,false),5);
        if(free<data.optLong("reserve",20L<<30)+(1L<<30))add(c,text("空间紧张，低于预留空间时备份会暂停",14,AMBER,true),10);
        c=card(WHITE);
        add(c,text("相册服务",18,INK,true),0);
        metric(c,"主服务   ·   3923",m?"在线":"离线",m?GREEN:RED);
        metric(c,"扩展服务   ·   3924",e?"在线":"离线",e?GREEN:RED);
        metric(c,"管家内置服务",s?"运行中":"已停止",s?GREEN:RED);
        LinearLayout row=box(true);add(c,row,18);
        if(s||m||e){
            flex(row,button("重启相册",false,()->confirm("restart","重启相册")));
            gap(row);TextView off=button("停止相册",false,()->confirm("stop","停止相册"));off.setTextColor(RED);flex(row,off);
        }else flex(row,button("启动相册",true,()->send("start")));
        c=card(WHITE);add(c,text("预览缓存",18,INK,true),0);
        metric(c,"缩略图和封面",data.optInt("thumbs")+" 张",INK);
        metric(c,"1080p 高清副本",data.optInt("hd")+" 个",INK);
        add(c,text("缓存数量不等于原件数量。",13,MUTED,false),10);
        HomeLink link=target();
        if(link!=null)setup.connection(link);
    }
    void people(){
        add(body,button("＋  添加家庭成员",true,()->account(null)),15);
        JSONArray users=data.optJSONArray("users");
        for(int i=0;i<users.length();i++){
            JSONObject u=users.optJSONObject(i);String name=u.optString("name");
            boolean manager=name.equals("manager"),disabled=u.optBoolean("blocked");
            LinearLayout c=card(WHITE),row=box(true);add(c,row,0);
            TextView icon=text(name.substring(0,1).toUpperCase(Locale.ROOT),19,manager?0xff86520b:GREEN,true);
            icon.setBackground(shape(manager?0xffffedc9:MINT,26));icon.setGravity(Gravity.CENTER);
            row.addView(icon,dp(46),dp(46));gap(row);
            LinearLayout info=box(false);flex(row,info);
            add(info,text(name,18,INK,true),0);
            add(info,text(manager?"全家相册 · 只读":"个人相册 · 读写",13,MUTED,false),3);
            row.addView(text(u.optBoolean("unconfigured")?"待设置":disabled?"已停用":"已启用",13,disabled?RED:GREEN,true));
            if(!disabled)add(c,text(u.optBoolean("unconfigured")?"尚未启用，请先设置密码":u.optBoolean("changed")?"已设置密码":"正在使用初始密码",14,u.optBoolean("changed")?MUTED:0xff925412,false),12);
            row=box(true);add(c,row,13);
            if(!disabled)flex(row,button("设置密码",false,()->account(name)));
            if(!manager){
                if(!disabled)gap(row);
                TextView change=button(disabled?"恢复使用":"停用账号",false,()->confirm(disabled?"enable":"disable",(disabled?"恢复使用 ":"停用 ")+name,"user",name));
                if(!disabled)change.setTextColor(RED);flex(row,change);
            }
        }
        add(body,text("停用后成员不能登录，原始文件和原密码会保留。已启用的 manager 可以查看所有相册。",14,MUTED,false),16);
    }

    boolean matches(EditText a,EditText b,int min){
        String s=value(a);return s.equals(value(b))&&s.trim().equals(s)&&s.codePointCount(0,s.length())>=min&&s.getBytes(StandardCharsets.UTF_8).length<=64;
    }
    void account(String name){
        boolean create=name==null;
        page(create?"添加家庭成员":"设置密码");
        LinearLayout c=card(WHITE);
        add(c,text(create?"个人相册":name,19,INK,true),0);
        add(c,text(create?"账号以小写字母开头，可包含数字和下划线，最多 20 位。":"设置后，该账号需要在其他设备上重新登录。",14,MUTED,false),8);
        EditText user=create?field(c,"账号名，如 dad",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS):null;
        EditText pw=password(c,"新密码，至少 6 位"),again=password(c,"再次确认密码");
        add(c,text(create?"请为新成员设置独立的初始密码。":"重设密码不会删除照片，也不会更改管家密码。",14,MUTED,false),12);
        add(c,button(create?"创建账号":"保存密码",true,()->{
            String u=create?value(user).trim():name;
            if(!u.matches("[a-z][a-z0-9_]{0,19}")||(create&&u.matches("manager|aux|con|prn|nul"))){message("请输入有效的个人账号名");return;}
            if(!matches(pw,again,6)){message("两次密码须一致，至少 6 位且不超过 64 字节");return;}
            confirm(create?"add":"password",(create?"添加 ":"重设密码 · ")+u,"user",u,"new",value(pw));
        }),16);
        add(c,button("取消",false,this::draw),10);
    }
    void settings(){
        LinearLayout c=card(WHITE);
        add(c,text("视频预生成",18,INK,true),0);
        add(c,text("备份时优先接收文件，空闲后继续生成高清版。照片缩略图始终提前生成。",14,MUTED,false),10);
        JSONObject v=data.optJSONObject("video");
        RadioGroup modes=new RadioGroup(this);
        add(c,modes,10);
        for(int i=0;i<MODES.length;i++){
            RadioButton b=new RadioButton(this);b.setId(100+i);b.setText(NAMES[i]);b.setTextColor(INK);b.setTextSize(15);b.setMinHeight(dp(46));
            modes.addView(b);if(MODES[i].equals("manual".equals(v.optString("mode"))?"manual":"hd"))modes.check(b.getId());
        }
        add(c,text("视频缓存上限",16,INK,true),16);
        RadioGroup cache=new RadioGroup(this);cache.setOrientation(0);add(c,cache,5);
        for(int n:new int[]{8,12,16,24}){
            RadioButton b=new RadioButton(this);b.setText(""+n);b.setTextColor(INK);b.setId(n);b.setMinHeight(dp(46));
            cache.addView(b,new RadioGroup.LayoutParams(0,-2,1));if(n==v.optInt("cache"))cache.check(n);
        }
        add(c,text("单位为 GiB。新转码时逐步清理旧副本，始终保留原件。",13,MUTED,false),5);
        add(c,button("应用视频设置",true,()->{
            String mode=MODES[modes.getCheckedRadioButtonId()-100];
            int amount=cache.getCheckedRadioButtonId();
            if(mode.equals(v.optString("mode"))&&amount==v.optInt("cache")){toast("设置没有变化");return;}
            confirm("video","应用视频设置","mode",mode,"cache",amount);
        }),14);
        section("管家安全");
        add(body,button("修改管家密码",false,this::admin),12);
        add(body,button("检查更新",false,updates::settings),10);
        add(body,button("退出登录",false,()->send("logout")),10);
        add(body,text("管理会话闲置 10 分钟后失效。密码只用于本次验证。",13,MUTED,false),12);
    }
    void admin(){
        page("修改管家密码");
        LinearLayout c=card(WHITE);
        add(c,text("将退出其他管家设备。家人的相册密码保持不变。",14,MUTED,false),0);
        EditText old=password(c,"当前管理密码"),pw=password(c,"新管理密码，至少 10 位"),again=password(c,"再次确认密码");
        add(c,button("保存新密码",true,()->{
            if(!matches(pw,again,10)){message("两次密码须一致，至少 10 位且不超过 64 字节");return;}
            send("admin","password",value(old),"new",value(pw));
        }),16);
        add(c,button("取消",false,this::draw),10);
    }
    void confirm(String op,String title,Object... args){
        String note=op.equals("stop")?"将中断全家的备份与播放。管家仍可用，可随时启动相册。":"设置会立即生效，保留原始照片和视频。";
        if(op.equals("restart"))note="将短暂中断全家的备份和播放，确认重启相册？";
        if(op.equals("disable"))note="该成员将无法登录，重新启用后原密码仍可用。\n\n"+note;
        show(new AlertDialog.Builder(this).setTitle(title).setMessage(note).setNegativeButton("取消",null).setPositiveButton("确定",(d,x)->send(op,args)));
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void send(String op,Object... args){
        if(busy)return;
        JSONObject req=new JSONObject();
        try{
            req.put("op",op);req.put("token",token);
            for(int i=0;i<args.length;i+=2)req.put((String)args[i],args[i+1]);
        }catch(JSONException e){return;}
        hide();busy=true;tip.setTextColor(GREEN);message(token.isEmpty()?"正在连接服务器…":"正在处理，请稍候…");
        new Thread(()->{
            JSONObject result=null;String error="";
            try{result=Client.call(getApplicationContext(),req);error=result.optString("error");}
            catch(javax.net.ssl.SSLException e){error="无法验证服务器证书，请确认家庭 Wi-Fi 和系统时间";}
            catch(Exception e){error="未收到服务器响应，请检查管理服务。若已提交更改，请先刷新确认。";}
            final JSONObject next=result;final String msg=error;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                busy=false;tip.setTextColor(RED);
                if(op.equals("logout")){lock("");return;}
                if(!msg.isEmpty()){
                    if(msg.equals("请重新登录"))lock(msg);
                    else {message(msg);if(!token.isEmpty()&&!timer.hasCallbacks(timeout))lock(msg);}
                    return;
                }
                data=next;token=data.optString("token");validUntil=SystemClock.elapsedRealtime()+600000;timer.removeCallbacks(timeout);timer.postDelayed(timeout,600000);
                draw();
                if(!op.matches("login|status"))toast(op.equals("pair")?"配对成功":"操作成功");
            });
        }).start();
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);updates=new cn.home.shiguang.update.Updater(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        root=box(false);root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets e=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(e.left,e.top,e.right,e.bottom);return i;});
        setContentView(root);ensureHost();setup.start();
        if(local()&&Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0&&!getPreferences(0).getBoolean("asked",false)){
            getPreferences(0).edit().putBoolean("asked",true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},3923);
        }
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
    }
    void back(){
        if(busy){toast("正在处理，请稍候");return;}
        if(setup.back())return;
        if(root.getChildCount()==1){
            if(!token.isEmpty())draw();else if(body.findViewWithTag("pair")!=null)login(false);else finish();
        }else if(tab!=0){tab=0;draw();}else finish();
    }
    @Override public void onBackPressed(){back();}
    @Override protected void onResume(){
        super.onResume();updates.resume();ensureHost();if(setup.step==3)setup.prepare();timer.removeCallbacks(hostStatus);timer.post(hostStatus);
        if(!busy&&!token.isEmpty()&&SystemClock.elapsedRealtime()>=validUntil)lock("登录已过期，请重新登录");
    }
    @Override protected void onPause(){updates.pause();timer.removeCallbacks(hostStatus);super.onPause();}
    @Override protected void onDestroy(){updates.close();timer.removeCallbacksAndMessages(null);hide();super.onDestroy();}
}
