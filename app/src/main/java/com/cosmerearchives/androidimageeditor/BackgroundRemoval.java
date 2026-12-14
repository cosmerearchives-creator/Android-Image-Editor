package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import java.nio.channels.FileChannel;
import android.graphics.*;
import android.media.FaceDetector;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Worker-thread only. Keep models warm for one selection. */
final class BackgroundRemoval implements AutoCloseable {
    private final Context context;
    private final AtomicBoolean cancelled;
    private SubjectModel general,portrait;

    BackgroundRemoval(Context context,AtomicBoolean cancelled) {
        this.context=context;
        this.cancelled=cancelled;
    }

    private SubjectModel load(boolean people) throws Exception {
        String asset="cutout/"+(people ? "portrait" : "subject")+".onnx";
        // Map the bundled weights directly, avoiding a second model-sized heap allocation.
        try (AssetFileDescriptor fd=context.getAssets().openFd(asset);
             FileInputStream in=new FileInputStream(fd.getFileDescriptor())) {
            return new SubjectModel(in.getChannel().map(FileChannel.MapMode.READ_ONLY,
                    fd.getStartOffset(),fd.getLength()),people);
        }
    }

    private void check() throws InterruptedIOException {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    private static boolean hasFace(Bitmap src) {
        float scale=512f/Math.max(src.getWidth(),src.getHeight());
        int w=Math.max(2,Math.round(src.getWidth()*scale)&~1);
        int h=Math.max(2,Math.round(src.getHeight()*scale));
        Bitmap small=Bitmap.createBitmap(w,h,Bitmap.Config.RGB_565);
        try {
            new Canvas(small).drawBitmap(src,null,new Rect(0,0,w,h),new Paint(Paint.FILTER_BITMAP_FLAG));
            FaceDetector.Face[] faces=new FaceDetector.Face[1];
            return new FaceDetector(w,h,1).findFaces(small,faces)>0 && faces[0].confidence()>=.4f;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        } finally { small.recycle(); }
    }

    private EdgeMatte predict(Bitmap src,boolean people) throws Exception {
        check();
        int edge=Math.max(src.getWidth(),src.getHeight());
        // Spend more of the portrait model's dynamic input budget on fine hair edges.
        int blocks=edge>=640 && Runtime.getRuntime().maxMemory()>=(256L<<20) ? 20 : 16;
        float scale=(float)blocks/edge;
        int w=people ? Math.max(2,Math.round(src.getWidth()*scale))*32 : 320;
        int h=people ? Math.max(2,Math.round(src.getHeight()*scale))*32 : 320;
        int[] pixels=new int[w*h];
        Bitmap small=Bitmap.createScaledBitmap(src,w,h,true);
        small.getPixels(pixels,0,w,0,0,w,h);
        if (small!=src) small.recycle();
        if (people && portrait==null) portrait=load(true);
        if (!people && general==null) general=load(false);
        float[] mask=(people ? portrait : general).predict(pixels,w,h);
        check();
        int fg=0,bg=0;
        for (float a : mask) {
            if (a>.6f) fg++;
            if (a<.4f) bg++;
        }
        if (fg<mask.length/500 || bg<mask.length/500) return null;
        return new EdgeMatte(pixels,mask,w,h);
    }

    static Bitmap workingImage(BatchStore.Source source) throws IOException {
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        try (InputStream in=source.open()) { BitmapFactory.decodeStream(in,null,opts); }
        if (opts.outWidth<=0 || opts.outHeight<=0) throw new IOException();
        PhotoLibrary.fitDecode(opts,1536);
        opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
        try (InputStream in=source.open()) {
            Bitmap image=BitmapFactory.decodeStream(in,null,opts);
            if (image==null) throw new IOException();
            return image;
        }
    }

    static Bitmap preview(Bitmap input,CutoutMask mask,AtomicBoolean stopped) throws IOException {
        int w=input.getWidth(),h=input.getHeight();
        Bitmap result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int[] row=new int[w];
        float[] alpha=new float[w];
        for (int y=0;y<h;y++) {
            if (stopped.get() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            input.getPixels(row,0,w,0,y,w,1);
            mask.apply(row,y,h,alpha);
            result.setPixels(row,0,w,0,y,w,1);
        }
        return result;
    }

    CutoutMask analyze(BatchStore.Source source) throws Exception {
        check();
        Bitmap image=workingImage(source);
        try {
            EdgeMatte matte=hasFace(image) ? predict(image,true) : null;
            if (matte==null) matte=predict(image,false);
            if (matte==null) throw new IOException("No clear subject");
            return new CutoutMask(matte,image.getWidth(),image.getHeight());
        } finally { image.recycle(); }
    }

    CutoutMask.Stroke recheck(Bitmap image,float x,float y,float radius) throws Exception {
        // Surround the marked area with context, but only change pixels inside the circle.
        int pad=Math.max(48,Math.round(radius*2.4f));
        int left=Math.max(0,(int)x-pad),top=Math.max(0,(int)y-pad);
        int w=Math.min(image.getWidth(),(int)x+pad)-left;
        int h=Math.min(image.getHeight(),(int)y+pad)-top;
        Bitmap crop=Bitmap.createBitmap(image,left,top,w,h);
        try {
            EdgeMatte detail=predict(crop,false);
            if (detail==null) return null;
            return new CutoutMask.Stroke(CutoutMask.Tool.RECHECK,new float[]{x,y},radius,
                    detail,left,top,w,h);
        } finally { if (crop!=image) crop.recycle(); }
    }

    File save(BatchStore.Source source,PrivateStore vault,CutoutMask mask) throws Exception {
        check();
        MediaRecord.Encoder encoder=out -> render(source,mask,out);
        return vault==null ? BatchStore.saveCutout(context,encoder) : vault.saveCutout(encoder);
    }

    static class FullSizeException extends IOException {}

    // Normal photos use one read-only bitmap. Large photos use bounded horizontal strips.
    private void render(BatchStore.Source source,CutoutMask mask,OutputStream out) throws IOException {
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        try (InputStream in=source.open()) { BitmapFactory.decodeStream(in,null,opts); }
        int w=opts.outWidth,h=opts.outHeight;
        if (w<=0 || h<=0 || w>131072) throw new FullSizeException();
        opts.inJustDecodeBounds=false;
        opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
        opts.inPremultiplied=false;
        long limit=Math.min(12_000_000L,Runtime.getRuntime().maxMemory()/24);
        try (InputStream in=source.open()) {
            if ((long)w*h<=limit) {
                Bitmap full=BitmapFactory.decodeStream(in,null,opts);
                if (full==null) throw new FullSizeException();
                try { encode(full,null,mask,w,h,out); }
                finally { full.recycle(); }
            } else {
                BitmapRegionDecoder regions;
                try { regions=BitmapRegionDecoder.newInstance(in,false); }
                catch (IOException | RuntimeException e) { throw new FullSizeException(); }
                if (regions==null) throw new FullSizeException();
                try { encode(null,regions,mask,w,h,out); }
                finally { regions.recycle(); }
            }
        }
    }

    private void encode(Bitmap full,BitmapRegionDecoder regions,CutoutMask mask,
                        int w,int h,OutputStream out) throws IOException {
        int lines=Math.max(1,Math.min(1024,2_000_000/w));
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inPreferredConfig=Bitmap.Config.ARGB_8888;
        options.inPremultiplied=false;
        class Scan implements CutoutPng.Rows {
            Bitmap bitmap=full;
            int top;
            boolean visible,changed;
            final float[] alpha=new float[w];

            public void read(int y,int[] row) throws IOException {
                check();
                if (regions!=null && y%lines==0) {
                    if (bitmap!=null) bitmap.recycle();
                    top=y;
                    Rect bounds=new Rect(0,y,w,Math.min(h,y+lines));
                    try { bitmap=regions.decodeRegion(bounds,options); }
                    catch (RuntimeException e) { throw new FullSizeException(); }
                    if (bitmap==null || bitmap.getWidth()!=w || bitmap.getHeight()!=bounds.height())
                        throw new FullSizeException();
                }
                bitmap.getPixels(row,0,w,0,y-top,w,1);
                long before=opacity(row);
                mask.apply(row,y,h,alpha);
                long after=opacity(row);
                visible|=after>0;
                changed|=before>after;
            }
        }
        Scan scan=new Scan();
        try {
            CutoutPng.write(out,w,h,scan);
            check();
            if (!scan.visible || !scan.changed) throw new IOException("Empty or unchanged");
        } finally { if (regions!=null && scan.bitmap!=null) scan.bitmap.recycle(); }
    }

    private static long opacity(int[] pixels) {
        long sum=0;
        for (int p : pixels) sum+=p>>>24;
        return sum;
    }

    @Override public void close() throws Exception {
        try { if (general!=null) general.close(); }
        finally { if (portrait!=null) portrait.close(); }
    }
}
