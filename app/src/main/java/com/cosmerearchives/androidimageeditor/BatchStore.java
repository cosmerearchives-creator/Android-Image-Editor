package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

/** Persistent, independently editable and reusable on-device batch library. */
public final class BatchStore {
    // A fixed-size atlas provides an inherent performance limit without warning dialogs.
    private static final int MAX_MULTIPLIED_TILES=96;
    private static final int SOURCE_MAX=2048;
    private static final int DEPTH_EDGE=1024;
    private static final String PHOTO="source.png",DEPTH="depth.png";
    private static final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    public static int[] layout(Context ctx){
        if (ctx instanceof VrActivity vr && vr.design!=null) return new int[]{vr.design.spacing,vr.design.density};
        android.content.SharedPreferences prefs=ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE);
        return new int[]{prefs.getInt("spacing",2),prefs.getInt("density",3)};
    }
    /** Display copies only; original media files are never duplicated. */
    public static int galleryMultiplier(Context ctx){
        if (ctx instanceof VrActivity vr && vr.design!=null) return vr.design.repeats;
        return Math.max(1,Math.min(8,ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE)
            .getInt("multiplier",1)));
    }
    public static void saveGalleryMultiplier(Context ctx,int multiplier){
        ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE).edit()
            .putInt("multiplier",Math.max(1,Math.min(8,multiplier))).apply();
        sphere(ctx).delete();sphereDepth(ctx).delete();
    }
    /** Stable shuffle keeps the image atlas aligned with its depth atlas. */
    static File[] sphereTiles(Context ctx,File[] originals){
        return sphereTiles(originals,galleryMultiplier(ctx),ctx instanceof VrActivity vr && vr.usesPoolOrder());
    }
    static File[] sphereTiles(File[] originals,int repeats,boolean keepOrder){
        if(originals.length==0)return originals;
        int desired=Math.min(MAX_MULTIPLIED_TILES,originals.length*repeats);
        desired=Math.max(originals.length,desired);
        java.util.ArrayList<File> tiles=new java.util.ArrayList<>(desired);
        tiles.addAll(Arrays.asList(originals));
        for(int i=originals.length;i<desired;i++)tiles.add(originals[i%originals.length]);
        if(keepOrder)return tiles.toArray(new File[0]);
        long seed=0x426A3F1AL;
        for(File item:originals)seed=seed*31L+item.getName().hashCode();
        java.util.Collections.shuffle(tiles,new java.util.Random(seed));
        return tiles.toArray(new File[0]);
    }
    /** 0 disables motion; other values are seconds between fly-through starts. */
    public static int flyInterval(Context ctx){
        if (ctx instanceof VrActivity vr && vr.design!=null) return vr.design.interval;
        int value=ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE)
            .getInt("flyInterval",24);
        return value==0?0:Math.max(12,Math.min(120,value));
    }
    public static int flyOpacityPercent(Context ctx){
        if (ctx instanceof VrActivity vr && vr.design!=null) return vr.design.opacity;
        return Math.max(10,Math.min(100,ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE)
            .getInt("flyOpacityPercent",100)));
    }
    public static void saveFlyInterval(Context ctx,int seconds){
        if ((flyInterval(ctx)==0)!=(seconds==0)) {
            sphere(ctx).delete();
            sphereDepth(ctx).delete();
        }
        ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE).edit()
            .putInt("flyInterval",seconds==0?0:Math.max(12,Math.min(120,seconds))).apply();
    }
    public static void saveFlyOpacityPercent(Context ctx,int percent){
        ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE).edit()
            .putInt("flyOpacityPercent",Math.max(10,Math.min(100,percent))).apply();
    }
    public static int radiusCm(Context ctx){
        if (ctx instanceof VrActivity vr && vr.design!=null) return vr.design.radius;
        return ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE)
            .getInt("radiusCm",300);
    }
    public static void saveRadiusCm(Context ctx,int cm){
        ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE).edit()
            .putInt("radiusCm",Math.max(250,Math.min(500,cm))).apply();
    }
    public static int savedRadiusCm(Context ctx,int index){
        try{
            File folder=savedAt(ctx,index);
            File radius=new File(folder,"radius.txt");
            if(radius.isFile()){
                String value=new String(java.nio.file.Files.readAllBytes(radius.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
                return Math.max(250,Math.min(500,Integer.parseInt(value)));
            }
        }catch(Exception ignored){}
        return 300; // Older rooms were rendered at a 3.0 m radius.
    }
    public static void saveLayout(Context ctx,int spacing,int density){
        ctx.getSharedPreferences("vr_gallery_layout",Context.MODE_PRIVATE).edit()
            .putInt("spacing",Math.max(0,Math.min(12,spacing)))
            .putInt("density",Math.max(1,Math.min(6,density))).apply();
        sphere(ctx).delete();sphereDepth(ctx).delete();
    }

    private BatchStore(){}

    private static File root(Context context){
        File out=new File(context.getFilesDir(),"vr_batch");
        if(!out.isDirectory()&&!out.mkdirs())throw new IllegalStateException("Batch storage unavailable");
        return out;
    }
    private static File cache(Context ctx,String name){
        if (ctx instanceof VrActivity vr && vr.inPool()) return new File(ctx.getCacheDir(),"pool_"+name);
        return new File(root(ctx),name);
    }
    public static File wall(Context ctx){return cache(ctx,"wall.png");}
    public static File wallDepth(Context ctx){return cache(ctx,"wall_depth.png");}
    public static File sphere(Context ctx){cache(ctx,"cylinder_v5.png").delete();return cache(ctx,"cylinder_v6.png");}
    public static File sphereDepth(Context ctx){cache(ctx,"cylinder_depth_v5.png").delete();return cache(ctx,"cylinder_depth_v6.png");}
    private static File[] entries(Context ctx){
        File[] items=root(ctx).listFiles(f->f.isDirectory()&&new File(f,PHOTO).isFile());
        if(items==null)return new File[0];
        Arrays.sort(items,Comparator.comparing(File::getName));
        return ctx instanceof VrActivity vr ? vr.filterPool(items) : items;
    }
    private static final String DISPLAY_NAME="import_name.txt";
    private static final String SOURCE_URI="import_uri.txt";
    public static String documentKey(Uri uri){
        // The same image can be returned as /document/ID or /tree/.../document/ID.
        // Normalize both so previously selected images retain their badge.
        try{
            String id=android.provider.DocumentsContract.getDocumentId(uri);
            if(id!=null)return uri.getAuthority()+":"+id;
        }catch(Exception ignored){}
        return uri.toString();
    }
    public static java.util.Set<String> importedUris(Context ctx){
        java.util.HashSet<String> ids=new java.util.HashSet<>();
        for(File entry:entries(ctx)){
            File record=new File(entry,SOURCE_URI);
            if(!record.isFile())continue;
            try(InputStream in=new FileInputStream(record)){
                byte[] data=new byte[(int)Math.min(4096,record.length())];
                int read=in.read(data);
                if(read>0){
                    String all=new String(data,0,read,
                        java.nio.charset.StandardCharsets.UTF_8);
                    for(String line:all.split("\\n"))if(!line.isEmpty())ids.add(line.trim());
                }
            }catch(IOException ignored){}
        }
        return ids;
    }
    private static void saveSourceUri(Uri source,File entry){
        File record=new File(entry,SOURCE_URI);
        String value=documentKey(source);
        try{
            String existing="";
            if(record.isFile()){
                try(InputStream in=new FileInputStream(record)){
                    byte[] bytes=new byte[(int)Math.min(4096,record.length())];
                    int count=in.read(bytes);
                    if(count>0)existing=new String(bytes,0,count,
                        java.nio.charset.StandardCharsets.UTF_8);
                }
            }
            for(String line:existing.split("\\n"))if(value.equals(line.trim()))return;
            try(FileOutputStream out=new FileOutputStream(record,true)){
                if(!existing.isEmpty()&&existing.charAt(existing.length()-1)!=10)out.write('\n');
                out.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.write('\n');
            }
        }catch(IOException ignored){}
    }
    public static File[] importedImages(Context ctx){return entries(ctx);}
    public static String importedName(File entry){
        File info=new File(entry,DISPLAY_NAME);
        if(info.isFile()){
            try{
                byte[] data=new byte[(int)Math.min(256,info.length())];
                try(FileInputStream in=new FileInputStream(info)){
                    int n=in.read(data);
                    if(n>0)return new String(data,0,n,java.nio.charset.StandardCharsets.UTF_8);
                }
            }catch(IOException ignored){}
        }
        return "Previously imported image";
    }
    private static void writeImportedName(Context ctx,Uri source,File entry){
        String name=null;
        try(android.database.Cursor cursor=ctx.getContentResolver().query(
                source,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                null,null,null)){
            if(cursor!=null&&cursor.moveToFirst())name=cursor.getString(0);
        }catch(RuntimeException ignored){}
        if(name==null||name.trim().isEmpty())name="Imported image";
        name=name.replace('\n',' ').replace('\r',' ');
        if(name.length()>110)name=name.substring(0,110);
        try(FileOutputStream out=new FileOutputStream(new File(entry,DISPLAY_NAME))){
            out.write(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }catch(IOException ignored){}
    }
    public static int count(Context ctx){return entries(ctx).length;}
    private static void cancelled(AtomicBoolean flag)throws IOException{
        if(flag.get()||Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
    }
    private static String hash(File input)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(input)){
            byte[] buf=new byte[65536];int n;
            while((n=in.read(buf))!=-1)d.update(buf,0,n);
        }
        StringBuilder b=new StringBuilder();
        for(byte x:d.digest())b.append(String.format(Locale.ROOT,"%02x",x&255));
        return b.toString();
    }
    private static void savePng(Bitmap bitmap,File destination)throws IOException{
        File temporary=new File(destination.getParentFile(),destination.getName()+".partial");
        try(FileOutputStream out=new FileOutputStream(temporary)){
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
                throw new IOException("Unable to encode image");
            out.getFD().sync();
        }catch(IOException e){temporary.delete();throw e;}
        if(!temporary.renameTo(destination)){
            temporary.delete();throw new IOException("Unable to commit image");
        }
    }
    interface Source { InputStream open() throws IOException; }

    // Limit only the in-memory preview, never the stored original.
    static Bitmap preview(Source source) throws IOException {
        return preview(source,SOURCE_MAX);
    }

    static Bitmap preview(Source source,int maxEdge) throws IOException {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        try (InputStream in=source.open()) { BitmapFactory.decodeStream(in,null,opts); }
        if (opts.outWidth<=0 || opts.outHeight<=0) throw new IOException("Invalid image");
        opts.inJustDecodeBounds=false;
        opts.inSampleSize=1;
        while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>maxEdge)
            opts.inSampleSize*=2;
        try (InputStream in=source.open()) {
            Bitmap result=BitmapFactory.decodeStream(in,null,opts);
            if (result==null) throw new IOException("Unsupported image");
            return result;
        }
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] bytes=new byte[65536];
        int n;
        while ((n=in.read(bytes))!=-1) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            out.write(bytes,0,n);
        }
    }

    static File saveCutout(Context context, MediaRecord.Encoder encoder) throws Exception {
        File raw=File.createTempFile("cutout",".tmp",root(context));
        try {
            try (FileOutputStream out=new FileOutputStream(raw)) {
                encoder.write(out);
                out.getFD().sync();
            }
            File[] result=new File[1];
            commitPhoto(context,raw,id -> result[0]=new File(root(context),id));
            return result[0];
        } finally { raw.delete(); }
    }

    private static File commitPhoto(Context ctx, File raw, java.util.function.Consumer<String> imported)
            throws Exception {
        File dir=new File(root(ctx),"image_"+hash(raw).substring(0,24));
        File original=new File(dir,"original");
        if (original.isFile() && new File(dir,PHOTO).isFile()) {
            imported.accept(dir.getName());
            return null;
        }
        Bitmap preview=preview(() -> new FileInputStream(raw));
        try {
            if (!dir.isDirectory() && !dir.mkdir()) throw new IOException();
            if (!raw.renameTo(original)) throw new IOException();
            savePng(preview,new File(dir,PHOTO));
        } finally { preview.recycle(); }
        imported.accept(dir.getName());
        wall(ctx).delete();wallDepth(ctx).delete();
        sphere(ctx).delete();sphereDepth(ctx).delete();
        return dir;
    }

    public static int importImages(Context ctx,List<Uri> sources,
                                                 AtomicBoolean flag,IntConsumer progress)
        throws Exception{
        return importImages(ctx, sources, flag, progress, id -> {});
    }
    static int importImages(Context ctx, List<Uri> sources, AtomicBoolean flag,
            IntConsumer progress, java.util.function.Consumer<String> imported) throws Exception {
        int added=0;
        for(int i=0;i<sources.size();++i){
            cancelled(flag);
            Uri uri=sources.get(i);
            File temp=File.createTempFile("original", ".tmp",root(ctx));
            try {
                try (InputStream in=ctx.getContentResolver().openInputStream(uri);
                     FileOutputStream out=new FileOutputStream(temp)) {
                    if (in==null) throw new IOException();
                    copy(in,out);
                    out.getFD().sync();
                }
                File dir=commitPhoto(ctx,temp,imported);
                if (dir!=null) {
                    writeImportedName(ctx,uri,dir);
                    saveSourceUri(uri,dir);
                    added++;
                }
            } finally { temp.delete(); }
            progress.accept((i+1)*100/sources.size());
        }
        // Invalidate gallery atlases only if a genuinely new image arrived.
        if(added>0){
            wall(ctx).delete();wallDepth(ctx).delete();
            sphere(ctx).delete();sphereDepth(ctx).delete();
        }
        return added;
    }
    /**
     * Import standard PNG/JPEG/WebP images inside a ZIP without extracting any
     * archive paths to disk. ZIP names are labels only, preventing zip-slip.
     * Each entry is capped before bitmap decoding; all decoded images enter
     * the same content-addressed batch library as individual imports.
     */
    public static int importZip(Context ctx,Uri archive,AtomicBoolean cancel,
                                IntConsumer progress)throws Exception{
        final long maxCompressedOrExpandedImage=32L*1024*1024;
        final long maxArchiveInput=1024L*1024*1024;
        final int maxEntries=2000;
        int added=0,scanned=0;
        long totalUncompressed=0;
        long[] totalVideoBytes={0};
        try(InputStream raw=ctx.getContentResolver().openInputStream(archive)){
            if(raw==null)throw new IOException("Cannot open ZIP");
            try(java.util.zip.ZipInputStream zip=new java.util.zip.ZipInputStream(
                    new java.io.BufferedInputStream(raw))){
                java.util.zip.ZipEntry entry;
                while((entry=zip.getNextEntry())!=null){
                    cancelled(cancel);
                    if(++scanned>maxEntries)throw new IOException("ZIP has too many entries");
                    if(entry.isDirectory()){zip.closeEntry();continue;}
                    String filename=entry.getName();
                    String lower=filename.toLowerCase(Locale.ROOT);
                    boolean video=lower.endsWith(".mp4")||lower.endsWith(".webm")||
                        lower.endsWith(".mov")||lower.endsWith(".m4v")||lower.endsWith(".3gp");
                    if(!(video||lower.endsWith(".png")||lower.endsWith(".jpg")||
                         lower.endsWith(".jpeg")||lower.endsWith(".webp"))){
                        zip.closeEntry();continue;
                    }
                    if(video){
                        // Stream MP4 directly to a bounded private file, never buffer
                        // a 256 MB movie in the Quest Java heap.
                        added+=importVideoStream(ctx,zip,cancel,
                            cache(ctx,"zip_incoming_video.mp4"),totalVideoBytes,id->{});
                        zip.closeEntry();
                        progress.accept(Math.min(99,scanned*100/maxEntries));
                        continue;
                    }
                    java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                    byte[] chunk=new byte[32768];int n;long thisEntry=0;
                    while((n=zip.read(chunk))!=-1){
                        cancelled(cancel);
                        thisEntry+=n;
                        totalUncompressed+=n;
                        if(thisEntry>(video?VIDEO_MAX_BYTES:maxCompressedOrExpandedImage)||
                           totalUncompressed>maxArchiveInput)
                            throw new IOException("ZIP image or archive is too large");
                        bytes.write(chunk,0,n);
                    }
                    byte[] imageBytes=bytes.toByteArray();
                    android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();
                    opts.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(imageBytes,0,imageBytes.length,opts);
                    if(opts.outWidth<=0||opts.outHeight<=0||
                       (long)opts.outWidth*opts.outHeight>100000000L)
                        throw new IOException("Invalid or oversized ZIP image: "+filename);
                    File rawImage=File.createTempFile("zip-photo",".tmp",root(ctx));
                    try {
                        try (FileOutputStream out=new FileOutputStream(rawImage)) {
                            out.write(imageBytes);
                            out.getFD().sync();
                        }
                        File folder=commitPhoto(ctx,rawImage,id->{});
                        if (folder!=null) {
                            String name=new File(filename).getName();
                            java.nio.file.Files.write(new File(folder,DISPLAY_NAME).toPath(),
                                    name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                            added++;
                        }
                    } finally { rawImage.delete(); }
                    zip.closeEntry();
                    progress.accept(Math.min(99,scanned*100/maxEntries));
                }
            }
        }
        if(added>0){
            wall(ctx).delete();wallDepth(ctx).delete();
            sphere(ctx).delete();sphereDepth(ctx).delete();
        }
        progress.accept(100);
        if(scanned==0)throw new IOException("ZIP is empty");
        return added;
    }
    private static final String VIDEO="video.mp4";
    private static final long VIDEO_MAX_BYTES=256L*1024*1024;
    /** Hardware playable MP4 is copied into app-private library storage. */
    public static int importVideo(Context ctx,Uri uri,AtomicBoolean cancel)throws Exception{
        return importVideo(ctx,uri,cancel,id->{});
    }
    static int importVideo(Context ctx,Uri uri,AtomicBoolean cancel,
                           java.util.function.Consumer<String> imported)throws Exception{
        File temp=cache(ctx,"incoming_video.mp4");
        try(InputStream input=ctx.getContentResolver().openInputStream(uri)){
            if(input==null)throw new IOException("Cannot read video");
            return importVideoStream(ctx,input,cancel,temp,null,imported);
        }
    }
    private static int importVideoStream(Context ctx,InputStream input,
                                         AtomicBoolean cancel,File temp,
                                         long[] archiveVideoBytes,java.util.function.Consumer<String> imported)throws Exception{
        long total=0;
        try{
            try(FileOutputStream out=new FileOutputStream(temp)){
                byte[] buf=new byte[65536];int n;
                while((n=input.read(buf))!=-1){
                    cancelled(cancel);
                    total+=n;
                    if(total>VIDEO_MAX_BYTES)throw new IOException("Video exceeds 256 MB import limit");
                    if(archiveVideoBytes!=null){
                        archiveVideoBytes[0]+=n;
                        if(archiveVideoBytes[0]>1024L*1024*1024)
                            throw new IOException("ZIP contains over 1 GB of video");
                    }
                    out.write(buf,0,n);
                }
                out.getFD().sync();
            }
            android.media.MediaMetadataRetriever retriever=
                new android.media.MediaMetadataRetriever();
            Bitmap frame=null;
            try{
                retriever.setDataSource(temp.getAbsolutePath());
                frame=retriever.getFrameAtTime(0,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            }finally{retriever.release();}
            if(frame==null)throw new IOException("Unable to decode video thumbnail");
            String id=hash(temp);
            File directory=new File(root(ctx),"image_"+id.substring(0,24));
            if(directory.exists()){frame.recycle();imported.accept(directory.getName());return 0;}
            if(!directory.mkdirs()){frame.recycle();throw new IOException("Cannot store video");}
            try{
                Bitmap scaled=frame;
                try{
                    if(frame.getWidth()>SOURCE_MAX||frame.getHeight()>SOURCE_MAX){
                        float ratio=Math.min((float)SOURCE_MAX/frame.getWidth(),
                            (float)SOURCE_MAX/frame.getHeight());
                        scaled=Bitmap.createScaledBitmap(frame,
                            Math.max(1,Math.round(frame.getWidth()*ratio)),
                            Math.max(1,Math.round(frame.getHeight()*ratio)),true);
                    }
                    savePng(scaled,new File(directory,PHOTO));
                }finally{
                    if(scaled!=frame)scaled.recycle();
                    frame.recycle();
                }
                if(!temp.renameTo(new File(directory,VIDEO)))
                    throw new IOException("Cannot commit imported video");
                try(FileOutputStream out=new FileOutputStream(new File(directory,DISPLAY_NAME))){
                    out.write("Imported video".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }catch(Exception failure){
                deleteGalleryEntry(directory);
                throw failure;
            }
            wall(ctx).delete();wallDepth(ctx).delete();
            sphere(ctx).delete();sphereDepth(ctx).delete();
            imported.accept(directory.getName());
            return 1;
        }finally{temp.delete();}
    }
    /** Map all repeated video tiles to up to two unique active video decoders. */
    public static String[] galleryVideoPaths(Context ctx){
        java.util.ArrayList<String> paths=new java.util.ArrayList<>();
        for(File folder:entries(ctx)){
            File video=new File(folder,VIDEO);
            if(video.isFile()&&paths.size()<Math.max(1,Math.min(6,ctx.getSharedPreferences("video_settings",0).getInt("playback_limit",2))))paths.add(video.getAbsolutePath());
        }
        return paths.toArray(new String[0]);
    }
    public static int[] galleryVideoTileSlots(Context ctx){
        File[] tiles=sphereTiles(ctx,entries(ctx));
        String[] paths=galleryVideoPaths(ctx);
        int[] mapping=new int[96];
        for(int i=0;i<Math.min(96,tiles.length);i++){
            String path=new File(tiles[i],VIDEO).getAbsolutePath();
            for(int slot=0;slot<paths.length;slot++){
                if(path.equals(paths[slot])){mapping[i]=slot+1;break;}
            }
        }
        return mapping;
    }
    private static Bitmap decode(File file){
        return file.isFile()?BitmapFactory.decodeFile(file.getAbsolutePath()):null;
    }
    static void drawTiles(Context ctx,File[] items,Canvas canvas,int width,int height,
                                  int cols,int rows,boolean depths,boolean gallerySection,IntConsumer progress){
        // Fly-through and legacy depth maps address fixed atlas cells. Static
        // galleries can pack runs of cutouts outward from the center of each row.
        boolean pack=gallerySection && !depths && flyInterval(ctx)==0;
        float edge=0;
        // The cylindrical gallery needs transparent gaps so its environment is visible.
        // Existing wall exports continue to use their original solid background.
        if(!gallerySection)canvas.drawColor(depths?Color.rgb(96,96,96):Color.rgb(19,17,28));
        int tileW=width/cols,tileH=height/rows;
        for(int step=0;step<items.length;step++){
            int start=step/cols*cols;
            int count=Math.min(cols,items.length-start);
            int middle=start+count/2;
            boolean leftHalf=pack && step<middle;
            int i=leftHalf ? middle-1-(step-start) : step;
            if (step==start || step==middle) edge=(middle-start)*tileW;
            Bitmap image=decode(new File(items[i],depths?DEPTH:PHOTO));
            if(image!=null){
                try{
                    int ix=i%cols,iy=i/cols;
                    int[] settings=gallerySection?layout(ctx):null;
                    float margin=gallerySection?
                        Math.max(1f,Math.min(tileW,tileH)*settings[0]/100f):
                        depths?2:Math.max(4,Math.min(tileW,tileH)/45f);
                    float innerW=tileW-2*margin,innerH=tileH-2*margin;
                    boolean trim=gallerySection && !depths && !new File(items[i],DEPTH).isFile()
                            && !new File(items[i],"video.mp4").isFile();
                    Rect crop=trim ? PanelImage.content(image) : null;
                    int w=crop==null ? image.getWidth() : crop.width();
                    int h=crop==null ? image.getHeight() : crop.height();
                    float scale=Math.min(innerW/w,innerH/h);
                    float drawW=w*scale,drawH=h*scale;
                    float left=ix*tileW+(tileW-drawW)/2.f;
                    if (pack && crop!=null) {
                        if (count==1) edge=(tileW-drawW)/2f-margin;
                        left=leftHalf ? edge-margin-drawW : edge+margin;
                    }
                    edge=leftHalf ? left-margin : left+drawW+margin;
                    float top=iy*tileH+(tileH-drawH)/2.f;
                    canvas.drawBitmap(image,crop,new RectF(left,top,left+drawW,top+drawH),paint);
                }finally{image.recycle();}
            }
            if(progress!=null)progress.accept((step+1)*100/items.length);
        }
    }
    // The live color texture stores only the 4:1 photo band. Its pixel count
    // stays below the old 4096 x 2048 atlas, half of which was transparent.
    private static final int BAND_WIDTH=5760, BAND_HEIGHT=1440;

    private static Bitmap produce(Context ctx,boolean spherical,boolean depths,boolean compact,
                                  IntConsumer progress)throws IOException{
        File[] originals=entries(ctx);
        if(originals.length==0)throw new IOException("Import images first");
        File[] list=spherical?sphereTiles(ctx,originals):originals;
        // Keep the VR wall/sphere atlases bounded even for large libraries.
        int columns=spherical?Math.max(4,(int)Math.ceil(Math.sqrt(list.length*2.0))):
                              Math.max(1,(int)Math.ceil(Math.sqrt(list.length)));
        // Keep small walls small instead of allocating 64 MiB for one image.
        final int side=Math.min(3072,Math.max(1024,columns*512));
        final int width=compact?BAND_WIDTH:spherical?(depths?2048:4096):depths?1024:side;
        final int height=compact?BAND_HEIGHT:spherical?(depths?1024:2048):depths?1024:side;
        Bitmap atlas=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        int rows=(list.length+columns-1)/columns;
        Canvas canvas=new Canvas(atlas);
        if(!spherical){
            drawTiles(ctx,list,canvas,width,height,columns,rows,depths,false,progress);
        }else{
            canvas.drawColor(Color.TRANSPARENT,android.graphics.PorterDuff.Mode.CLEAR);
            int density=layout(ctx)[1];
            int wallColumns=Math.max(1,(int)Math.ceil(Math.sqrt(list.length*density)));
            int wallRows=(list.length+wallColumns-1)/wallColumns;
            if(compact){
                drawTiles(ctx,list,canvas,width,height,wallColumns,wallRows,false,true,progress);
            }else{
                // Depth maps and PNG exports keep their original 2:1 layout.
                canvas.save();
                canvas.translate(0,height/4);
                canvas.clipRect(0,0,width,height/2);
                drawTiles(ctx,list,canvas,width,height/2,wallColumns,wallRows,
                    depths,true,progress);
                canvas.restore();
            }
        }
        return atlas;
    }
    public static void build(Context ctx,boolean spherical,
                                          IntConsumer progress)throws IOException{
        File output=spherical?sphere(ctx):wall(ctx);
        File outputDepth=spherical?sphereDepth(ctx):wallDepth(ctx);
        if(!(ctx instanceof VrActivity vr && vr.inPool()) && output.isFile()&&outputDepth.isFile()){
            BitmapFactory.Options bounds=new BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            if(spherical)BitmapFactory.decodeFile(output.getPath(),bounds);
            if(!spherical || bounds.outWidth==BAND_WIDTH){
                progress.accept(100);
                return;
            }
        }
        Bitmap photo=produce(ctx,spherical,false,spherical,p->
            progress.accept(Math.min(75,p*3/4)));
        try{savePng(photo,output);}finally{photo.recycle();}
        Bitmap depth=produce(ctx,spherical,true,false,p->
            progress.accept(75+Math.min(25,p/4)));
        try{savePng(depth,outputDepth);}finally{depth.recycle();}
        progress.accept(100);
    }
    private static File savedRoot(Context ctx){
        File directory=new File(ctx.getFilesDir(),"vr_saved_cylinders");
        if(!directory.isDirectory()&&!directory.mkdirs())
            throw new IllegalStateException("Cannot create saved cylinder library");
        return directory;
    }
    public static synchronized String saveCylinder(Context ctx,int theme)throws IOException{
        if(!sphere(ctx).isFile()||!sphereDepth(ctx).isFile())
            throw new IOException("Build the cylinder before saving");
        File folder=new File(savedRoot(ctx),
            "room_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS",
                Locale.ROOT).format(new java.util.Date()));
        if(!folder.mkdirs())throw new IOException("Cannot create cylinder");
        try{
            java.nio.file.Files.copy(sphere(ctx).toPath(),
                new File(folder,"wall.png").toPath());
            java.nio.file.Files.copy(sphereDepth(ctx).toPath(),
                new File(folder,"depth.png").toPath());
            try(FileOutputStream stream=new FileOutputStream(new File(folder,"theme.txt"))){
                stream.write(Integer.toString(Math.max(0,Math.min(5,theme)))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                stream.getFD().sync();
            }
            try(FileOutputStream stream=new FileOutputStream(new File(folder,"radius.txt"))){
                stream.write(Integer.toString(radiusCm(ctx))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                stream.getFD().sync();
            }
            return folder.getName();
        }catch(IOException e){
            for(File item:folder.listFiles()==null?new File[0]:folder.listFiles())
                item.delete();
            folder.delete();
            throw e;
        }
    }
    private static File[] savedEntries(Context ctx){
        File[] list=savedRoot(ctx).listFiles(f->f.isDirectory()&&
            new File(f,"wall.png").isFile()&&new File(f,"depth.png").isFile());
        if(list==null)return new File[0];
        Arrays.sort(list,(a,b)->b.getName().compareTo(a.getName()));
        return list;
    }
    private static File savedAt(Context ctx,int index)throws IOException{
        File[] entries=savedEntries(ctx);
        if(index<0||index>=entries.length)throw new IOException("Cylinder no longer exists");
        return entries[index];
    }
    public static String savedCylinderLabel(Context ctx,int index){
        try{
            File entry=savedAt(ctx,index);
            File name=new File(entry,"name.txt");
            if(name.isFile()){
                byte[] bytes=java.nio.file.Files.readAllBytes(name.toPath());
                String custom=new String(bytes,java.nio.charset.StandardCharsets.UTF_8).trim();
                if(!custom.isEmpty())return custom;
            }
            return entry.getName().replace("room_","").replace('_',' ');
        }catch(Exception ignored){return "Saved cylinder";}
    }
    public static synchronized void renameCylinder(Context ctx,int index,String label)
            throws IOException{
        File entry=savedAt(ctx,index);
        String safe=label==null?"":label.trim().replace('\n',' ').replace('\r',' ');
        if(safe.isEmpty()||safe.length()>70)throw new IOException("Name must be 1-70 characters");
        try(FileOutputStream output=new FileOutputStream(new File(entry,"name.txt"))){
            output.write(safe.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            output.getFD().sync();
        }
    }
    public static synchronized void deleteCylinder(Context ctx,int index)throws IOException{
        File entry=savedAt(ctx,index);
        File[] children=entry.listFiles();
        if(children!=null)for(File file:children)
            if(!file.delete())throw new IOException("Couldn't delete saved cylinder file");
        if(!entry.delete())throw new IOException("Couldn't remove saved cylinder");
    }
    public static synchronized String duplicateCylinder(Context ctx,int index)throws IOException{
        File source=savedAt(ctx,index);
        File copy=new File(savedRoot(ctx),"room_"+new java.text.SimpleDateFormat(
            "yyyyMMdd_HHmmss_SSS",Locale.ROOT).format(new java.util.Date()));
        if(!copy.mkdirs())throw new IOException("Couldn't create cylinder copy");
        try{
            File[] items=source.listFiles();
            if(items==null)throw new IOException("Source unavailable");
            for(File file:items)if(file.isFile())
                java.nio.file.Files.copy(file.toPath(),new File(copy,file.getName()).toPath());
            String previous=savedCylinderLabel(ctx,index);
            try(FileOutputStream output=new FileOutputStream(new File(copy,"name.txt"))){
                output.write((previous+" (Copy)").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            return copy.getName();
        }catch(IOException ex){
            File[] files=copy.listFiles();
            if(files!=null)for(File file:files)file.delete();
            copy.delete();
            throw ex;
        }
    }
    public static Bitmap savedThumbnail(Context ctx,int index){
        try{
            File file=new File(savedAt(ctx,index),"wall.png");
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inSampleSize=16;
            options.inPreferredConfig=Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(file.getAbsolutePath(),options);
        }catch(Exception ignored){return null;}
    }
    public static String[] savedCylinderNames(Context ctx){
        File[] list=savedEntries(ctx);
        String[] names=new String[list.length];
        String[] themes={"Museum","Club","Tiki Party","Fantasy Fire",
            "Dungeon","Hanging on Trees"};
        for(int i=0;i<list.length;i++){
            String stamp=list[i].getName().replace("room_","").replace('_',' ');
            names[i]=savedCylinderLabel(ctx,i)+"  -  "+themes[savedCylinderTheme(ctx,i)];
        }
        return names;
    }
    public static int savedCylinderTheme(Context ctx,int index){
        File[] items=savedEntries(ctx);
        if(index<0||index>=items.length)return 0;
        try(InputStream in=new FileInputStream(new File(items[index],"theme.txt"))){
            byte[] data=new byte[8];
            int length=in.read(data);
            if(length>0)return Math.max(0,Math.min(5,Integer.parseInt(
                new String(data,0,length,java.nio.charset.StandardCharsets.UTF_8).trim())));
        }catch(Exception ignored){}
        return 0;
    }
    public static int[] loadSavedPixels(Context ctx,int index,boolean depth){
        File[] items=savedEntries(ctx);
        if(index<0||index>=items.length)return null;
        File file=new File(items[index],depth?"depth.png":"wall.png");
        Bitmap image=decode(file);
        if(image==null)return null;
        try{
            int w=image.getWidth(),h=image.getHeight();
            int[] result=new int[w*h+2];
            result[0]=w;result[1]=h;
            image.getPixels(result,2,w,0,0,w,h);
            return result;
        }finally{image.recycle();}
    }
    public static int[] loadPixels(Context ctx,boolean spherical,boolean depth){
        File file=spherical?(depth?sphereDepth(ctx):sphere(ctx)):
                             (depth?wallDepth(ctx):wall(ctx));
        Bitmap image=decode(file);
        if(image==null)return null;
        try{
            int width=image.getWidth(),height=image.getHeight();
            int[] out=new int[width*height+2];
            out[0]=width;out[1]=height;
            image.getPixels(out,2,width,0,0,width,height);
            return out;
        }finally{image.recycle();}
    }
    static void remove(Context context, File entry) throws IOException {
        if (!Arrays.asList(entries(context)).contains(entry)) throw new IOException("Unknown item");
        deleteGalleryEntry(entry);
        for (File atlas : new File[]{wall(context),sphere(context),wallDepth(context),sphereDepth(context)})
            new File(context.getCacheDir(),"pool_"+atlas.getName()).delete();
        wall(context).delete();
        sphere(context).delete();
        wallDepth(context).delete();
        sphereDepth(context).delete();
    }

    /** Empty the current working gallery without deleting device originals,
     * independent editor projects, exports, or separately saved galleries. */
    public static synchronized void resetGallery(Context ctx)throws IOException{
        File[] imported=entries(ctx);
        for(File folder:imported)deleteGalleryEntry(folder);
        wall(ctx).delete();wallDepth(ctx).delete();
        sphere(ctx).delete();sphereDepth(ctx).delete();
    }
    private static void deleteGalleryEntry(File target)throws IOException{
        File[] children=target.listFiles();
        if(children!=null)for(File child:children){
            if(child.isDirectory())deleteGalleryEntry(child);
            else if(!child.delete())throw new IOException("Couldn't clear gallery item");
        }
        if(!target.delete())throw new IOException("Couldn't clear gallery item folder");
    }
    public static void copyTo(Context ctx,boolean spherical,OutputStream stream,
                              IntConsumer progress)throws IOException{
        File file=spherical?sphere(ctx):wall(ctx);
        if(!file.isFile())throw new IOException("Generate a gallery first");
        if(spherical){
            Bitmap image=produce(ctx,true,false,false,progress);
            try{
                if(!image.compress(Bitmap.CompressFormat.PNG,100,stream))
                    throw new IOException("Could not export gallery");
                stream.flush();
            }finally{image.recycle();}
            return;
        }
        long written=0;
        try(InputStream in=new FileInputStream(file)){
            byte[] buffer=new byte[65536];int n;
            while((n=in.read(buffer))!=-1){
                stream.write(buffer,0,n);
                written+=n;
                progress.accept((int)Math.min(100,100L*written/
                                          Math.max(1L,file.length())));
            }
        }
        stream.flush();
        progress.accept(100);
    }
}
