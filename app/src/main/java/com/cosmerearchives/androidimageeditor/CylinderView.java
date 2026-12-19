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
    private long flyPeriod;
    private final float flyOpacity;
    private static final long FLIGHT_MS=4000;
    private long nextFlight;
    private final List<Flight> flights=new ArrayList<>(4);
    private final long[] launched;
    private int candidate;
    private double best;
    private boolean launching;

    private static final class Flight {
        final int index;
        final long start;
        final double angle;
        final float height,target,halfWidth,halfHeight;
        Flight(int index,long start,double angle,float height,float target,float halfWidth,float halfHeight) {
            this.index=index;
            this.start=start;
            this.angle=angle;
            this.height=height;
            this.target=target;
            this.halfWidth=halfWidth;
            this.halfHeight=halfHeight;
        }
    }
    private boolean scaling;

    CylinderView(Context context, File[] files, Consumer<File> open, Decoder decoder, PrivateStore vault, Pools.Cylinder design, Map<File,Float> panelWidths) {
        super(context);
        this.decoder = decoder;
        tiles = files;
        launched=new long[tiles.length];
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
                    File hit=drawFlights(null,e.getX(),e.getY(),android.os.SystemClock.uptimeMillis());
                    if (hit==null) hit=render(null,e.getX(),e.getY());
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

    void setInterval(int seconds) {
        flyPeriod=Math.max(0,Math.min(120,seconds))*1000L;
        restartFlights();
        invalidate();
    }

    private void restartFlights() {
        flights.clear();
        Arrays.fill(launched,0);
        nextFlight=android.os.SystemClock.uptimeMillis()+Math.min(2000,flyPeriod);
    }

    void reset() {
        yaw = 0;
        zoom = startingZoom;
        restartFlights();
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
        boolean focused=hasWindowFocus() && getWindowVisibility()==VISIBLE;
        if (active!=focused) restartFlights();
        active=focused;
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
        long now=android.os.SystemClock.uptimeMillis();
        while (!flights.isEmpty() && now-flights.get(0).start>=FLIGHT_MS) flights.remove(0);
        launching=active && flyPeriod>0 && now>=nextFlight;
        candidate=-1;
        best=Double.MAX_VALUE;
        render(canvas,0,0);
        prioritize();
        if (!active || flyPeriod==0) return;
        if (launching && candidate>=0) {
            Bitmap image=cache.get(tiles[candidate]);
            int w=image.getWidth(),h=image.getHeight();
            layout.fit(candidate,w,h,vertical,gap,fitted);
            flights.add(new Flight(candidate,now,layout.panelAngle(candidate,0),
                    vertical+fitted[0],vertical,w*fitted[1],h*fitted[1]));
            launched[candidate]=now;
            nextFlight=now+flyPeriod;
        }
        drawFlights(canvas,0,0,now);
        if (!flights.isEmpty()) postInvalidateOnAnimation();
        else if (nextFlight>now) postInvalidateDelayed(nextFlight-now);
        // If no panel is ready, decoding or moving the camera will invalidate.
    }

    // Travel along the cylinder radius toward the viewer's launch-time height.
    // The current camera only affects projection, never the flight trajectory.
    private File drawFlights(Canvas canvas,float x,float y,long now) {
        for (int i=flights.size()-1;i>=0;i--) {
            Flight flight=flights.get(i);
            File file=tiles[flight.index];
            Bitmap image=cache.get(file);
            float t=(now-flight.start)/(float)FLIGHT_MS;
            if (image==null || t>=1) continue;
            float radius=1-t*t*(2-t);
            double angle=flight.angle-yaw;
            float sin=(float)Math.sin(angle),cos=(float)Math.cos(angle);
            float center=flight.target-vertical+(flight.height-flight.target)*radius;
            if (cos<=0 || !project(image,cos,sin,radius,center,flight.halfWidth,flight.halfHeight)) continue;
            if (canvas==null) {
                if (contains(image,x,y)) return file;
            } else {
                paint.setAlpha(Math.round(255*flyOpacity*Math.min(1,Math.min(t*10,(1-t)*5))));
                canvas.drawBitmap(image,projection,paint);
                paint.setAlpha(255);
            }
        }
        return null;
    }

    private boolean project(Bitmap image,float cos,float sin,float radius,float center,float halfW,float halfH) {
        float f=focal(),cx=getWidth()/2f,cy=getHeight()/2f;
        for(int i=0;i<8;i+=2){
            boolean right=i==2||i==4, bottom=i>=4;
            src[i]=right?image.getWidth():0;
            src[i+1]=bottom?image.getHeight():0;
            float u=right?halfW:-halfW;
            float perspective=f/Math.max(.01f,radius*cos-u*sin);
            dst[i]=cx+(radius*sin+u*cos)*perspective;
            dst[i+1]=cy+(center+(bottom?halfH:-halfH))*perspective;
        }
        return projection.setPolyToPoly(src,0,dst,0,4);
    }

    private boolean contains(Bitmap image,float x,float y) {
        if (!projection.invert(inverse)) return false;
        touch[0]=x;
        touch[1]=y;
        inverse.mapPoints(touch);
        return touch[0]>=0 && touch[0]<image.getWidth() && touch[1]>=0 && touch[1]<image.getHeight();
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
            if (!project(image,cos,sin,1,center,w*scale,h*scale)) continue;
            if (canvas==null) {
                if (contains(image,x,y)) return file;
                continue;
            }
            drawPanel(canvas,file,image);
            if (launching && !videos.contains(file)) {
                // Prefer centered, distinct pictures. A partially visible panel
                // is still eligible when zooming in or looking between rows.
                float nearX=Math.min(dst[0],dst[2]),farX=Math.max(dst[0],dst[2]);
                if (nearX>=getWidth() || farX<=0 || Math.min(dst[1],dst[3])>=getHeight()
                        || Math.max(dst[5],dst[7])<=0) continue;
                double score=angle*angle+center*center;
                if (launched[index]>0)
                    score+=Math.max(0,4-(android.os.SystemClock.uptimeMillis()-launched[index])/1000.);
                if (score<best) {
                    candidate=index;
                    best=score;
                }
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
