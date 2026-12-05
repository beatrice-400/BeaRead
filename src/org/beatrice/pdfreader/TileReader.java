package org.beatrice.pdfreader;

import android.content.Context;
import android.graphics.*;
import android.util.LruCache;
import android.view.*;
import android.widget.OverScroller;
import java.util.*;

/** Virtual vertical document in PDF points; the UI thread only composes cached bitmaps. */
final class TileReader extends View {
    interface Host {
        void pageChanged(int page);
        void render(Request request);
        void select(int page, float x, float y, boolean extend);
        void copy(String text);
        void toggleControls();
    }
    static final int TILE = 384;
    static final class Request {
        final int page, level, x, y, w, h, fullW, fullH;
        final String key;
        Request(int page, int level, int x, int y, int w, int h, int fullW, int fullH) {
            this.page=page; this.level=level; this.x=x; this.y=y; this.w=w; this.h=h; this.fullW=fullW; this.fullH=fullH;
            key=page+":"+level+":"+x+":"+y;
        }
    }
    static final class Mark {
        final int page, from, to; final String text; final List<RectF> rects;
        Mark(int page, int from, int to, String text, List<RectF> rects) { this.page=page;this.from=from;this.to=to;this.text=text;this.rects=rects; }
    }
    private final Host host;
    private final OverScroller fling;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final Paint smooth=new Paint(Paint.FILTER_BITMAP_FLAG), solid=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(32*1024*1024){
        @Override protected int sizeOf(String key,Bitmap b){return b.getAllocationByteCount();}
    };
    private final LinkedHashSet<String> failed = new LinkedHashSet<>();
    private final RectF dst=new RectF();
    private float[] widths={}, heights={}, top={};
    private float maxWidth, docHeight, zoom=1, sx, sy;
    private int sharpLevel, oldLevel, current=-1;
    private String inflight;
    private boolean scaling, selectionDrag, multiTouch;
    private boolean fitHeight, fitted;
    private Mark selection, match;
    private List<Mark> matches=Collections.emptyList();
    private ActionMode actionMode;
    private final Runnable settle = () -> { int level=level(); if(level!=sharpLevel){oldLevel=sharpLevel;sharpLevel=level;} invalidate(); };

    TileReader(Context c, Host host) {
        super(c); this.host=host; setBackgroundColor(0xff1c2330); setFocusable(true);
        fling=new OverScroller(c);
        gestures=new GestureDetector(c,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(android.view.MotionEvent e){fling.forceFinished(true);return true;}
            @Override public boolean onScroll(MotionEvent a,MotionEvent b,float x,float y){
                if (!scaling && !multiTouch && !selectionDrag) { sx+=x; sy+=y; clamp(); redraw(); } return true;
            }
            @Override public boolean onFling(MotionEvent a,MotionEvent b,float vx,float vy){
                if(!scaling&&!multiTouch&&!selectionDrag){fling.fling((int)sx,(int)sy,-(int)vx,-(int)vy,0,(int)maxX(),0,(int)maxY());postInvalidateOnAnimation();}return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e){ clearSelection(); float start=widthZoom(pageNow()); changeZoom(zoom>start*1.3f?start:start*2.25f,e.getX(),e.getY()); redraw(); return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e){if(selection!=null)clearSelection();else if(!multiTouch)performClick();return true;}
            @Override public void onLongPress(MotionEvent e){ if(!multiTouch&&!scaling) hit(e.getX(),e.getY(),false); }
        });
        pinch=new ScaleGestureDetector(c,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            private float focusX,focusY;
            @Override public boolean onScaleBegin(ScaleGestureDetector d){scaling=true; clearSelection(); removeCallbacks(settle);focusX=d.getFocusX();focusY=d.getFocusY();return true;}
            @Override public boolean onScale(ScaleGestureDetector d){
                changeZoom(zoom*d.getScaleFactor(),focusX,focusY); sx+=focusX-d.getFocusX();sy+=focusY-d.getFocusY();focusX=d.getFocusX();focusY=d.getFocusY();clamp();postInvalidateOnAnimation();return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d){scaling=false;redraw();}
        });
        pinch.setQuickScaleEnabled(false);
    }
    @Override public boolean performClick(){super.performClick();if(count()>0)host.toggleControls();return true;}
    void document(float[] w,float[] h,int start) {
        clearSelection();fling.forceFinished(true);match=null;matches=Collections.emptyList();cache.evictAll();failed.clear();inflight=null;
        widths=w;heights=h;top=new float[h.length];docHeight=0;maxWidth=0;sharpLevel=oldLevel=0;current=-1;
        for(int i=0;i<h.length;i++){top[i]=docHeight;docHeight+=h[i]+12;maxWidth=Math.max(maxWidth,w[i]);}
        if(h.length>0) fit(false,Math.min(h.length-1,Math.max(0,start)));else invalidate();
    }
    void dimensions(int start,float[] w,float[] h){
        int anchor=pageNow(); float offset=sy/zoom-top[anchor];
        for(int i=0;i<w.length;i++){widths[start+i]=w[i];heights[start+i]=h[i];}
        docHeight=0;maxWidth=0;
        for(int i=0;i<heights.length;i++){top[i]=docHeight;docHeight+=heights[i]+12;maxWidth=Math.max(maxWidth,widths[i]);}
        sy=(top[anchor]+offset)*zoom;clamp();redraw();
    }
    int count(){return widths.length;}
    int pageNow(){return heights.length==0?0:pageAt((sy+getHeight()*.35f-yInset())/zoom);}
    private int pageAt(float y){int p=Arrays.binarySearch(top,y);return Math.max(0,p>=0?p:-p-2);}
    private float widthZoom(int p){return Math.max(.12f,(Math.max(1,getWidth()-dp(20)))/widths[p]);}
    void fit(boolean height,int page){
        if(count()==0)return; if(getWidth()==0||getHeight()==0){post(()->fit(height,page));return;}
        fitted=true;fitHeight=height; float desired=height?(getHeight()-dp(20))/heights[page]:widthZoom(page);
        zoom=Math.max(.08f,desired); sx=(maxWidth*zoom-getWidth())*.5f; sy=top[page]*zoom;clamp();redraw();
    }
    void jump(int page){if(count()==0)return;sy=top[Math.max(0,Math.min(page,count()-1))]*zoom;clamp();redraw();}
    void highlight(List<Mark> all, Mark active){matches=all;match=active;if(active!=null){
        float y=active.rects.isEmpty()?0:active.rects.get(0).top;sy=(top[active.page]+y)*zoom-getHeight()*.28f;clamp();redraw();
    }else invalidate();}
    void selected(Mark word){
        selection=word; invalidate(); if (word==null||word.text==null||word.text.trim().isEmpty()) return;
        if(actionMode==null)actionMode=startActionMode(new ActionMode.Callback(){
            public boolean onCreateActionMode(ActionMode mode,Menu menu){menu.add("Копировать");return true;}
            public boolean onPrepareActionMode(ActionMode mode,Menu menu){return false;}
            public boolean onActionItemClicked(ActionMode mode,MenuItem item){if(selection!=null)host.copy(selection.text);mode.finish();return true;}
            public void onDestroyActionMode(ActionMode mode){actionMode=null;selection=null;invalidate();}
        },ActionMode.TYPE_FLOATING);
    }
    Mark selection(){return selection;}
    void updateMatches(List<Mark> all){matches=all;invalidate();}
    private void clearSelection(){if(actionMode!=null)actionMode.finish();selection=null;}
    private void hit(float x,float y,boolean extend){
        if(count()==0)return;int p=pageAt((sy+y-yInset())/zoom); if(extend && selection!=null)p=selection.page;
        float px=(x-left(p))/zoom,py=(y-pageTop(p))/zoom;
        if(extend|| (px>=0&&px<=widths[p]&&py>=0&&py<=heights[p]))host.select(p,px,py,extend);
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(count()==0)return true;
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN: multiTouch=false; selectionDrag=false; if(selection!=null&&!selection.rects.isEmpty()){
                RectF r=selection.rects.get(selection.rects.size()-1);selectionDrag=Math.hypot(e.getX()-(left(selection.page)+r.right*zoom),e.getY()-(pageTop(selection.page)+r.bottom*zoom))<dp(30);
            }break;
            case MotionEvent.ACTION_POINTER_DOWN:multiTouch=true;selectionDrag=false; break;
        }
        pinch.onTouchEvent(e);if(selectionDrag&&e.getActionMasked()==MotionEvent.ACTION_MOVE)hit(e.getX(),e.getY(),true);else gestures.onTouchEvent(e);
        if(e.getActionMasked()==MotionEvent.ACTION_UP||e.getActionMasked()==MotionEvent.ACTION_CANCEL){selectionDrag=false;redraw();}
        return true;
    }
    @Override public void computeScroll(){if(fling.computeScrollOffset()){sx=fling.getCurrX();sy=fling.getCurrY();postInvalidateOnAnimation();}}
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        if(count()==0||w==0||h==0)return;
        fling.forceFinished(true);
        int p=pageAt((sy+oh*.35f-yInset())/zoom);
        if(fitted&&(fitHeight||w!=ow)){
            float anchor=sy/zoom;
            zoom=Math.max(.08f,fitHeight?(h-dp(20))/heights[p]:widthZoom(p));
            sy=anchor*zoom;sx=(maxWidth*zoom-w)*.5f;
        }
        clamp();redraw();
    }
    private float dp(float px){return px*getResources().getDisplayMetrics().density;}
    private float maxX(){return Math.max(0,maxWidth*zoom+dp(20)-getWidth());}
    private float maxY(){return Math.max(0,docHeight*zoom+dp(20)-getHeight());}
    private float xInset(){return Math.max(dp(10),(getWidth()-maxWidth*zoom)*.5f);}
    private float yInset(){return dp(10);}
    private float left(int p){return xInset()+(maxWidth-widths[p])*zoom*.5f-sx;}
    private float pageTop(int p){return yInset()+top[p]*zoom-sy;}
    private void clamp(){sx=Math.max(0,Math.min(maxX(),sx));sy=Math.max(0,Math.min(maxY(),sy));}
    private int level(){return Math.max(1,(int)Math.ceil(zoom*8));}
    private void changeZoom(float z,float x,float y){
        float min=Math.min(.2f,widthZoom(pageNow()));float nz=Math.max(min,Math.min(16,z));
        if(nz==zoom)return; float ax=(sx+x-xInset())/zoom, ay=(sy+y-yInset())/zoom;
        fitted=false;zoom=nz;sx=ax*zoom+xInset()-x;sy=ay*zoom+yInset()-y;clamp();
    }
    private void redraw(){postInvalidateOnAnimation();removeCallbacks(settle);if(!scaling)postDelayed(settle,90);}
    void rendered(Request r,Bitmap b){
        if(!r.key.equals(inflight))return;
        inflight=null;if(b!=null)cache.put(r.key,b);else{if(failed.size()>=64)failed.remove(failed.iterator().next());failed.add(r.key);}postInvalidateOnAnimation();
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas); if(count()==0)return;
        int first=pageAt((sy-yInset())/zoom),last=pageAt((sy+getHeight()-yInset())/zoom);
        int active=pageNow();if(current!=active){current=active;host.pageChanged(active);}
        Request best=null; float priority=Float.POSITIVE_INFINITY;
        for(int p=first;p<=last;p++){
            float l=left(p),t=pageTop(p),w=widths[p]*zoom,h=heights[p]*zoom;
            if(t+h<0||t>getHeight())continue;
            solid.setColor(Color.WHITE);canvas.drawRect(l,t,l+w,t+h,solid);
            int pw=Math.max(1,Math.round(widths[p]*Math.min(.65f,640f/Math.max(widths[p],heights[p]))));
            int ph=Math.max(1,Math.round(pw*heights[p]/widths[p]));
            Request preview=new Request(p,0,0,0,pw,ph,pw,ph);
            Bitmap b=cache.get(preview.key);
            if(b!=null){dst.set(l,t,l+w,t+h);canvas.drawBitmap(b,null,dst,smooth);}
            if(oldLevel>0&&oldLevel!=sharpLevel) drawTiles(canvas,p,oldLevel,l,t,w,h,false);
            Request candidate=sharpLevel==0?null:drawTiles(canvas,p,sharpLevel,l,t,w,h,!scaling&&fling.isFinished()&&inflight==null);
            if(b==null && !failed.contains(preview.key) && candidate==null && (!scaling || sharpLevel==0))candidate=preview;
            if(candidate!=null){float score=Math.abs(t+h*.5f-getHeight()*.5f);if(score<priority){priority=score;best=candidate;}}
            for(Mark m:matches)if(m.page==p) drawMark(canvas,m,l,t,m==match?0x9bff951b:0x5affce42,false);
            if(selection!=null&&selection.page==p)drawMark(canvas,selection,l,t,0x753c88ff,true);
        }
        if(inflight==null&&best!=null){inflight=best.key;host.render(best);}
    }
    private Request drawTiles(Canvas canvas,int page,int scale,float l,float t,float w,float h,boolean request){
        int rw=Math.max(1,(int)Math.ceil(widths[page]*scale/8f)),rh=Math.max(1,(int)Math.ceil(heights[page]*scale/8f));
        int x0=Math.max(0,(int)Math.floor((-l)*rw/w/TILE)),x1=Math.min((rw-1)/TILE,(int)Math.floor((getWidth()-l)*rw/w/TILE));
        int y0=Math.max(0,(int)Math.floor((-t)*rh/h/TILE)),y1=Math.min((rh-1)/TILE,(int)Math.floor((getHeight()-t)*rh/h/TILE));
        Request closest=null;double score=Double.POSITIVE_INFINITY;
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
            int ax=x*TILE,ay=y*TILE,tw=Math.min(TILE,rw-ax),th=Math.min(TILE,rh-ay);
            String key=page+":"+scale+":"+ax+":"+ay;Bitmap b=cache.get(key);
            float x1p=l+w*ax/rw,y1p=t+h*ay/rh,x2p=l+w*(ax+tw)/rw,y2p=t+h*(ay+th)/rh;
            if(b!=null){dst.set(x1p,y1p,x2p,y2p);canvas.drawBitmap(b,null,dst,smooth);}
            else if(request&&!failed.contains(key)){
                double dist=Math.hypot((x1p+x2p-getWidth())*.5f,(y1p+y2p-getHeight())*.5f);
                if(dist<score){score=dist;closest=new Request(page,scale,ax,ay,tw,th,rw,rh);}
            }
        }return closest;
    }
    private void drawMark(Canvas c,Mark m,float x,float y,int color,boolean handle){
        solid.setColor(color);for(RectF b:m.rects)c.drawRect(x+b.left*zoom,y+b.top*zoom,x+b.right*zoom,y+b.bottom*zoom,solid);
        if(handle&&!m.rects.isEmpty()){RectF b=m.rects.get(m.rects.size()-1);solid.setColor(0xff7bb0ff);c.drawCircle(x+b.right*zoom,y+b.bottom*zoom,dp(7),solid);}
    }
}
