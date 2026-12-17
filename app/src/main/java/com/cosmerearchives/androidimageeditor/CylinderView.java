package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Perspective projection from inside a ring of inward-facing photo panels. */
final class CylinderView extends android.widget.FrameLayout {
    interface Decoder { Bitmap decode(File file, int target); }
    private final Decoder decoder;
    private final File[] tiles;
    private final int columns, rows;
    private final CylinderLayout layout;
    private final float gap;
    private final float[] fitted=new float[2];
    private final Map<File,Float> widths;
    private final float[] fractions;
    private boolean arrange=true;
    private boolean measuring,hasCutouts;
    private int measureIndex;
    private final GestureDetector drag;
    private final ScaleGestureDetector pinch;
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final Set<File> pending = new HashSet<>();
    private final Set<File> failed = new HashSet<>();
    private final long budget = Math.min(64L<<20,Runtime.getRuntime().maxMemory()/5);
    private final Map<File, Integer> decoded = new HashMap<>();
    private final android.util.LruCache<File,Bitmap> cache =
            new android.util.LruCache<File,Bitmap>((int)budget) {
                @Override protected int sizeOf(File key, Bitmap image) { return image.getAllocationByteCount(); }
                @Override protected void entryRemoved(boolean evicted,File file,Bitmap old,Bitmap replacement) {
                    if (replacement == null) decoded.remove(file);
                }
            };
    private final Set<File> videos = new HashSet<>();
    private final List<CylinderVideo> players = new ArrayList<>();
    private final Map<File,Float> visible = new LinkedHashMap<>();
    private final Map<File,Float> distance = new HashMap<>();
    private final List<File> order = new ArrayList<>();
    private boolean active;


    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix projection = new Matrix();
    private final float[] src = new float[8], dst = new float[8];
    private final float[] touch = new float[2];
    private final Matrix inverse = new Matrix();
    private double yaw;
    private float zoom = 1, vertical;
    private final float startingZoom;
    private final long flyPeriod;
    private final float flyOpacity;
    private long nextFlight, flightStart;
    private File flying;
    private final RectF flightBounds = new RectF();
    private boolean scaling;

    CylinderView(Context context, File[] files, Consumer<File> open, Decoder decoder, PrivateStore vault, Pools.Cylinder design, Map<File,Float> panelWidths) {
        super(context);
        this.decoder = decoder;
        tiles = files;
        widths=panelWidths;
        fractions=new float[tiles.length];
        int[] settings = design==null ? BatchStore.layout(context) :
                new int[]{design.spacing,design.density};
        startingZoom = design==null ? 1f : 300f/design.radius;
        flyPeriod = design==null ? 0 : design.interval*1000L;
        flyOpacity = design==null ? 1f : design.opacity/100f;
        gap = settings[0]/100f;
        layout = new CylinderLayout(files.length, settings[1]);
        columns = layout.columns;
        rows = layout.rows;
        for (File file : tiles) {
            if (vault == null ? new File(file,"video.mp4").isFile() : file.getName().startsWith("clip-"))
                videos.add(file);
        }
        int limit = context.getSharedPreferences("video_settings",0).getInt("playback_limit",2);
        int count = Math.min(videos.size(),Math.max(1,Math.min(6,limit)));
        for (int i=0; i<count; i++) {
            CylinderVideo clip = new CylinderVideo(context,vault);
            players.add(clip);
            addView(clip,new LayoutParams(1024,1024));
        }
        setClipChildren(false);
        setClipToPadding(false);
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
                    File hit = flying!=null && flightBounds.contains(e.getX(),e.getY())
                            ? flying : render(null,e.getX(),e.getY());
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
        zoom = startingZoom;
        flying = null;
        nextFlight = android.os.SystemClock.uptimeMillis()+2000;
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

    private void load(File file,int target) {
        if (loader.isShutdown() || failed.contains(file) || !pending.add(file)) return;
        loader.execute(() -> {
            PanelImage panel=new PanelImage(decoder.decode(file,target));
            Bitmap bitmap=panel.bitmap;
            post(() -> {
                pending.remove(file);
                if (loader.isShutdown()) return;
                if (bitmap == null) failed.add(file);
                else {
                    if (widths.putIfAbsent(file,panel.widthFraction())==null) arrange=true;
                    if (!visible.containsKey(file)) { invalidate(); return; }
                    cache.put(file,bitmap);
                    decoded.put(file,target);
                }
                invalidate();
            });
        });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updatePlayback();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        updatePlayback();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updatePlayback();
    }

    private void updatePlayback() {
        flying=null;
        active = hasWindowFocus() && getWindowVisibility()==VISIBLE;
        if (!active) for (CylinderVideo player : players) player.bind(null);
        invalidate();
    }

    private CylinderVideo playerFor(File file) {
        for (CylinderVideo player : players) if (file.equals(player.file())) return player;
        return null;
    }

    // Fill unknown widths one at a time after visible panels. Never hold a
    // gallery of decoded images in memory just to calculate the layout.
    private void measureNext() {
        if (measuring || loader.isShutdown() || !pending.isEmpty()) return;
        while (measureIndex<tiles.length) {
            File file=tiles[measureIndex++];
            if (widths.containsKey(file) || videos.contains(file)) continue;
            measuring=true;
            loader.execute(() -> {
                PanelImage thumb=new PanelImage(decoder.decode(file,160));
                float fraction=thumb.widthFraction();
                post(() -> {
                    if (loader.isShutdown()) return;
                    measuring=false;
                    if (widths.putIfAbsent(file,fraction)==null && fraction>0) arrange=true;
                    invalidate();
                });
            });
            return;
        }
    }

    private void prioritize() {
        order.clear();
        order.addAll(visible.keySet());
        // D8 can compile comparingDouble(distance::get) into a cast of Float to Double.
        order.sort((left,right) -> Float.compare(distance.get(left),distance.get(right)));
        int targetLimit = PanelQuality.target(Float.MAX_VALUE,order.size(),budget);
        List<File> wanted = new ArrayList<>();
        for (File file : order) {
            int target = Math.min(targetLimit,PanelQuality.target(visible.get(file),1,budget));
            if (pending.size()<3 && decoded.getOrDefault(file,0)!=target) load(file,target);
            if (active && videos.contains(file) && wanted.size()<players.size()) wanted.add(file);
        }
        if (active && hasCutouts) measureNext();
        for (CylinderVideo player : players) if (!wanted.contains(player.file())) player.bind(null);
        for (File file : wanted) {
            if (playerFor(file)!=null) continue;
            for (CylinderVideo player : players) if (player.file()==null) {
                player.bind(file);
                break;
            }
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        visible.clear();
        distance.clear();
        render(canvas,0,0);
        prioritize();
        if (active && flyPeriod>0) drawFlight(canvas);
    }

    private void drawFlight(Canvas canvas) {
        long now=android.os.SystemClock.uptimeMillis();
        if (now>=nextFlight) {
            for (File file : order) {
                if (!videos.contains(file) && cache.get(file)!=null) {
                    flying=file;
                    flightStart=now;
                    break;
                }
            }
            nextFlight=now+flyPeriod;
        }
        float t=(now-flightStart)/3600f;
        Bitmap image=flying==null ? null : cache.get(flying);
        if (image==null || t>=1f) {
            flying=null;
            postInvalidateDelayed(Math.max(1,nextFlight-now));
            return;
        }
        // Approach the viewer along the camera axis, fading before the near plane.
        float scale=Math.min((float)getWidth()/image.getWidth(),(float)getHeight()/image.getHeight())
                * .35f/(1f-.90f*t);
        float w=image.getWidth()*scale, h=image.getHeight()*scale;
        float x=getWidth()/2f, y=getHeight()/2f;
        flightBounds.set(x-w/2,y-h/2,x+w/2,y+h/2);
        paint.setAlpha(Math.round(255*flyOpacity*Math.min(1f,Math.min(t*6,(1-t)*5))));
        canvas.drawBitmap(image,null,flightBounds,paint);
        paint.setAlpha(255);
        postInvalidateOnAnimation();
    }

    private void drawPanel(Canvas canvas,File file,Bitmap image) {
        CylinderVideo player = videos.contains(file) ? playerFor(file) : null;
        if (player!=null && player.getWidth()>0 && player.getHeight()>0) {
            // Drawing the TextureView also initializes its SurfaceTexture.
            canvas.save();
            canvas.concat(projection);
            canvas.scale((float)image.getWidth()/player.getWidth(),(float)image.getHeight()/player.getHeight());

            drawChild(canvas,player,getDrawingTime());
            canvas.restore();
            if (player.showing()) return;
        }
        canvas.drawBitmap(image,projection,paint);
    }

    // Drawing and hit testing use the same homography, including after zoom.
    private File render(Canvas canvas,float x,float y) {
        float f=focal(), cx=getWidth()/2f, cy=getHeight()/2f;
        float half=(float)Math.tan(Math.PI/columns);
        if (arrange) {
            for (int i=0;i<tiles.length;i++) {
                fractions[i]=widths.getOrDefault(tiles[i],0f);
                hasCutouts|=fractions[i]>0;
            }
            layout.arrange(fractions);
            arrange=false;
        }
        double limit=Math.atan(cx/f)+Math.PI/columns;
        for(int index=0;index<tiles.length;index++){
            double angle=layout.panelAngle(index,yaw);
            if(Math.abs(angle)>limit) continue;
            float sin=(float)Math.sin(angle),cos=(float)Math.cos(angle);
            if(cos<=0) continue;
            int row=index/columns;
            File file=tiles[index];
            float center=(2*row+1-rows)*half-vertical;
            float far=cos+half*Math.abs(sin);
            if ((Math.abs(center)-half)*f>cy*far) continue;
            if (canvas!=null) {
                float near=Math.max(.1f,cos-half*Math.abs(sin));
                float pixels=2*half*f/(near*near);
                visible.merge(file,pixels,Math::max);
                distance.merge(file,(float)(angle*angle+center*center),Math::min);
            }
            Bitmap image=cache.get(file);
            if (image==null) continue;
            float w=image.getWidth(), h=image.getHeight();
            layout.fit(index,w,h,vertical,gap,fitted);
            center=fitted[0];
            float scale=fitted[1];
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
            if(canvas!=null) drawPanel(canvas,file,image);
            else if(projection.invert(inverse)){
                touch[0]=x;
                touch[1]=y;
                inverse.mapPoints(touch);
                if(touch[0]>=0 && touch[0]<w && touch[1]>=0 && touch[1]<h) return file;
            }
        }
        return null;
    }

    @Override protected void onDetachedFromWindow(){
        for (CylinderVideo player : players) player.bind(null);
        loader.shutdownNow();
        cache.evictAll();
        super.onDetachedFromWindow();
    }
}
