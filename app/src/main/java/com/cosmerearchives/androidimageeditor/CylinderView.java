package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Perspective projection from inside a ring of inward-facing photo panels. */
final class CylinderView extends View {
    interface Decoder { Bitmap decode(File file, int sample); }
    private final Decoder decoder;
    private final File[] tiles;
    private final int columns, rows, sample;
    private final CylinderLayout layout;
    private final float gap;
    private final GestureDetector drag;
    private final ScaleGestureDetector pinch;
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final Set<File> pending = new HashSet<>();
    private final Set<File> failed = new HashSet<>();
    private final android.util.LruCache<File,Bitmap> cache;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix projection = new Matrix();
    private final float[] src = new float[8], dst = new float[8];
    private final float[] touch = new float[2];
    private final Matrix inverse = new Matrix();
    private double yaw;
    private float zoom = 1, vertical;
    private boolean scaling;

    CylinderView(Context context, File[] files, Consumer<File> open, Decoder decoder) {
        super(context);
        this.decoder = decoder;
        tiles = files;
        int[] settings = BatchStore.layout(context);
        gap = settings[0]/100f;
        layout = new CylinderLayout(files.length, settings[1]);
        columns = layout.columns;
        rows = layout.rows;
        // Bound the decoded working set even for dense galleries.
        int count = Math.min(files.length, Math.max(24, (columns/2+1)*rows));
        int step = 2;
        while ((long)count*(2048/step)*(2048/step)*4 > 24L*1024*1024) step*=2;
        sample = step;
        cache = new android.util.LruCache<>(count);
        setBackgroundColor(0xff080b13);
        drag = new GestureDetector(context,new GestureDetector.SimpleOnGestureListener(){
            @Override public boolean onDown(MotionEvent event) { return true; }
            @Override public boolean onScroll(MotionEvent down,MotionEvent event,float x,float y) {
                if (!scaling) {
                    yaw = (yaw+x/focal())%(2*Math.PI);
                    vertical += y/focal();
                    clampHeight();
                    invalidate();
                }
                return true;
            }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (!scaling) {
                    File hit = render(null,e.getX(),e.getY());
                    if (hit!=null) open.accept(hit);
                }
                return true;
            }
        });
        drag.setIsLongpressEnabled(false);
        pinch = new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScale(ScaleGestureDetector d) {
                zoom = Math.max(.6f,Math.min(4f,zoom*d.getScaleFactor()));
                invalidate();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        reset();
    }

    void reset() {
        yaw = 0;
        zoom = 1;
        vertical = 0;
        invalidate();
    }

    private float focal() { return Math.max(1,Math.min(getWidth(),getHeight())*.88f*zoom); }
    private void clampHeight() {
        float limit = (float)Math.tan(Math.PI/columns)*rows;
        vertical = Math.max(-limit,Math.min(limit,vertical));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked()==MotionEvent.ACTION_DOWN) scaling=false;
        if (e.getPointerCount()>1) scaling=true;
        pinch.onTouchEvent(e);
        drag.onTouchEvent(e);
        return true;
    }

    private void load(File file) {
        if (failed.contains(file) || !pending.add(file)) return;
        loader.execute(() -> {
            Bitmap bitmap = decoder.decode(file,sample);
            post(() -> {
                pending.remove(file);
                if (bitmap==null) failed.add(file);
                else cache.put(file,bitmap);
                invalidate();
            });
        });
    }

    @Override protected void onDraw(Canvas canvas) { render(canvas,0,0); }

    // Drawing and hit testing use the same homography, including after zoom.
    private File render(Canvas canvas,float x,float y) {
        float f=focal(), cx=getWidth()/2f, cy=getHeight()/2f;
        float half=(float)Math.tan(Math.PI/columns);
        for(int col=0;col<columns;col++){
            double angle=layout.angle(col,yaw);
            float sin=(float)Math.sin(angle), cos=(float)Math.cos(angle);
            if(cos<=0 || Math.abs(angle)>Math.atan(cx/f)+Math.PI/columns) continue;
            for(int row=0;row<rows;row++){
                int index=layout.index(row,col);
                if(index<0) continue;
                File file=tiles[index];
                Bitmap image=cache.get(file);
                if(image==null){
                    if(canvas!=null) load(file);
                    continue;
                }
                float w=image.getWidth(), h=image.getHeight();
                float scale=half*(1-2*gap)/Math.max(w,h);
                float center=(2*row+1-rows)*half-vertical;
                for(int i=0;i<8;i+=2){
                    boolean right=i==2||i==4, bottom=i>=4;
                    src[i]=right?w:0;
                    src[i+1]=bottom?h:0;
                    float u=(right?1:-1)*w*scale;
                    float perspective=f/Math.max(.01f,cos-u*sin);
                    dst[i]=cx+(sin+u*cos)*perspective;
                    dst[i+1]=cy+(center+(bottom?1:-1)*h*scale)*perspective;
                }
                if(!projection.setPolyToPoly(src,0,dst,0,4)) continue;
                if(canvas!=null) canvas.drawBitmap(image,projection,paint);
                else if(projection.invert(inverse)){
                    touch[0]=x;
                    touch[1]=y;
                    inverse.mapPoints(touch);
                    if(touch[0]>=0 && touch[0]<w && touch[1]>=0 && touch[1]<h) return file;
                }
            }
        }
        return null;
    }



    @Override protected void onDetachedFromWindow(){
        loader.shutdownNow();
        cache.evictAll();
        super.onDetachedFromWindow();
    }
}
