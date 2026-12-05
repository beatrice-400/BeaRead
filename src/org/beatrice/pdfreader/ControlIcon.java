package org.beatrice.pdfreader;

import android.graphics.*;
import android.graphics.drawable.Drawable;

final class ControlIcon extends Drawable {
    enum Kind { BACK, SEARCH, WIDTH, HEIGHT, ROTATE }
    private final Kind kind;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    ControlIcon(Kind kind){this.kind=kind;pen.setColor(0xffe5edf8);pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(1.8f);pen.setStrokeCap(Paint.Cap.ROUND);pen.setStrokeJoin(Paint.Join.ROUND);}
    private void path(Canvas c,float... xy){Path p=new Path();p.moveTo(xy[0],xy[1]);for(int i=2;i<xy.length;i+=2)p.lineTo(xy[i],xy[i+1]);c.drawPath(p,pen);}
    @Override public void draw(Canvas c){
        Rect r=getBounds();int save=c.save();c.translate(r.left,r.top);c.scale(r.width()/24f,r.height()/24f);
        switch(kind){
            case BACK:path(c,11,5,4,12,11,19);path(c,4,12,21,12);break;
            case SEARCH:c.drawCircle(10,10,6,pen);path(c,14.4f,14.4f,20,20);break;
            case HEIGHT:c.rotate(90,12,12);
            case WIDTH:path(c,3,5,3,19);path(c,21,5,21,19);path(c,7,12,17,12);path(c,10,9,7,12,10,15);path(c,14,9,17,12,14,15);break;
            case ROTATE:c.drawArc(3,3,21,21,0,270,false,pen);path(c,12,3,16,3,16,7);break;
        }
        c.restoreToCount(save);
    }
    @Override public void setAlpha(int alpha){pen.setAlpha(alpha);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){pen.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
