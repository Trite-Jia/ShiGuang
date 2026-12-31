package cn.home.shiguang.link;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.Locale;

/** The same invitation works for a family member and a remote administrator. */
public final class JoinPanel extends LinearLayout {
    final Activity a;
    final EditText address,code;
    final TextView error,go;
    final Runnable done;
    final int port;
    static final int GREEN=0xff086b5a,INK=0xff153831,MUTED=0xff536e67;
    int px(int dp){return Math.round(dp*getResources().getDisplayMetrics().density);}
    GradientDrawable bg(int color){
        GradientDrawable b=new GradientDrawable();b.setColor(color);b.setCornerRadius(px(14));return b;
    }
    void add(View v,int margin){
        LayoutParams p=new LayoutParams(-1,-2);p.topMargin=px(margin);addView(v,p);
    }
    TextView label(String value,int size,int color){
        TextView t=new TextView(a);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setLineSpacing(0,1.12f);return t;
    }
    EditText input(String hint){
        EditText f=new EditText(a);f.setSingleLine(true);f.setHint(hint);f.setTextSize(16);
        f.setTextColor(INK);f.setHintTextColor(MUTED);f.setBackground(bg(0xffedf4f1));
        f.setPadding(px(14),px(12),px(14),px(12));f.setMinHeight(px(52));
        f.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        f.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);f.setSaveEnabled(false);return f;
    }
    public JoinPanel(Activity activity,boolean admin,Runnable success){
        super(activity);a=activity;done=success;port=admin?3925:3923;
        setOrientation(VERTICAL);
        add(label("在服务端手机打开拾光管家，进入「概览 → 连接信息」。只使用家人提供的信息。",15,MUTED),0);
        address=input("粘贴连接信息，或输入 IP 地址");
        add(address,16);code=input("16 位校验码");add(code,10);
        address.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int i,int n,int after){}
            public void onTextChanged(CharSequence s,int i,int before,int n){}
            public void afterTextChanged(Editable s){
                code.setVisibility(s.toString().trim().startsWith("SG1 ")?GONE:VISIBLE);
            }
        });
        error=label("",14,0xffa43b27);error.setVisibility(GONE);add(error,10);
        go=label("验证并连接",16,Color.WHITE);go.setGravity(Gravity.CENTER);go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setMinHeight(px(52));go.setBackground(bg(GREEN));go.setOnClickListener(v->connect());add(go,18);
        TextView old=label("连接旧版固定地址服务",14,GREEN);old.setGravity(Gravity.CENTER);old.setMinHeight(px(48));
        old.setOnClickListener(v->{
            if(!go.isEnabled())return;
            new AlertDialog.Builder(a).setTitle("使用旧版配置？")
                .setMessage("仅适用于已部署的旧版服务（"+HomeLink.ORIGINAL+"）。新建的家庭相册请使用连接信息。")
                .setPositiveButton("使用旧版配置",(d,i)->{HomeLink.original().save(a);done.run();})
                .setNegativeButton("返回",null).show();
        });add(old,6);
    }
    void fail(String s){error.setText(s);error.setVisibility(VISIBLE);go.setText("验证并连接");go.setEnabled(true);}
    void connect(){
        String value=address.getText().toString().trim();
        String[] fields=value.split("\\s+");
        boolean pasted=fields.length==3&&fields[0].equals("SG1");
        String ip=pasted?fields[1]:value;
        String pin=(pasted?fields[2]:code.getText().toString()).replaceAll("[\\s-]","").toLowerCase(Locale.ROOT);
        if(!HomeLink.privateIP(ip)){fail("请粘贴完整连接信息，或输入家庭局域网 IPv4 地址");return;}
        if(!pin.matches(pasted?"[0-9a-f]{64}":"[0-9a-f]{16}")){fail("请核对连接信息，手输校验码应为 16 位数字或字母 A–F");return;}
        a.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(getWindowToken(),0);
        go.setEnabled(false);go.setText("正在核对服务器身份…");error.setVisibility(GONE);
        new Thread(()->{
            try{
                HomeLink link=HomeLink.pair(a,ip,pin,port);
                a.runOnUiThread(()->{
                    if(!isAttachedToWindow()||a.isFinishing()||a.isDestroyed())return;
                    link.save(a);done.run();
                });
            }catch(Exception e){
                a.runOnUiThread(()->fail(e instanceof javax.net.ssl.SSLException?
                    "服务器身份未通过验证，请核对校验码和设备时间":"无法连接，请确认两台手机在同一 Wi-Fi、地址正确且服务在线"));
            }
        },"home-link").start();
    }
}
