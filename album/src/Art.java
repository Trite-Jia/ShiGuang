package cn.home.shiguang;
import android.content.Context;
import android.graphics.*;
import android.view.View;

final class Art extends View{
    final String type; final int color;
    Art(Context c,String s,int rgb){super(c);type=s;color=rgb;}
    Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    void fill(int col){p.setColor(col);p.setStyle(Paint.Style.FILL);}
    void line(int col,float weight){
        p.setColor(col);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(weight);
        p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
    }
    void path(Canvas c,String data){
        Path path=new Path();
        java.util.StringTokenizer it=new java.util.StringTokenizer(data.replaceAll("([a-zA-Z])"," $1 "));
        while(it.hasMoreTokens()){
            char k=it.nextToken().charAt(0);
            if(k=='Z'){path.close();continue;}
            float a=Float.parseFloat(it.nextToken());
            if(k=='h'){path.rLineTo(a,0);continue;}
            if(k=='H'||k=='V'){float[] o=new float[2];new PathMeasure(path,false).getPosTan(new PathMeasure(path,false).getLength(),o,null);
                path.lineTo(k=='H'?a:o[0],k=='V'?a:o[1]);continue;}
            float b=Float.parseFloat(it.nextToken());
            if(k=='M')path.moveTo(a,b);else if(k=='L')path.lineTo(a,b);else if(k=='l')path.rLineTo(a,b);
            else{
                float x=Float.parseFloat(it.nextToken()),y=Float.parseFloat(it.nextToken());
                if(k=='Q')path.quadTo(a,b,x,y);
                else path.cubicTo(a,b,x,y,Float.parseFloat(it.nextToken()),Float.parseFloat(it.nextToken()));
            }
        }
        c.drawPath(path,p);
    }
    @Override protected void onDraw(Canvas c){
        c.save();
        float w=getWidth(),h=getHeight();
        if(type.equals("hills")){
            c.scale(w/360f,h/190f);
            Path clip=new Path();clip.addRoundRect(new RectF(0,0,360,190),28,28,Path.Direction.CW);c.clipPath(clip);
            fill(0xfffff3db);p.setShader(new LinearGradient(0,0,300,190,0xffffefcf,0xfffae5ce,Shader.TileMode.CLAMP));
            c.drawRect(0,0,360,190,p);p.setShader(null);
            fill(0xffff9760);c.drawCircle(240,72,39,p);
            fill(0xfffef8eb);path(c,"M26 68 Q34 53 50 58 C64 32 98 35 108 57 Q124 55 132 68 Z");
            line(0xff4e786b,1.8f);path(c,"M154 43 Q159 42 163 48 Q166 41 173 41 M180 28 Q184 27 187 32 Q191 27 195 28");
            fill(0xff9ccdb4);path(c,"M0 109 Q49 64 103 90 Q153 122 209 112 Q319 67 360 91 V190 H0 Z");
            fill(0xff5cab94);path(c,"M0 75 C81 83 81 146 211 138 L360 120 V190 H0 Z");
            fill(0xffd5eee2);path(c,"M0 153 Q57 134 119 137 Q162 136 202 129 L307 134 L242 190 H0 Z");
            fill(0xfffdf2d3);path(c,"M40 157 Q111 145 164 146 Q79 153 40 157 M106 166 L186 151 L169 160 Z");
            fill(0xff227e70);path(c,"M56 190 Q91 179 165 166 Q224 154 263 121 Q319 82 360 80 V190 Z");
            fill(0xff0e594f);path(c,"M206 190 Q281 141 360 140 V190 Z");
            for(int a=0;a<4;a++){float x=272+a*16,y=(float)(133-a*6),r=26+(a%3)*9;
                path(c,"M"+x+" "+(y-r)+" l-10 "+r+" h20 Z");c.drawRect(x-1.5f,y,x+1.5f,y+10,p);}
            c.restore();return;
        }
        c.translate(w/2,h/2);float s=Math.min(w,h)/30;c.scale(s,s);c.translate(-15,-15);line(color,2);
        switch(type){
            case "phone":c.drawRoundRect(7,2,23,28,4,4,p);c.drawLine(13,24,17,24,p);break;
            case "album":c.drawRoundRect(4,4,26,26,5,5,p);path(c,"M4 20 L10 14 Q11 13 12 14 L17 19 L20 16 Q21 15 22 16 L26 20");fill(color);c.drawCircle(19,10,2,p);break;
            case "cloud":path(c,"M10 23 L9 23 C0 23 0 11 7 11 C9 2 22 3 23 12 C30 14 28 23 22 23 L20 23 M15 26 L15 13 M10 18 L15 13 L20 18");break;
            case "refresh":c.drawArc(5,5,25,25,23,311,false,p);path(c,"M24 5 L24 12 L17 12");break;
            case "check":path(c,"M6 15 L12 21 L24 8");break;
            case "close":path(c,"M7 7 L23 23 M7 23 L23 7");break;
            case "back":path(c,"M18 5 L8 15 L18 25");break;
            case "play":fill(color);path(c,"M9 5 L24 15 L9 25Z");break;
            case "pause":fill(color);c.drawRect(7,5,13,25,p);c.drawRect(17,5,23,25,p);break;
            case "user":c.drawCircle(15,10,5,p);path(c,"M5 25 C5 14 25 14 25 25");break;
            case "key":c.drawRoundRect(6,12,24,26,4,4,p);path(c,"M10 12 L10 9 C10 2 20 2 20 9 L20 12 M15 18 L15 21");break;
            case "eye":path(c,"M2 15 Q15 -2 28 15 Q15 32 2 15Z");c.drawCircle(15,15,4,p);break;
            case "video":c.drawRoundRect(3,7,20,23,3,3,p);path(c,"M20 13 L27 9 V21 L20 17Z");break;
            case "wifi":path(c,"M3 11 Q15 0 27 11 M7 16 Q15 8 23 16 M11 21 Q15 17 19 21");fill(color);c.drawCircle(15,25,1.6f,p);break;
        }
        c.restore();
    }
}
