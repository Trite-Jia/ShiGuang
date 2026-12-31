package cn.home.shiguang;

import android.Manifest;
import cn.home.shiguang.link.*;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.text.method.PasswordTransformationMethod;
import android.util.LruCache;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.nio.ByteBuffer;
import org.json.JSONObject;
import static android.view.ViewGroup.LayoutParams.*;

public final class Main extends Activity {
    cn.home.shiguang.update.Updater updates;
    static final int INK=0xff152d28,GREEN=0xff087663,MUTED=0xff60746f,PAPER=0xfffcfcfa,
        SOFT=0xffe6f3ed,WHITE=0xffffffff,GREY=0xfff0f3f1,ERR=0xffaa4629;
    final Handler ui=new Handler(Looper.getMainLooper());
    final ExecutorService io=Executors.newFixedThreadPool(2);
    final ExecutorService images=Executors.newFixedThreadPool(4);
    final LruCache<String,Bitmap> thumbs=new LruCache<String,Bitmap>(24*1024*1024){
        protected int sizeOf(String k,Bitmap b){return b.getByteCount();}
    };
    Nas nas;
    FrameLayout frame,body;
    LinearLayout page;
    boolean busy,online,foreground,loaded;
    int tab,filter,probeId;
    volatile int epoch;
    String problem="";
    TextView detail,autoText,stamp,connection;
    void probe(){
        TextView badge=connection;
        if(badge==null||nas!=null)return;
        int request=++probeId;
        badge.setText("正在连接");badge.setTextColor(MUTED);
        io.submit(()->{
            String status="未连接";int col=MUTED;
            try{
                Network wifi=Nas.wifi(this);
                if(wifi==null)status="等待 Wi-Fi";
                else{
                  for(int attempt=0;attempt<2;attempt++){
                    HomeLink server=HomeLink.saved(this);
                    if(server==null)return;
                    javax.net.ssl.HttpsURLConnection h=server.open(wifi,3923,"/");
                    try{
                        h.setInstanceFollowRedirects(false);h.setRequestMethod("GET");
                        h.setConnectTimeout(5000);h.setReadTimeout(5000);
                        if(h.getResponseCode()==200){status="●  家中在线";col=GREEN;}
                        break;
                    }catch(javax.net.ssl.SSLException bad){throw bad;}
                    catch(IOException transientError){if(attempt==0)Thread.sleep(700);}
                    finally{h.disconnect();}
                  }
                }
            }catch(javax.net.ssl.SSLException e){status="证书异常";col=ERR;}catch(Exception ignored){}
            String s=status;int color=col;
            ui.post(()->{if(connection==badge&&request==probeId){badge.setText(s);badge.setTextColor(color);}});
        });
    }
    List<Nas.Item> all=new ArrayList<>(), shown=new ArrayList<>();
    Viewer viewer;
    final Local local=new Local(this);
    void navigate(int k){
        if(tab==k)return;
        if(tab==2)local.leave();
        tab=k;home();observe();
        if(k!=1)refresh(false);
    }
    final Actions actions=new Actions(this);
    boolean selecting;
    final LinkedHashMap<String,Nas.Item> selected=new LinkedHashMap<>();
    TextView countLabel;
    void switchSelection(boolean enter){
        ListView before=body.getChildAt(0) instanceof ListView?(ListView)body.getChildAt(0):null;
        int at=before==null?0:before.getFirstVisiblePosition();
        int offset=before==null||before.getChildAt(0)==null?0:before.getChildAt(0).getTop();
        selecting=enter;home();
        if(body.getChildAt(0) instanceof ListView)((ListView)body.getChildAt(0)).setSelectionFromTop(at,offset);
    }
    void endSelection(){selected.clear();switchSelection(false);if(tab==2)local.closed();else refresh(false);}
    void pick(Nas.Item m){
        if(selected.remove(m.key())==null)selected.put(m.key(),m);
        if(!selecting){switchSelection(true);}
        else updateSelection();
    }
    void updateSelection(){
        countLabel.setText("已选 "+selected.size()+" 项");
        if(body.getChildAt(0) instanceof ListView)((ListView)body.getChildAt(0)).invalidateViews();
    }
    final Runnable rescan=()->{if(foreground&&nas!=null){if(BackupJob.auto(this))BackupJob.start(this);if(tab==2)local.changed();}};
    final android.database.ContentObserver photos=new android.database.ContentObserver(ui){
        @Override public void onChange(boolean self){ui.removeCallbacks(rescan);ui.postDelayed(rescan,3500);}
    };
    void observe(){
        getContentResolver().unregisterContentObserver(photos);
        if((tab==2||BackupJob.auto(this))&&BackupJob.allowed(this))try{
            getContentResolver().registerContentObserver(Uri.parse("content://media/external/images/media"),true,photos);
            getContentResolver().registerContentObserver(Uri.parse("content://media/external/video/media"),true,photos);
        }catch(SecurityException ignored){}
    }
    SharedPreferences prefs;
    int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    LinearLayout box(boolean v){
        LinearLayout a=new LinearLayout(this);a.setOrientation(v?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        a.setGravity(v?Gravity.START:Gravity.CENTER_VERTICAL);return a;
    }
    LinearLayout.LayoutParams lp(int w,int h){return new LinearLayout.LayoutParams(w,h);}
    LinearLayout.LayoutParams stretch(){return new LinearLayout.LayoutParams(0,WRAP_CONTENT,1);}
    void gap(LinearLayout a,int n){a.addView(new Space(this),dp(n),dp(n));}
    TextView label(String s,int size,int col,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(col);v.setIncludeFontPadding(false);
        v.setLineSpacing(dp(2),1);v.setGravity(Gravity.CENTER_VERTICAL);
        if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;
    }
    GradientDrawable bg(int col,int rad){GradientDrawable d=new GradientDrawable();d.setColor(col);d.setCornerRadius(dp(rad));return d;}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    TextView button(String s,boolean primary,View.OnClickListener action){
        TextView v=label(s,16,primary?WHITE:GREEN,true);pad(v,16,13);v.setGravity(Gravity.CENTER);
        v.setBackground(bg(primary?GREEN:SOFT,15));v.setMinHeight(dp(50));v.setOnClickListener(action);return v;
    }
    View icon(String name,String desc,int color,View.OnClickListener action){
        Art a=new Art(this,name,color);pad(a,10,10);
        FrameLayout wrap=new FrameLayout(this);wrap.setContentDescription(desc);wrap.setOnClickListener(action);
        wrap.addView(a,new FrameLayout.LayoutParams(dp(27),dp(27),Gravity.CENTER));return wrap;
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);updates=new cn.home.shiguang.update.Updater(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        frame=new FrameLayout(this);frame.setBackgroundColor(PAPER);
        frame.setOnApplyWindowInsetsListener((v,in)->{
            android.graphics.Insets e=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(e.left,e.top,e.right,e.bottom);return in;
        });
        setContentView(frame);prefs=Nas.prefs(this);prefs.registerOnSharedPreferenceChangeListener(changes);
        try{nas=Nas.restore(this);}catch(Exception e){BackupJob.change(this,false);Nas.forget(this);}
        if(nas==null)login();else{home();refresh(false);}
        getSystemService(ConnectivityManager.class).registerNetworkCallback(
            new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),network);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
    }
    final ConnectivityManager.NetworkCallback network=new ConnectivityManager.NetworkCallback(){
        public void onAvailable(Network n){ui.post(()->{
            if(nas!=null){
                if(foreground&&tab==2)local.connected();else if(foreground&&!online&&!busy)refresh(false);
                if(BackupJob.auto(Main.this))BackupJob.schedule(Main.this,true);
            }else if(foreground&&connection!=null&&!"正在连接".contentEquals(connection.getText()))probe();
        });}
        public void onLost(Network n){ui.post(()->{
            if(nas!=null&&tab==2)local.offline();
            if(nas!=null&&Nas.wifi(Main.this)==null){
                online=false;problem="已离开 Wi-Fi，回家后会自动重连";status();updateBackup();
                if(BackupJob.auto(Main.this))BackupJob.schedule(Main.this,true);
            }else if(nas==null&&foreground)probe();
        });}
    };
    final SharedPreferences.OnSharedPreferenceChangeListener changes=(p,key)->{
        if(nas!=null){
            updateBackup();
            if(foreground&&tab==2&&key!=null&&key.startsWith("v3_"))local.uploadProgress();
            if("last".equals(key)&&foreground){if(tab==2)local.uploadComplete();else refresh(false);}
        }
    };
    @Override protected void onResume(){
        super.onResume();updates.resume();foreground=true;
        if(nas!=null){
            if(tab==2)local.resume();else if(!busy&&viewer==null)refresh(false);
            observe();if(BackupJob.auto(this))BackupJob.start(this);
            updateBackup();
        }
    }
    @Override protected void onPause(){updates.pause();foreground=false;if(viewer!=null)viewer.pause();super.onPause();}
    @Override protected void onDestroy(){updates.close();
        epoch++;local.shutdown();getContentResolver().unregisterContentObserver(photos);prefs.unregisterOnSharedPreferenceChangeListener(changes);
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
        if(viewer!=null)viewer.release();io.shutdownNow();images.shutdownNow();disk.shutdown();ui.removeCallbacksAndMessages(null);super.onDestroy();
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);if(nas!=null&&viewer==null)home();}
    @Override public void onBackPressed(){back();}
    void back(){if(joining&&HomeLink.saved(this)!=null){login();return;}if(viewer!=null)viewer.close();else if(selecting)endSelection();else if(nas!=null&&tab!=0){navigate(0);}else moveTaskToBack(true);}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    boolean joining;
    void join(){
        joining=true;connection=null;epoch++;probeId++;
        frame.removeAllViews();ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);frame.addView(scroll);
        LinearLayout col=box(true);scroll.addView(col);pad(col,24,26);
        col.addView(label("拾光相册",20,GREEN,true));gap(col,14);
        col.addView(new Art(this,"hills",GREEN),MATCH_PARENT,dp(116));gap(col,20);
        col.addView(label("连接家庭相册",28,INK,true));gap(col,12);
        col.addView(new JoinPanel(this,false,this::login),MATCH_PARENT,WRAP_CONTENT);
        if(HomeLink.saved(this)!=null)col.addView(button("返回登录",false,v->login()),MATCH_PARENT,WRAP_CONTENT);
        gap(col,12);col.addView(button("检查更新",false,v->updates.settings()),MATCH_PARENT,WRAP_CONTENT);
    }
    void login(){
        HomeLink server=HomeLink.saved(this);
        if(server==null){join();return;}
        joining=false;
        frame.removeAllViews();ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);frame.addView(scroll);
        LinearLayout a=box(true);scroll.addView(a);pad(a,26,22);
        LinearLayout brand=box(false);
        ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.icon);
        brand.addView(mark,dp(38),dp(38));gap(brand,10);brand.addView(label("拾光相册",19,INK,true),stretch());
        connection=label("正在连接",13,MUTED,false);connection.setBackground(bg(SOFT,18));pad(connection,12,9);
        connection.setOnClickListener(v->probe());brand.addView(connection);probe();
        a.addView(brand);gap(a,22);
        a.addView(new Art(this,"hills",GREEN),MATCH_PARENT,dp(166));gap(a,24);
        a.addView(label("欢迎回家",30,INK,true));gap(a,7);
        TextView target=label(server.ip+"    ·    更换服务器  ›",15,GREEN,true);
        pad(target,0,10);a.addView(target);gap(a,13);
        EditText user=field(a,"user","账号",false);gap(a,12);EditText pass=field(a,"key","密码",true);
        TextView error=label("",14,ERR,false);error.setPadding(0,dp(10),0,0);error.setVisibility(View.GONE);a.addView(error);
        gap(a,20);TextView enter=button("进入相册",true,null);a.addView(enter,MATCH_PARENT,WRAP_CONTENT);
        target.setOnClickListener(v->{if(enter.isEnabled())join();});
        enter.setOnClickListener(v->{
            String u=user.getText().toString().trim(),pw=pass.getText().toString();
            if(!u.matches("[a-z][a-z0-9_]{0,19}")||pw.isEmpty()){
                error.setText("请输入正确的账号和密码");error.setVisibility(View.VISIBLE);return;}
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(pass.getWindowToken(),0);
            enter.setText("正在连接…");enter.setEnabled(false);error.setVisibility(View.GONE);
            Nas client=new Nas(this,u,pw);int e=++epoch;
            io.submit(()->{
                try{
                    JSONObject j=client.list(client.root);
                    if(e!=epoch)return;
                    Nas.save(this,u,pw,client.link);
                    ui.post(()->{
                        if(e!=epoch)return;
                        pass.setText("");nas=client;tab=0;online=true;home();refresh(false,j);
                        if(!u.equals("manager"))offer();
                    });
                }catch(Exception ex){ui.post(()->{
                    if(e!=epoch)return;
                    enter.setText("进入相册");enter.setEnabled(true);error.setText(Nas.hint(ex));error.setVisibility(View.VISIBLE);
                });}
            });
        });
        pass.setOnEditorActionListener((v,id,event)->{if(id==EditorInfo.IME_ACTION_DONE&&enter.isEnabled()){enter.performClick();return true;}return false;});
        gap(a,15);TextView note=label("登录信息加密保存在本机，下次直接打开",13,MUTED,false);note.setGravity(Gravity.CENTER);
        a.addView(note,MATCH_PARENT,WRAP_CONTENT);
        gap(a,12);a.addView(button("检查更新",false,v->updates.settings()),MATCH_PARENT,WRAP_CONTENT);
    }
    EditText field(LinearLayout a,String ic,String hint,boolean pass){
        LinearLayout row=box(false);row.setBackground(bg(GREY,15));row.setPadding(dp(15),0,dp(5),0);row.addView(new Art(this,ic,MUTED),dp(23),dp(23));
        EditText v=new EditText(this);v.setTextSize(16);v.setHint(hint);v.setHintTextColor(MUTED);v.setTextColor(INK);v.setSingleLine();v.setBackground(null);
        v.setInputType(InputType.TYPE_CLASS_TEXT|(pass?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        v.setImeOptions(pass?EditorInfo.IME_ACTION_DONE:EditorInfo.IME_ACTION_NEXT);v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        pad(v,12,12);row.addView(v,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
        if(pass)row.addView(icon("eye","显示或隐藏密码",MUTED,b->{
            v.setTransformationMethod(v.getTransformationMethod()==null?PasswordTransformationMethod.getInstance():null);v.setSelection(v.length());
        }),dp(48),dp(48));
        a.addView(row,MATCH_PARENT,dp(56));return v;
    }
    void home(){
        frame.removeAllViews();page=box(true);frame.addView(page);autoText=stamp=detail=connection=null;
        if(selecting){
            LinearLayout top=box(false);pad(top,12,10);
            top.addView(button("取消",false,v->endSelection()));
            countLabel=label("已选 "+selected.size()+" 项",19,INK,true);countLabel.setGravity(Gravity.CENTER);top.addView(countLabel,stretch());
            top.addView(button("全选",false,v->{
                if(selected.size()==shown.size())selected.clear();else for(Nas.Item m:shown)selected.put(m.key(),m);
                updateSelection();
            }));page.addView(top);
            body=new FrameLayout(this);page.addView(body,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));grid();
            LinearLayout bar=box(false);pad(bar,16,10);
            if(tab==2){local.selection(bar);page.addView(bar);return;}
            bar.addView(button("下载原件",true,v->actions.ask(new ArrayList<>(selected.values()),false)),stretch());
            if(!nas.user.equals("manager")){
                gap(bar,12);TextView remove=button("从云端删除",false,v->actions.ask(new ArrayList<>(selected.values()),true));
                remove.setTextColor(ERR);remove.setBackground(bg(0xffffeee9,15));bar.addView(remove,stretch());
            }
            page.addView(bar);return;
        }
        LinearLayout header=box(false);header.setPadding(dp(21),dp(18),dp(12),dp(10));
        LinearLayout title=box(true);title.addView(label(tab==0?(nas.user.equals("manager")?"全部相册":"我的相册"):tab==2?"本机相册":"备份",29,INK,true));
        gap(title,5);detail=label("",14,MUTED,false);title.addView(detail);header.addView(title,stretch());
        if(tab==0||tab==2&&!nas.user.equals("manager")){
            TextView select=label("选择",16,GREEN,true);pad(select,10,12);
            select.setOnClickListener(v->{if(shown.isEmpty()){toast("暂无可选内容");return;}switchSelection(true);});header.addView(select);
        }
        header.addView(icon("refresh","刷新相册",GREEN,v->refresh(true)),dp(48),dp(48));page.addView(header);status();
        if(tab==0){
            LinearLayout filters=box(false);pad(filters,18,9);
            for(int i=0;i<3;i++){
                final int k=i;boolean sel=filter==k;TextView t=label(new String[]{"全部","照片","视频"}[i],15,sel?WHITE:MUTED,sel);
                t.setGravity(Gravity.CENTER);t.setBackground(bg(sel?GREEN:GREY,22));t.setOnClickListener(v->{filter=k;home();});
                t.setSelected(sel);filters.addView(t,dp(72),dp(39));gap(filters,8);
            }
            page.addView(filters);
        }else if(tab==2)local.filters();
        body=new FrameLayout(this);page.addView(body,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        if(tab!=1)grid();else backup();
        View line=new View(this);line.setBackgroundColor(0xffe6ebe8);page.addView(line,MATCH_PARENT,1);
        LinearLayout bar=box(false);bar.setBackgroundColor(WHITE);
        for(int i:new int[]{0,2,1}){
            final int k=i;int col=i==tab?GREEN:MUTED;LinearLayout cell=box(true);cell.setGravity(Gravity.CENTER);
            cell.addView(new Art(this,i==0?"album":i==2?"phone":"cloud",col),dp(28),dp(28));gap(cell,2);
            cell.addView(label(i==0?"云端":i==2?"本机":"备份",13,col,i==tab),WRAP_CONTENT,WRAP_CONTENT);cell.setSelected(i==tab);
            cell.setOnClickListener(v->navigate(k));bar.addView(cell,new LinearLayout.LayoutParams(0,dp(65),1));
        }
        page.addView(bar);
    }
    void status(){
        if(detail==null||nas==null)return;
        if(tab==2){local.status();return;}
        detail.setText(busy?"正在更新相册…":!problem.isEmpty()?problem:tab==0?all.size()+" 个项目  ·  "+nas.user:"家庭相册  ·  "+nas.user);
        detail.setTextColor(problem.isEmpty()||busy?MUTED:ERR);
    }
    void refresh(boolean manual){refresh(manual,null);}
    void refresh(boolean manual,JSONObject initial){
        if(tab==2&&nas!=null){local.reload(manual);return;}
        if(busy||nas==null||selecting)return;
        Nas client=nas;int e=epoch;busy=true;status();
        io.submit(()->{
            try{
                List<Nas.Item> records=client.gallery(initial!=null?initial:client.list(client.root));
                if(epoch==e)ProofIndex.observe(client,records);
                ui.post(()->{
                    if(epoch!=e)return;
                    busy=false;if(selecting)return;
                    boolean changed=!loaded||records.size()!=all.size();
                    if(!changed)for(int k=0;k<all.size();k++){
                        if(!records.get(k).key().equals(all.get(k).key())){changed=true;break;}
                    }
                    loaded=online=true;problem="";all=records;status();
                    if(!changed&&!manual&&!all.isEmpty())return;
                    if(tab==0&&viewer==null)grid();if(manual)toast("相册已更新");
                });
            }catch(Exception err){ui.post(()->{
                if(epoch!=e)return;
                busy=online=false;problem=Nas.hint(err);status();
                if(tab==0&&viewer==null&&all.isEmpty())grid();
            });}
        });
    }
    void grid(){
        int at=0,y=0;
        if(body.getChildAt(0) instanceof ListView){
            ListView old=(ListView)body.getChildAt(0);at=old.getFirstVisiblePosition();if(old.getChildAt(0)!=null)y=old.getChildAt(0).getTop();
        }
        body.removeAllViews();shown=new ArrayList<>();
        if(tab==2){
            for(Nas.Item m:local.items)if(local.accept(m))shown.add(m);
            if(shown.isEmpty()){local.empty();return;}
        }else for(Nas.Item m:all)if(filter==0||m.video==(filter==2))shown.add(m);
        if(shown.isEmpty()){
            LinearLayout empty=box(true);empty.setGravity(Gravity.CENTER);pad(empty,30,10);
            if(busy||(!loaded&&problem.isEmpty())){empty.addView(new ProgressBar(this));}
            else{
                empty.addView(new Art(this,online?"hills":"wifi",GREEN),online?dp(224):dp(56),online?dp(115):dp(56));gap(empty,18);
                empty.addView(label(!online?"暂时无法连接":filter==1?"还没有照片":filter==2?"还没有视频":"相册里还没有内容",19,INK,true),WRAP_CONTENT,WRAP_CONTENT);gap(empty,10);
                TextView t=label(!online?"连接家中 Wi-Fi 后再试":nas.user.equals("manager")?"家人备份后就会显示在这里":BackupJob.auto(this)?"备份完成后会自动显示":"开启备份，把相机里的回忆存到家里",14,MUTED,false);
                t.setGravity(Gravity.CENTER);empty.addView(t);gap(empty,18);
                if(!online)empty.addView(button("重新连接",false,v->refresh(true)));
                else if(!nas.user.equals("manager"))empty.addView(button(BackupJob.auto(this)?"查看备份":"设置备份",false,v->{tab=1;home();}));
            }
            body.addView(empty);return;
        }
        ListView list=new ListView(this);list.setDivider(null);list.setDividerHeight(0);list.setSelector(android.R.color.transparent);
        Rows rows=new Rows();
        list.setAdapter(rows);body.addView(list);list.setSelectionFromTop(at,y);
        list.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScrollStateChanged(AbsListView l,int state){}
            public void onScroll(AbsListView l,int first,int count,int total){
                if(count==0)return;
                if(ahead!=null)ui.removeCallbacks(ahead);
                ahead=()->{
                    if(!foreground||viewer!=null||tab!=0||nas==null||body.getChildAt(0)!=list)return;
                    int start=first+count;
                    for(int r=start;r<Math.min(rows.data.size(),start+6);r++){
                        Object row=rows.data.get(r);if(!(row instanceof int[]))continue;
                        int[] range=(int[])row;
                        for(int i=0;i<range[1];i++)thumb(null,shown.get(range[0]+i));
                    }
                };
                ui.postDelayed(ahead,260);
            }
        });
    }
    static String fmt(String pattern,long date){return new SimpleDateFormat(pattern,Locale.CHINA).format(new Date(date));}
    final class Rows extends BaseAdapter {
        final ArrayList<Object> data=new ArrayList<>();
        final int cols=Math.min(7,Math.max(3,getResources().getConfiguration().screenWidthDp/125));
        Rows(){
            SimpleDateFormat day=new SimpleDateFormat("yyyy年M月d日",Locale.CHINA);
            int start=0;String now=day.format(new Date());
            while(start<shown.size()){
                String date=day.format(new Date(shown.get(start).time));
                int end=start+1;while(end<shown.size()&&date.equals(day.format(new Date(shown.get(end).time))))end++;
                data.add((now.equals(date)?"今天":date)+"   ·   "+(end-start)+" 项");
                for(int a=start;a<end;a+=cols)data.add(new int[]{a,Math.min(cols,end-a)});start=end;
            }
        }
        public int getCount(){return data.size();}public Object getItem(int p){return data.get(p);}
        public long getItemId(int p){return p;}public boolean areAllItemsEnabled(){return false;}
        public boolean isEnabled(int p){return false;}
        public int getViewTypeCount(){return 2;}public int getItemViewType(int p){return data.get(p) instanceof String?0:1;}
        public View getView(int p,View old,ViewGroup group){
            if(getItemViewType(p)==0){
                TextView text=label((String)data.get(p),16,INK,true);text.setPadding(dp(19),dp(15),0,dp(11));return text;
            }
            LinearLayout row=old==null?box(false):(LinearLayout)old;
            int[] indices=(int[])data.get(p);int size=Math.max(dp(72),group.getWidth()/cols);
            for(int i=0;i<cols;i++){
                FrameLayout cell=(FrameLayout)row.getChildAt(i);
                if(cell==null){
                    cell=new FrameLayout(Main.this);pad(cell,1,1);
                    ImageView im=new ImageView(Main.this);im.setScaleType(ImageView.ScaleType.CENTER_CROP);im.setBackgroundColor(GREY);cell.addView(im);
                    Art play=new Art(Main.this,"play",WHITE);play.setBackground(bg(0x76000000,24));
                    FrameLayout.LayoutParams l=new FrameLayout.LayoutParams(dp(27),dp(27),Gravity.BOTTOM|Gravity.END);l.setMargins(0,0,dp(7),dp(7));cell.addView(play,l);
                    TextView check=label("✓",16,WHITE,true);check.setGravity(Gravity.CENTER);
                    FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(dp(25),dp(25),Gravity.TOP|Gravity.END);
                    pos.setMargins(0,dp(7),dp(7),0);cell.addView(check,pos);
                    TextView badge=label("",11,WHITE,true);pad(badge,6,4);
                    FrameLayout.LayoutParams tag=new FrameLayout.LayoutParams(WRAP_CONTENT,WRAP_CONTENT,Gravity.BOTTOM|Gravity.START);
                    tag.setMargins(dp(6),0,0,dp(7));cell.addView(badge,tag);
                    row.addView(cell,new LinearLayout.LayoutParams(0,size,1));
                }
                final int ix=indices[0]+i;cell.setVisibility(i<indices[1]?View.VISIBLE:View.INVISIBLE);
                if(i>=indices[1])continue;
                Nas.Item m=shown.get(ix);cell.getChildAt(1).setVisibility(m.video?View.VISIBLE:View.GONE);
                boolean picked=selected.containsKey(m.key());
                TextView mark=(TextView)cell.getChildAt(2);
                mark.setVisibility(selecting?View.VISIBLE:View.GONE);
                mark.setText(picked?"✓":"");GradientDrawable circle=bg(picked?GREEN:0x56000000,16);
                circle.setStroke(dp(1.5f),WHITE);mark.setBackground(circle);
                cell.setSelected(picked);cell.getChildAt(0).setAlpha(picked?0.65f:1f);
                cell.setOnLongClickListener(v->{if(tab==2&&nas.user.equals("manager"))return false;pick(m);return true;});
                TextView badge=(TextView)cell.getChildAt(3);
                badge.setVisibility(m.local==null?View.GONE:View.VISIBLE);
                if(m.local!=null){badge.setText(Local.caption(m));badge.setBackground(bg(Local.color(m),10));}
                cell.setContentDescription((m.video?"视频 ":"照片 ")+fmt("M月d日 HH:mm",m.time)+(m.local==null?"":" "+Local.caption(m)));cell.setOnClickListener(v->{
                    if(selecting){pick(m);return;}
                    if(viewer==null){viewer=new Viewer(Main.this,shown);viewer.show(ix);}
                });
                ImageView target=(ImageView)cell.getChildAt(0);target.setImageDrawable(null);target.setTag(m.key());thumb(target,m);
            }
            return row;
        }
    }
    Runnable ahead;
    final ExecutorService disk=Executors.newSingleThreadExecutor();
    final Map<String,Pending> pending=new HashMap<>();
    PreviewStore previews;
    static final class Pending{
        final Set<ImageView> views=new HashSet<>();
        volatile boolean visible;
    }
    final LinkedHashMap<String,Nas.Item> waiting=new LinkedHashMap<>();
    final Runnable flush=this::flushBatch;
    void queueThumb(Nas.Item m){
        if(waiting.isEmpty())ui.postDelayed(flush,35);
        waiting.put(m.key(),m);
        if(waiting.size()==24){ui.removeCallbacks(flush);flushBatch();}
    }
    void flushBatch(){
        if(nas==null||previews==null||waiting.isEmpty())return;
        Nas api=nas;PreviewStore store=previews;int e=epoch;
        List<Nas.Item> items=new ArrayList<>();
        List<Pending> requests=new ArrayList<>();
        for(Nas.Item m:waiting.values()){
            Pending job=pending.get(m.key());
            if(job==null)continue;
            if(job.visible&&job.views.stream().noneMatch(v->m.key().equals(v.getTag()))){pending.remove(m.key());continue;}
            items.add(m);requests.add(job);
        }
        waiting.clear();
        if(items.isEmpty())return;
        images.execute(()->{
            if(e!=epoch)return;
            byte[][] result=null;
            try{result=api.batch(items);}catch(Exception ignored){}
            for(int i=0;i<items.size()&&e==epoch;i++){
                Nas.Item m=items.get(i);Pending job=requests.get(i);
                byte[] data=result==null?null:result[i];
                if(data!=null){
                    try{
                        Bitmap bmp=decodeThumb(data);
                        if(bmp!=null){deliver(m.key(),job,bmp,data,store,e);continue;}
                    }catch(RuntimeException|OutOfMemoryError ignored){}
                }
                ui.post(()->{
                    if(e!=epoch||pending.get(m.key())!=job)return;
                    if(!job.visible){pending.remove(m.key());return;}
                    images.execute(()->{
                        if(e!=epoch)return;
                        try{
                            byte[] bytes=Nas.read(api.open(m.path+"?th=j"),3000000);
                            Bitmap bmp=decodeThumb(bytes);
                            if(bmp==null)throw new IOException();
                            deliver(m.key(),job,bmp,bytes,store,e);
                        }catch(Exception|OutOfMemoryError err){ui.post(()->finishThumb(m.key(),job,null,e));}
                    });
                });
            }
        });
    }
    void deliver(String id,Pending job,Bitmap bmp,byte[] bytes,PreviewStore store,int e){
        ui.post(()->{
            if(e!=epoch||pending.get(id)!=job)return;
            finishThumb(id,job,bmp,e);
            disk.execute(()->store.write(id,bytes));
        });
    }
    void resetPreviews(){
        waiting.clear();ui.removeCallbacks(flush);
        PreviewStore old=previews==null?new PreviewStore(this):previews;
        disk.execute(old::clear);previews=null;pending.clear();thumbs.evictAll();
        if(ahead!=null)ui.removeCallbacks(ahead);
    }
    Bitmap decodeThumb(byte[] data){
        if(data==null)return null;
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(data,0,data.length,opts);
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>720)opts.inSampleSize*=2;
        return BitmapFactory.decodeByteArray(data,0,data.length,opts);
    }
    void finishThumb(String id,Pending job,Bitmap result,int e){
        if(e!=epoch||pending.get(id)!=job)return;
        pending.remove(id);
        if(result!=null)thumbs.put(id,result);
        for(ImageView v:job.views)if(id.equals(v.getTag())){
            if(result!=null)v.setImageBitmap(result);
            else v.setImageResource(R.drawable.icon);
        }
    }
    void thumb(ImageView im,Nas.Item m){
        String id=m.key();Bitmap cached=thumbs.get(id);
        if(cached!=null){if(im!=null)im.setImageBitmap(cached);return;}
        Pending prior=pending.get(id);
        if(prior!=null){if(im!=null){prior.visible=true;prior.views.add(im);}return;}
        if(m.local!=null){
            Pending job=new Pending();job.views.add(im);pending.put(id,job);int e=epoch;
            images.execute(()->{
                Bitmap b=null;
                try{if(epoch==e)b=getContentResolver().loadThumbnail(m.local,new android.util.Size(384,384),null);}
                catch(Exception|OutOfMemoryError ignored){}
                Bitmap result=b;ui.post(()->finishThumb(id,job,result,e));
            });return;
        }
        if(previews==null)previews=new PreviewStore(this);
        PreviewStore store=previews;
        Pending job=new Pending();
        if(im!=null){job.views.add(im);job.visible=true;}
        pending.put(id,job);
        int e=epoch;
        disk.execute(()->{
            if(e!=epoch)return;
            Bitmap decoded=null;
            try{decoded=decodeThumb(store.read(id));}catch(OutOfMemoryError|RuntimeException ignored){}
            Bitmap local=decoded;
            ui.post(()->{
                if(e!=epoch||pending.get(id)!=job)return;
                if(local!=null){finishThumb(id,job,local,e);return;}
                if(job.visible&&job.views.stream().noneMatch(v->id.equals(v.getTag()))){pending.remove(id);return;}
                queueThumb(m);
            });
        });
    }
    void backup(){
        ScrollView scroll=new ScrollView(this);body.addView(scroll);LinearLayout col=box(true);pad(col,20,10);scroll.addView(col);
        LinearLayout card=box(true);pad(card,20,21);card.setBackground(bg(SOFT,24));
        card.addView(new Art(this,"cloud",GREEN),dp(40),dp(40));gap(card,14);
        boolean admin=nas.user.equals("manager"),on=BackupJob.auto(this);
        card.addView(label(admin?"管理员 · 只读":on?"自动备份已开启":"自动备份未开启",21,INK,true));gap(card,9);
        autoText=label("",15,MUTED,false);card.addView(autoText);gap(card,5);stamp=label("",13,MUTED,false);card.addView(stamp);
        if(!admin){
            gap(card,16);card.addView(button(on?"立即备份":"开启自动备份",true,v->{
                if(!BackupJob.auto(this)){offer();return;}
                if(!BackupJob.allowed(this)){permission();return;}
                if(BackupJob.running.get()){toast("备份正在进行");return;}
                BackupJob.start(this);toast(Nas.wifi(this)==null?"回到 Wi-Fi 后会继续":"正在检查相机目录");
            }),MATCH_PARENT,WRAP_CONTENT);
        }
        col.addView(card);gap(col,22);
        if(!admin){
            col.addView(label("相机照片和视频",17,INK,true));gap(col,7);
            col.addView(label("仅备份 DCIM/Camera 目录，包括已有内容。只通过 Wi-Fi 连接这台服务器。手机删除原片不会删除云端副本。",14,MUTED,false));
            if(on){
                gap(col,15);
                if(!BackupJob.full(this))col.addView(button("检查照片和视频权限",false,v->permission()),MATCH_PARENT,WRAP_CONTENT);
                gap(col,8);col.addView(button("暂停自动备份",false,v->{BackupJob.change(this,false);home();}),MATCH_PARENT,WRAP_CONTENT);
            }
            gap(col,12);col.addView(button("回收站 · 恢复文件",false,v->actions.bin()),MATCH_PARENT,WRAP_CONTENT);
            gap(col,17);TextView sys=label("后台运行与权限设置  ›",15,GREEN,true);pad(sys,0,12);
            sys.setOnClickListener(v->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));col.addView(sys);
        }
        gap(col,12);
        col.addView(label("服务器  "+nas.link.ip+"    ·    退出登录后可更换",13,MUTED,false));
        gap(col,8);
        col.addView(button("局域网测速",false,v->new SpeedTest(this).offer()),MATCH_PARENT,WRAP_CONTENT);
        gap(col,12);
        col.addView(button("修改密码",false,v->passwordDialog()),MATCH_PARENT,WRAP_CONTENT);
        gap(col,12);col.addView(button("检查更新",false,v->updates.settings()),MATCH_PARENT,WRAP_CONTENT);
        gap(col,12);TextView out=button("退出登录",false,v->new AlertDialog.Builder(this).setTitle("退出当前账号？")
            .setMessage("本机会停止备份并清除登录信息。服务器上的文件会保留。")
            .setPositiveButton("退出",(d,i)->logout()).setNegativeButton("取消",null).show());
        col.addView(out,MATCH_PARENT,WRAP_CONTENT);gap(col,12);updateBackup();
    }
    void passwordDialog(){
        Nas before=nas;
        LinearLayout fields=box(true);pad(fields,20,14);
        fields.addView(label("只修改 "+before.user+" 的密码。其他设备需要用新密码登录。",14,MUTED,false));
        gap(fields,15);EditText current=field(fields,"key","当前密码",true);
        gap(fields,10);EditText next=field(fields,"key","新密码，至少 6 位",true);
        gap(fields,10);EditText confirm=field(fields,"key","再次输入新密码",true);
        TextView tip=label("",14,ERR,false);gap(fields,8);fields.addView(tip);
        ScrollView scroll=new ScrollView(this);scroll.addView(fields);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("修改密码").setView(scroll)
            .setPositiveButton("保存",null).setNegativeButton("取消",null).create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        current.setImeOptions(EditorInfo.IME_ACTION_NEXT);next.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        Button yes=d.getButton(AlertDialog.BUTTON_POSITIVE),no=d.getButton(AlertDialog.BUTTON_NEGATIVE);
        yes.setOnClickListener(v->{
            String pw=next.getText().toString();
            if(!before.uses(current.getText().toString())){tip.setText("当前密码不正确");return;}
            if(pw.codePointCount(0,pw.length())<6||pw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>64||
                !pw.equals(pw.trim())||pw.contains("\n")||pw.contains("\r")){
                tip.setText("至少 6 位，最长 64 字节，首尾不能有空格");return;
            }
            if(!pw.equals(confirm.getText().toString())){tip.setText("两次输入的新密码不一致");return;}
            if(before.uses(pw)){tip.setText("新密码需要与当前密码不同");return;}
            if(BackupJob.running.get()){tip.setText("正在备份，请等备份结束或先暂停");return;}
            yes.setEnabled(false);no.setEnabled(false);d.setCancelable(false);tip.setText("");yes.setText("保存中…");
            io.submit(()->{
                try{
                    Nas client=before.changePassword(pw);
                    boolean cleared;
                    try{cleared=client.form("act","logout").contains("ok bye");}catch(Exception ignored){cleared=false;}
                    final boolean revoked=cleared;
                    ui.post(()->{
                        if(isDestroyed()||nas!=before)return;
                        d.dismiss();epoch++;local.reset();resetPreviews();busy=false;nas=client;
                        toast(revoked?"密码已更新，本机已记住新密码":"已改密，旧网页会话可能仍有效");
                        home();refresh(false);
                    });
                }catch(Exception error){ui.post(()->{
                    if(isDestroyed()||nas!=before)return;
                    if(error instanceof Nas.Fail&&((Nas.Fail)error).code==409){
                        d.dismiss();logout();toast(error.getMessage());return;
                    }
                    yes.setEnabled(true);no.setEnabled(true);d.setCancelable(true);yes.setText("保存");
                    tip.setText(error instanceof Nas.Fail?error.getMessage():"无法确认结果，请检查网络并尝试用新密码登录");
                });}
            });
        });
    }
    void updateBackup(){
        if(autoText==null)return;
        if(nas.user.equals("manager")){autoText.setText("可浏览所有成员的相册。要备份本机，请登录个人账号。");return;}
        autoText.setText(!BackupJob.auto(this)?prefs.getString("status","回到家后，自动保存相机里的照片和视频。"):
            !BackupJob.allowed(this)?"请允许访问相机照片和视频":Nas.wifi(this)==null?"等待回到家中 Wi-Fi":prefs.getString("status","等待检查"));
        autoText.setKeepScreenOn(BackupJob.auto(this)&&BackupJob.running.get()&&autoText.getText().toString().contains("备份中"));
        long ts=prefs.getLong("last",0);String line=ts==0?"":"上次检查  "+fmt("M月d日 HH:mm",ts);
        if(BackupJob.auto(this)&&!BackupJob.full(this))line+="  ·  仅能读取部分内容，请允许访问全部照片和视频";
        stamp.setText(line);stamp.setVisibility(line.isEmpty()?View.GONE:View.VISIBLE);
    }
    void logout(){
        epoch++;local.reset();resetPreviews();BackupJob.change(this,false);Nas.forget(this);disk.execute(()->ProofIndex.forget(this));thumbs.evictAll();nas=null;
        busy=online=loaded=false;filter=tab=0;all.clear();shown.clear();problem="";login();
    }
    void offer(){
        new AlertDialog.Builder(this).setTitle("回家后自动备份？")
            .setMessage("允许后会将相机目录里已有和新拍的照片、视频上传至「"+nas.user+"」。只在 Wi-Fi 下连接家中服务器，管理员可查看。不会删除手机原件。")
            .setNegativeButton("仅浏览",null).setPositiveButton("开启备份",(d,i)->{
                if(BackupJob.full(this)){BackupJob.change(this,true);observe();tab=1;home();}else permission();
            }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==Local.TRASH&&tab==2)local.result(result==RESULT_OK);
    }
    void permission(){permission(21);}
    void permission(int request){
        ArrayList<String> list=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=33){list.add(Manifest.permission.READ_MEDIA_IMAGES);list.add(Manifest.permission.READ_MEDIA_VIDEO);}
        else list.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        if(Build.VERSION.SDK_INT>=34)list.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
        requestPermissions(list.toArray(new String[0]),request);
    }
    public void onRequestPermissionsResult(int code,String[] p,int[] r){
        super.onRequestPermissionsResult(code,p,r);
        if(code==22&&tab==2){observe();home();local.reload();return;}
        if(code==21&&nas!=null&&!nas.user.equals("manager")){
            BackupJob.change(this,BackupJob.allowed(this));observe();tab=1;home();
            if(!BackupJob.allowed(this))toast("未获授权，仍然可以浏览相册");
        }
    }
}
