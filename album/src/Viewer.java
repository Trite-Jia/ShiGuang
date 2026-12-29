package cn.home.shiguang;
import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.io.*;
import java.nio.ByteBuffer;
import javax.net.ssl.HttpsURLConnection;
import static android.view.ViewGroup.LayoutParams.*;
import static cn.home.shiguang.Main.WHITE;

final class Viewer {
    final Main a;final List<Nas.Item> items;
    final FrameLayout overlay,stage;
    final TextView title,idx;
    int position;volatile int generation;boolean failedOver;
    static final int ORIGINAL=1, SMOOTH=4, HD=5;
    int mode;
    int preference(){
        return a.prefs.getInt("video15",a.prefs.contains("originalVideo")?(a.prefs.getBoolean("originalVideo",true)?ORIGINAL:SMOOTH):HD);
    }
    int resumeMs;boolean autoplay=true;
    final android.util.LruCache<String,Bitmap> recent=new android.util.LruCache<String,Bitmap>(24*1024*1024){
        protected int sizeOf(String k,Bitmap b){return b.getByteCount();}
    };
    void menu(View anchor){
        Nas.Item item=items.get(position);
        PopupMenu popup=new PopupMenu(a,anchor);
        Menu menu=popup.getMenu();
        if(item.local!=null){
            menu.add("重新核对备份").setOnMenuItemClickListener(i->{a.local.checkAgain(true);return true;});
            if(!a.nas.user.equals("manager"))menu.add(item.video?"删除本机视频":"删除本机照片")
                .setOnMenuItemClickListener(i->{pause();a.local.ask(Collections.singletonList(item));return true;});
            popup.show();return;
        }
        if(item.video){
            menu.add(0,HD,0,"高清 · 1080p").setCheckable(true).setChecked(preference()==HD);
            menu.add(0,ORIGINAL,1,"原画").setCheckable(true).setChecked(preference()==ORIGINAL);
            menu.add(0,SMOOTH,2,"流畅 · 720p").setCheckable(true).setChecked(preference()==SMOOTH);
        }
        menu.add(0,2,3,"下载原件");
        if(!a.nas.user.equals("manager"))menu.add(0,3,4,"从 A97 删除");
        popup.setOnMenuItemClickListener(it->{
            if(it.getItemId()==ORIGINAL||it.getItemId()==HD||it.getItemId()==SMOOTH){
                int at=prepared?player.getCurrentPosition():0;
                boolean play=!prepared||player.isPlaying();
                int requested=it.getItemId();
                a.prefs.edit().putInt("video15",requested).apply();
                a.toast("已记住 · "+(requested==HD?"高清 1080p":requested==ORIGINAL?"原画":"流畅 720p"));
                open(position,requested,at,play,false);
            }
            else a.actions.ask(Collections.singletonList(item),it.getItemId()==3);
            return true;
        });
        popup.show();
    }
    MediaPlayer player;RangeSource source;boolean prepared;Runnable tick;
    Viewer(Main a,List<Nas.Item> items){
        this.a=a;this.items=items;
        overlay=new FrameLayout(a);overlay.setBackgroundColor(0xff0e1010);overlay.setClickable(true);
        stage=new FrameLayout(a);overlay.addView(stage);
        LinearLayout top=a.box(false);top.setBackgroundColor(0xa8000000);
        top.addView(a.icon("back","返回相册",WHITE,v->close()),a.dp(52),a.dp(58));
        title=a.label("",16,WHITE,true);top.addView(title,a.stretch());idx=a.label("",13,0xffdddddd,false);a.pad(idx,12,0);top.addView(idx);
        TextView more=a.label("⋯",25,WHITE,true);more.setGravity(Gravity.CENTER);more.setContentDescription("更多操作");
        more.setOnClickListener(this::menu);top.addView(more,a.dp(48),a.dp(54));
        overlay.addView(top,new FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT,Gravity.TOP));
        a.frame.addView(overlay);a.frame.setBackgroundColor(0xff0e1010);
        a.getWindow().getInsetsController().setSystemBarsAppearance(0,24);
    }
    void status(){
        Nas.Item m=items.get(position);
        title.setText(Main.fmt("yyyy年M月d日  HH:mm",m.time)+(m.local!=null?
            "\n"+Local.caption(m)+" · "+a.nas.user:a.nas.user.equals("manager")?"   "+m.path.split("/")[1]:""));
    }
    void show(int index){open(index,preference(),0,true,false);}
    void open(int index,int requested,int at,boolean play,boolean fallback){
        if(index<0||index>=items.size())return;
        release();mode=requested;failedOver=fallback;resumeMs=at;autoplay=play;position=index;overlay.getChildAt(1).setVisibility(View.VISIBLE);
        int token=generation;
        Nas.Item m=items.get(index);
        idx.setText((index+1)+" / "+items.size());
        status();
        stage.removeAllViews();
        ProgressBar spin=new ProgressBar(a);stage.addView(spin,new FrameLayout.LayoutParams(a.dp(40),a.dp(40),Gravity.CENTER));
        if(m.video){
            Bitmap cover=a.thumbs.get(m.key());
            if(cover!=null){
                ImageView poster=new ImageView(a);poster.setImageBitmap(cover);
                poster.setScaleType(ImageView.ScaleType.FIT_CENTER);poster.setTag("poster");
                stage.addView(poster,0);
            }
            if(m.local!=null||mode==ORIGINAL){video(m,token,spin,0);return;}
            Nas server=a.nas;
            TextView hint=a.label("正在准备播放",14,WHITE,false);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(WRAP_CONTENT,WRAP_CONTENT,Gravity.CENTER);lp.topMargin=a.dp(105);
            stage.addView(hint,lp);
            a.io.submit(()->{
                long size=0;
                boolean hd=requested==HD;
                String reason="";
                try{
                    for(int n=0;n<(hd?4:9)&&generation==token;n++){
                        org.json.JSONObject o=server.post("/play",new org.json.JSONObject().put("path",android.net.Uri.decode(m.path)).put("quality",hd?"hd":"smooth"));
                        reason=o.optString("status");
                        if(reason.equals("ready")){
                            if(!hd||o.optString("quality").equals("hd"))size=o.getLong("size");
                            break;
                        }
                        if(!o.optString("status").equals("waiting"))break;
                        a.ui.post(()->hint.setText(hd?"A97 正在准备高清版…":"A97 正在准备流畅版…"));
                        Thread.sleep(900);
                    }
                }catch(Exception ignored){}
                long bytes=size;String why=reason;
                a.ui.post(()->{if(generation==token){stage.removeView(hint);
                    if(failedOver&&bytes==0){error("原画无法播放，流畅版尚未就绪");return;}
                    if(bytes==0&&hd&&!why.equals("original"))a.toast(why.equals("waiting")?"高清版生成中，先播放原画":"高清版暂不可用，先播放原画");
                    video(m,token,spin,bytes);}});
            });return;
        }
        Zoom photo=new Zoom(a);photo.setImageBitmap(a.thumbs.get(m.key()));stage.addView(photo,0);
        Bitmap prior=recent.get(m.key());
        if(prior!=null){photo.setImageBitmap(prior);stage.removeView(spin);return;}
        Nas api=a.nas;
        a.io.submit(()->{
            if(token!=generation)return;
            try{
                ImageDecoder.Source input=m.local!=null?ImageDecoder.createSource(a.getContentResolver(),m.local):
                    ImageDecoder.createSource(ByteBuffer.wrap(Nas.read(api.open(m.path),Math.min(80*1024*1024,(int)(Runtime.getRuntime().maxMemory()/4)))));
                Bitmap full=ImageDecoder.decodeBitmap(input,(decoder,info,src)->{
                    int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                    double scale=Math.min(1,3000.0/Math.max(w,h));
                    decoder.setTargetSize(Math.max(1,(int)(w*scale)),Math.max(1,(int)(h*scale)));
                });
                a.ui.post(()->{if(generation==token){stage.removeView(spin);photo.setImageBitmap(full);recent.put(m.key(),full);}});
            }catch(Exception|OutOfMemoryError e){a.ui.post(()->{if(token==generation)error("无法打开照片，请检查网络或图片格式");});}
        });
    }
    void error(String message){
        release();stage.removeAllViews();LinearLayout col=a.box(true);col.setGravity(Gravity.CENTER);
        col.addView(a.label(message,15,WHITE,false));a.gap(col,20);col.addView(a.button("重试",false,v->show(position)));stage.addView(col);
    }
    GestureDetector gestures(Zoom z){
        return new GestureDetector(a,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent e){return true;}
            @Override public boolean onDoubleTap(MotionEvent e){
                if(z!=null)z.zoom(z.level>1?1:2.5f,e.getX(),e.getY());return true;
            }
            @Override public boolean onScroll(MotionEvent from,MotionEvent to,float dx,float dy){
                if(z!=null&&z.level>1&&!z.pinch.isInProgress()){z.x-=dx;z.y-=dy;z.clamp();}return true;
            }
            @Override public boolean onFling(MotionEvent from,MotionEvent to,float vx,float vy){
                if(from==null||z!=null&&z.level>1)return false;
                float dx=to.getX()-from.getX();
                if(Math.abs(dx)>a.dp(42)&&Math.abs(vx)>Math.abs(vy)){show(position+(dx>0?-1:1));return true;}
                if(to.getY()-from.getY()>a.dp(85))close();
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e){
                if(z==null)toggle();
                else {View header=overlay.getChildAt(1);if(header!=null)header.setVisibility(header.isShown()?View.GONE:View.VISIBLE);}
                return true;
            }
        });
    }
    final class Zoom extends ImageView {
        float level=1,x,y;
        final GestureDetector detector; final ScaleGestureDetector pinch;
        Zoom(Context c){super(c);setScaleType(ScaleType.FIT_CENTER);detector=gestures(this);
            pinch=new ScaleGestureDetector(c,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                public boolean onScale(ScaleGestureDetector s){zoom(level*s.getScaleFactor(),s.getFocusX(),s.getFocusY());return true;}
            });
        }
        void zoom(float scale,float fx,float fy){
            float old=level;level=Math.max(1,Math.min(scale,6));x=fx-(fx-x)*level/old;y=fy-(fy-y)*level/old;clamp();
        }
        void clamp(){x=Math.max((1-level)*getWidth(),Math.min(0,x));y=Math.max((1-level)*getHeight(),Math.min(0,y));invalidate();}
        @Override protected void onDraw(Canvas c){c.save();c.translate(x,y);c.scale(level,level);super.onDraw(c);c.restore();}
        public boolean onTouchEvent(MotionEvent e){pinch.onTouchEvent(e);detector.onTouchEvent(e);return true;}
    }
    void video(Nas.Item m,int token,ProgressBar spin,long bytes){
        TextureView v=new TextureView(a);stage.addView(v,0);
        GestureDetector detector=gestures(null);
        v.setOnTouchListener((view,e)->{detector.onTouchEvent(e);return true;});
        LinearLayout ctl=a.box(false);ctl.setBackgroundColor(0xb9000000);a.pad(ctl,8,8);
        TextView quality=a.label(m.local!=null?"本机":bytes>0?(mode==HD?"高清":"流畅"):"原画",13,WHITE,true);a.pad(quality,8,6);quality.setOnClickListener(this::menu);
        ctl.addView(quality);
        FrameLayout play=new FrameLayout(a);play.setOnClickListener(x->toggle());
        ctl.addView(play,a.dp(48),a.dp(48));SeekBar seek=new SeekBar(a);ctl.addView(seek,a.stretch());
        TextView time=a.label("00:00",13,WHITE,false);a.pad(time,6,0);ctl.addView(time);
        stage.addView(ctl,new FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT,Gravity.BOTTOM));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){if(prepared)player.seekTo(s.getProgress());}
            public void onProgressChanged(SeekBar s,int n,boolean user){}
        });
        v.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){
            public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){
                if(token!=generation)return;
                try{
                    MediaPlayer p=player=new MediaPlayer();
                    if(m.local!=null)p.setDataSource(a,m.local);
                    else{source=new RangeSource(a.nas,m,bytes,mode==HD);p.setDataSource(source);}
                    Surface surface=new Surface(s);p.setSurface(surface);surface.release();
                    p.setOnVideoSizeChangedListener((q,x,y)->fit(v,x,y));
                    p.setOnErrorListener((q,x,y)->{if(token==generation){
                        if(m.local!=null)error("无法播放本机视频，请检查权限或视频格式");
                        else if(!failedOver){
                            a.toast(bytes>0?"播放副本不可用，尝试原画":"原画播放失败，尝试流畅版");
                            open(position,bytes>0?ORIGINAL:SMOOTH,resumeMs,autoplay,true);
                        }else error("无法播放，请检查网络或视频格式");
                    }return true;});
                    p.setOnPreparedListener(q->{
                        if(token!=generation)return;
                        prepared=true;stage.removeView(spin);seek.setMax(q.getDuration());
                        if(resumeMs>0&&resumeMs<q.getDuration())q.seekTo(resumeMs,MediaPlayer.SEEK_CLOSEST);
                        if(a.foreground&&autoplay)q.start();
                        View poster=stage.findViewWithTag("poster");if(poster!=null)stage.removeView(poster);
                        tick=new Runnable(){
                            int last=-1;
                            public void run(){
                                if(!prepared||token!=generation)return;
                                int pos=q.getCurrentPosition();resumeMs=pos;if(!seek.isPressed())seek.setProgress(pos);
                                time.setText(clock(pos)+" / "+clock(q.getDuration()));
                                int flag=q.isPlaying()?1:0;
                                if(flag!=last){last=flag;play.removeAllViews();play.addView(new Art(a,flag==1?"pause":"play",WHITE),
                                    new FrameLayout.LayoutParams(a.dp(26),a.dp(26),Gravity.CENTER));play.setContentDescription(flag==1?"暂停":"播放");
                                    v.setKeepScreenOn(flag==1);}
                                a.ui.postDelayed(this,340);
                            }
                        };tick.run();
                    });p.prepareAsync();
                }catch(Exception e){error("暂时无法播放此视频");}
            }
            public void onSurfaceTextureUpdated(SurfaceTexture s){}
            public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){if(prepared)fit(v,player.getVideoWidth(),player.getVideoHeight());}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture s){if(token==generation)release();return true;}
        });
    }
    void fit(TextureView v,int w,int h){
        if(w==0||h==0||v.getWidth()==0||v.getHeight()==0)return;
        float scale=Math.min((float)v.getWidth()/w,(float)v.getHeight()/h);
        Matrix matrix=new Matrix();matrix.setScale(scale*w/v.getWidth(),scale*h/v.getHeight(),v.getWidth()/2f,v.getHeight()/2f);v.setTransform(matrix);
    }
    static String clock(int ms){return String.format(Locale.ROOT,"%02d:%02d",ms/60000,(ms/1000)%60);}
    void toggle(){if(prepared){if(player.isPlaying())player.pause();else player.start();}}
    void pause(){if(prepared&&player.isPlaying())player.pause();}
    void release(){
        generation++;prepared=false;if(tick!=null)a.ui.removeCallbacks(tick);
        MediaPlayer p=player;RangeSource r=source;source=null;player=null;
        if(p!=null)new Thread(()->{if(r!=null)r.close();p.release();}).start();
    }
    void close(){
        release();recent.evictAll();a.frame.removeView(overlay);a.frame.setBackgroundColor(Main.PAPER);
        a.getWindow().getInsetsController().setSystemBarsAppearance(24,24);a.viewer=null;a.grid();if(a.tab==2)a.local.closed();
    }
    static final class RangeSource extends MediaDataSource {
        final Nas api;final Nas.Item item;final long size;final boolean smooth,hd;
        volatile boolean closed;volatile HttpsURLConnection h;
        DataInputStream input;long next=-1;
        static final int BLOCK=256*1024;
        final LinkedHashMap<Long,byte[]> blocks=new LinkedHashMap<Long,byte[]>(32,0.75f,true){
            protected boolean removeEldestEntry(Map.Entry<Long,byte[]> e){return size()>40;}
        };
        RangeSource(Nas n,Nas.Item m,long bytes,boolean high){hd=high;api=n;item=m;smooth=bytes>0;size=smooth?bytes:m.size;}
        public long getSize(){return size;}
        public synchronized int readAt(long offset,byte[] buffer,int at,int count)throws IOException{
            if(offset<0||offset>=size||closed)return -1;if(count==0)return 0;
            long start=(offset/BLOCK)*BLOCK;
            byte[] chunk=blocks.get(start);
            if(chunk==null){
                chunk=new byte[(int)Math.min(size-start,BLOCK)];
                for(int attempt=0;attempt<2;attempt++){
                    if(closed)return -1;
                    try{
                        if(next!=start||input==null){
                            disconnect();
                            HttpsURLConnection conn=smooth?api.side((hd?"/hd":"/stream")+item.path):api.open(item.path);
                            h=conn;conn.setReadTimeout(15000);conn.setRequestProperty("Range","bytes="+start+"-");
                            Nas.check(conn);
                            if(conn.getResponseCode()!=206&&start!=0)throw new IOException();
                            input=new DataInputStream(new BufferedInputStream(conn.getInputStream(),131072));
                        }
                        input.readFully(chunk);next=start+chunk.length;
                        blocks.put(start,chunk);
                        if(next==size)disconnect();
                        break;
                    }catch(IOException e){disconnect();if(attempt==1||closed)throw e;}
                }
            }
            int begin=(int)(offset-start),got=Math.min(count,chunk.length-begin);
            System.arraycopy(chunk,begin,buffer,at,got);return got;
        }
        void disconnect(){
            HttpsURLConnection old=h;h=null;input=null;next=-1;if(old!=null)old.disconnect();
        }
        public void close(){closed=true;HttpsURLConnection old=h;if(old!=null)old.disconnect();}
    }
}
