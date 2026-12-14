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
    boolean reduced;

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
        float scale=16f/Math.max(src.getWidth(),src.getHeight());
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

    File create(BatchStore.Source source,PrivateStore vault) throws Exception {
        check();
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        try (InputStream in=source.open()) { BitmapFactory.decodeStream(in,null,opts); }
        if (opts.outWidth<=0 || opts.outHeight<=0) throw new IOException();
        long limit=Math.min(32_000_000L,Runtime.getRuntime().maxMemory()/12);
        opts.inSampleSize=1;
        while ((long)opts.outWidth*opts.outHeight/opts.inSampleSize/opts.inSampleSize>limit)
            opts.inSampleSize*=2;
        reduced=opts.inSampleSize>1;
        opts.inJustDecodeBounds=false;
        opts.inMutable=true;
        opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
        Bitmap image;
        try (InputStream in=source.open()) { image=BitmapFactory.decodeStream(in,null,opts); }
        if (image==null) throw new IOException();
        try {
            EdgeMatte matte=hasFace(image) ? predict(image,true) : null;
            if (matte==null) matte=predict(image,false);
            if (matte==null) throw new IOException("No clear subject");
            int w=image.getWidth(),h=image.getHeight();
            int[] row=new int[w];
            image.setHasAlpha(true);
            boolean visible=false,changed=false;
            for (int y=0;y<h;y++) {
                check();
                image.getPixels(row,0,w,0,y,w,1);
                long before=opacity(row);
                matte.apply(row,y,h);
                long after=opacity(row);
                visible|=after>0;
                changed|=before>after;
                image.setPixels(row,0,w,0,y,w,1);
            }
            check();
            if (!visible || !changed) throw new IOException("Empty or unchanged");
            return vault==null ? BatchStore.saveCutout(context,image) : vault.saveCutout(image);
        } finally { image.recycle(); }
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
