package cn.home.shiguang.admin;

import android.graphics.SurfaceTexture;
import android.media.*;
import android.view.Surface;
import android.opengl.*;
import java.io.*;
import java.nio.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

final class Transcode {
    MediaCodec enc,dec; MediaExtractor src,audio; MediaMuxer mux;
    Surface input,output;SurfaceTexture tex;
    EGLDisplay display;EGLContext context;EGLSurface surface;
    int program,w,h;
    final float[] matrix=new float[16];FloatBuffer quad;
    boolean available;
    static boolean run(Previews previews,File f,File tmp)throws Exception{
        Transcode t=new Transcode();try{return t.encode(previews,f,tmp);}finally{t.release();}
    }
    boolean encode(Previews previews,File f,File tmp)throws Exception{
        src=new MediaExtractor();src.setDataSource(f.getPath());
        int vi=-1,ai=-1;
        for(int i=0;i<src.getTrackCount();i++){
            String mime=src.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if(mime.startsWith("video/")&&vi<0)vi=i;
            if(mime.startsWith("audio/")&&ai<0)ai=i;
        }
        if(vi<0)return false;
        src.selectTrack(vi);
        MediaFormat v=src.getTrackFormat(vi);
        int iw=v.getInteger("width"),ih=v.getInteger("height"),rot=v.getInteger("rotation-degrees",0);
        long duration=v.getLong("durationUs",0);
        String mime=v.getString("mime");
        if(duration<=0||iw<2||ih<2)return false;
        if("video/avc".equals(mime)&&Album.ext(f).equals("mp4")&&Math.max(iw,ih)<=1920&&Math.min(iw,ih)<=1080&&
            (double)f.length()*8000000/duration<10000000)return false;
        if(ai>=0){
            if(!"audio/mp4a-latm".equals(src.getTrackFormat(ai).getString("mime")))return false;
            audio=new MediaExtractor();audio.setDataSource(f.getPath());audio.selectTrack(ai);
        }
        long estimate=(duration/1000000+2)*1300000+16000000;
        if(estimate>=(5L<<30)||previews.h.root.getUsableSpace()<estimate+previews.h.reserve)throw new IOException();
        previews.trim(estimate,false);
        double factor=Math.min(1,Math.min(1920./Math.max(iw,ih),1080./Math.min(iw,ih)));
        w=Math.max(2,((int)Math.round(iw*factor/2))*2);h=Math.max(2,((int)Math.round(ih*factor/2))*2);
        MediaFormat dest=MediaFormat.createVideoFormat("video/avc",w,h);
        dest.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        dest.setInteger(MediaFormat.KEY_BIT_RATE,8000000);
        dest.setInteger(MediaFormat.KEY_FRAME_RATE,30);dest.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,2);
        enc=MediaCodec.createEncoderByType("video/avc");enc.configure(dest,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
        input=enc.createInputSurface();setup();enc.start();
        v.setInteger("rotation-degrees",0);
        dec=MediaCodec.createDecoderByType(mime);dec.configure(v,output,null,0);dec.start();
        mux=new MediaMuxer(tmp.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);mux.setOrientationHint(rot);
        int aTrack=ai<0?-1:mux.addTrack(audio.getTrackFormat(ai)),track=-1;
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        boolean eof=false,complete=false;
        long nextFrame=0,watch=android.os.SystemClock.elapsedRealtime();int count=0,sound=0;
        ByteBuffer ab=ByteBuffer.allocateDirect(524288);MediaCodec.BufferInfo au=new MediaCodec.BufferInfo();
        while(true){
            if(Thread.currentThread().isInterrupted()||!previews.h.accounts.live()||android.os.SystemClock.elapsedRealtime()-watch>30000)throw new IOException();
            if(!eof){
                int slot=dec.dequeueInputBuffer(2000);
                if(slot>=0){
                    ByteBuffer in=dec.getInputBuffer(slot);int n=src.readSampleData(in,0);
                    if(n<0){dec.queueInputBuffer(slot,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);eof=true;}
                    else{dec.queueInputBuffer(slot,0,n,src.getSampleTime(),0);src.advance();}
                }
            }
            for(;;){
                int slot=enc.dequeueOutputBuffer(info,complete?10000:0);
                if(slot==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){track=mux.addTrack(enc.getOutputFormat());mux.start();continue;}
                if(slot<0)break;
                if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                    mux.writeSampleData(track,enc.getOutputBuffer(slot),info);count++;
                    watch=android.os.SystemClock.elapsedRealtime();
                }
                boolean end=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                enc.releaseOutputBuffer(slot,false);
                while(audio!=null&&track>=0&&audio.getSampleTrackIndex()>=0&&(end||audio.getSampleTime()<=info.presentationTimeUs)){
                    if(audio.getSampleTime()<0){audio.advance();continue;}
                    ab.clear();int n=audio.readSampleData(ab,0);if(n<0)break;
                    au.set(0,n,audio.getSampleTime(),MediaCodec.BUFFER_FLAG_KEY_FRAME);mux.writeSampleData(aTrack,ab,au);sound++;audio.advance();
                }
                if(end){mux.stop();return count>0&&(audio==null||sound>0);}
            }
            if(!complete){
                int slot=dec.dequeueOutputBuffer(info,4000);
                if(slot>=0){
                    long ts=info.presentationTimeUs;
                    boolean draw=info.size>0&&ts>=0&&ts+1000>=nextFrame;
                    dec.releaseOutputBuffer(slot,draw);
                    if(draw){
                        // Slow an in-flight encode during writes without stalling MediaCodec.
                        if(previews.busy())Thread.sleep(35);
                        frame(ts);nextFrame=Math.max(nextFrame,ts-15000)+33333;
                    }
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0){complete=true;enc.signalEndOfInputStream();}
                }
            }
        }
    }
    int shader(int kind,String src){
        int id=glCreateShader(kind);glShaderSource(id,src);glCompileShader(id);return id;
    }
    void setup()throws Exception{
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);int[] ver=new int[2];
        if(!eglInitialize(display,ver,0,ver,1))throw new IOException();
        EGLConfig[] cfg=new EGLConfig[1];
        int[] args={EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,0x3142,1,EGL_NONE};
        if(!eglChooseConfig(display,args,0,cfg,0,1,ver,0)||ver[0]<1)throw new IOException();
        context=eglCreateContext(display,cfg[0],EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
        surface=eglCreateWindowSurface(display,cfg[0],input,new int[]{EGL_NONE},0);
        if(!eglMakeCurrent(display,surface,surface,context))throw new IOException();
        int[] names=new int[1];glGenTextures(1,names,0);int target=GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        glBindTexture(target,names[0]);glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        tex=new SurfaceTexture(names[0]);output=new Surface(tex);
        tex.setOnFrameAvailableListener(t->{synchronized(this){available=true;notifyAll();}});
        program=glCreateProgram();
        glAttachShader(program,shader(GL_VERTEX_SHADER,"attribute vec2 p; varying vec2 uv; uniform mat4 m; void main(){gl_Position=vec4(p,0.,1.);uv=(m*vec4((p+1.)*.5,0.,1.)).xy;}"));
        glAttachShader(program,shader(GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES s;varying vec2 uv;void main(){gl_FragColor=texture2D(s,uv);}"));
        glLinkProgram(program);glUseProgram(program);int[] ok=new int[1];glGetProgramiv(program,GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IOException();
        quad=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{-1,-1,1,-1,-1,1,1,1});quad.position(0);
        int p=glGetAttribLocation(program,"p");glEnableVertexAttribArray(p);glVertexAttribPointer(p,2,GL_FLOAT,false,0,quad);
        glViewport(0,0,w,h);
    }
    void frame(long ts)throws Exception{
        synchronized(this){if(!available)wait(5000);if(!available)throw new IOException();available=false;}
        tex.updateTexImage();tex.getTransformMatrix(matrix);
        glUniformMatrix4fv(glGetUniformLocation(program,"m"),1,false,matrix,0);glDrawArrays(GL_TRIANGLE_STRIP,0,4);
        EGLExt.eglPresentationTimeANDROID(display,surface,ts*1000);
        if(!eglSwapBuffers(display,surface))throw new IOException();
    }
    void release(){
        try{if(dec!=null)dec.release();}catch(Exception ignored){}
        try{if(enc!=null)enc.release();}catch(Exception ignored){}
        try{if(mux!=null)mux.release();}catch(Exception ignored){}
        if(src!=null)src.release();if(audio!=null)audio.release();
        if(output!=null)output.release();if(tex!=null)tex.release();
        if(display!=null){
            eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
            if(surface!=null)eglDestroySurface(display,surface);if(context!=null)eglDestroyContext(display,context);
            eglReleaseThread();eglTerminate(display);
        }
        if(input!=null)input.release();
    }
}
