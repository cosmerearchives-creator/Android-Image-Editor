package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.Arrays;

/** One finger edits. Two fingers always pan and zoom without committing a mark. */
final class RefineView extends View {
    interface Commit { void stroke(CutoutMask.Tool tool,float[] points,float radius); }
    private final Commit commit;
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private final BitmapShader checks;
    private final float dp;
    private Bitmap original,result,highlight;
    private float zoom=1,dx,dy,lastX,lastY,lastSpan;
    private boolean moving;
    private float[] points=new float[128];
    private int used;
    CutoutMask.Tool tool=CutoutMask.Tool.RECHECK;
    int size=48;
    boolean ghost=true;

    RefineView(Context context,Commit commit) {
        super(context);
        this.commit=commit;
        dp=getResources().getDisplayMetrics().density;
        int n=Math.max(1,Math.round(10*dp));
        Bitmap tile=Bitmap.createBitmap(n*2,n*2,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(tile);
        canvas.drawColor(0xff242936);
        paint.setColor(0xff393f4d);
        canvas.drawRect(0,0,n,n,paint);
        canvas.drawRect(n,n,n*2,n*2,paint);
        checks=new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT);
    }

    void display(Bitmap src,Bitmap edited) {
        original=src;
        result=edited;
        invalidate();
    }

    void highlight(Bitmap overlay) {
        highlight=overlay;
        invalidate();
    }

    private float scale() {
        return zoom*Math.min((float)getWidth()/original.getWidth(),(float)getHeight()/original.getHeight());
    }

    private float left() { return (getWidth()-original.getWidth()*scale())/2+dx; }
    private float top() { return (getHeight()-original.getHeight()*scale())/2+dy; }

    @Override protected void onDraw(Canvas c) {
        if (original==null) return;
        float s=scale();
        c.save();
        c.translate(left(),top());
        c.scale(s,s);
        Rect bounds=new Rect(0,0,original.getWidth(),original.getHeight());
        c.clipRect(bounds);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(checks);
        c.drawRect(bounds,paint);
        paint.setShader(null);
        if (ghost) {
            paint.setAlpha(85);
            c.drawBitmap(original,null,bounds,paint);
            paint.setAlpha(255);
        }
        c.drawBitmap(result,null,bounds,paint);
        if (highlight!=null) c.drawBitmap(highlight,null,bounds,paint);
        if (used>0) {
            float radius=(tool==CutoutMask.Tool.SMART ? 8 : size)*dp/s;
            paint.setColor(tool==CutoutMask.Tool.ERASE ? 0x88ff7069 : 0x8872eadc);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(2*radius);
            if (used>2) c.drawPath(path,paint);
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(2*dp/s);
            c.drawCircle(points[used-2],points[used-1],radius,paint);
            paint.setStyle(Paint.Style.FILL);
        }
        c.restore();
    }

    private void mark(float screenX,float screenY) {
        float x=(screenX-left())/scale(),y=(screenY-top())/scale();
        if (x<0 || x>=original.getWidth() || y<0 || y>=original.getHeight()) return;
        if (tool==CutoutMask.Tool.RECHECK || tool==CutoutMask.Tool.SMART) used=0;
        if (used>0 && Math.hypot(x-points[used-2],y-points[used-1])<dp/scale()) return;
        if (used==points.length) points=Arrays.copyOf(points,used*2);
        points[used++]=x;
        points[used++]=y;
        if (used==2) { path.reset(); path.moveTo(x,y); }
        else path.lineTo(x,y);
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled() || original==null) return false;
        int action=e.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            moving=false;
            used=0;
        }
        if (action==MotionEvent.ACTION_CANCEL) {
            used=0;
            invalidate();
            return true;
        }
        if (e.getPointerCount()>=2) {
            used=0;
            float x=(e.getX()+e.getX(1))/2,y=(e.getY()+e.getY(1))/2;
            float span=Math.max(1,(float)Math.hypot(e.getX()-e.getX(1),e.getY()-e.getY(1)));
            if (moving && action==MotionEvent.ACTION_MOVE) {
                float before=zoom;
                zoom=Math.max(1,Math.min(16,zoom*span/lastSpan));
                dx=x-getWidth()/2f-(lastX-getWidth()/2f-dx)*zoom/before;
                dy=y-getHeight()/2f-(lastY-getHeight()/2f-dy)*zoom/before;
                float mx=Math.max(0,(original.getWidth()*scale()-getWidth())/2);
                float my=Math.max(0,(original.getHeight()*scale()-getHeight())/2);
                dx=Math.max(-mx,Math.min(mx,dx));
                dy=Math.max(-my,Math.min(my,dy));
            }
            lastX=x;
            lastY=y;
            lastSpan=span;
            moving=true;
            invalidate();
        } else if (!moving) {
            mark(e.getX(),e.getY());
            if (action==MotionEvent.ACTION_UP && used>0) {
                float[] stroke=Arrays.copyOf(points,used);
                used=0;
                invalidate();
                commit.stroke(tool,stroke,size*dp/scale());
            }
        }
        return true;
    }
}
