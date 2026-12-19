package com.cosmerearchives.androidimageeditor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;

final class PrivateStore implements AutoCloseable {
    // Larger panels read authenticated blocks from the full-resolution original.
    private static final int PREVIEW_EDGE=1024;
    private static final String ALIAS = "gallery.private.v1";
    private final File folder;
    private byte[] session;
    // Serialize preview decryption across the grid and the cylinder without blocking lock().
    private final Object decodeLock=new Object();

    enum Mode { CREATE, MIGRATE, UNLOCK, OPEN }

    static Mode mode(Context context) {
        File file = new File(new File(context.getNoBackupFilesDir(), ALIAS), "key");
        if (!file.exists()) return Mode.CREATE;
        if (file.length() == 36) return Mode.OPEN;
        return file.length() == 60 ? Mode.MIGRATE : Mode.UNLOCK;
    }

    static boolean oldLock(Context context) {
        File key=new File(new File(context.getNoBackupFilesDir(),ALIAS),"key");
        try (DataInputStream in=new DataInputStream(new FileInputStream(key))) {
            return in.readInt()!=GalleryKey.PIN_VERSION;
        } catch (IOException unavailable) { return true; }
    }

    private static void validateLock(char[] value) {
        if (value.length!=0 && !GalleryKey.isPin(value)) throw new IllegalArgumentException("Four digits required");
    }

    private PrivateStore(File directory, byte[] key) {
        folder = directory;
        session = key;
    }

    static byte[] unlockLegacy(Context context) throws Exception {
        KeyStore legacy = KeyStore.getInstance("AndroidKeyStore");
        legacy.load(null);
        SecretKey master = (SecretKey) legacy.getKey(ALIAS, null);
        File envelope = new File(new File(context.getNoBackupFilesDir(), ALIAS), "key");
        return VaultCipher.open(master, ALIAS, Files.readAllBytes(envelope.toPath()));
    }

    static synchronized PrivateStore open(Context context, Mode expected, char[] password,
                                          byte[] transferred) throws Exception {
        if (expected != mode(context)) throw new IOException();
        File folder = new File(context.getNoBackupFilesDir(), ALIAS);
        if (!folder.isDirectory() && !folder.mkdir()) throw new IOException();
        File envelope = new File(folder, "key");
        if (expected == Mode.UNLOCK || expected == Mode.OPEN) {
            return new PrivateStore(folder, GalleryKey.unwrap(password, Files.readAllBytes(envelope.toPath())));
        }

        validateLock(password);
        // Rewrap the existing photo key without touching any photo or pool records.
        byte[] key;
        KeyStore legacy = null;
        if (expected == Mode.MIGRATE) {
            legacy = KeyStore.getInstance("AndroidKeyStore");
            legacy.load(null);
            if (transferred == null || transferred.length != 32) throw new GeneralSecurityException();
            key = transferred;
        } else {
            String[] files = folder.list();
            if (files == null) throw new IOException();
            for (String name : files)
                if (!name.endsWith(".tmp")) throw new IOException("Missing gallery key");
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        }
        try {
            byte[] wrapped = GalleryKey.wrap(password, key);
            byte[] verified = GalleryKey.unwrap(password, wrapped);
            try {
                if (!MessageDigest.isEqual(key, verified)) throw new GeneralSecurityException();
            } finally { Arrays.fill(verified, (byte)0); }
            save(envelope, wrapped);
            if (legacy != null) legacy.deleteEntry(ALIAS);
            return new PrivateStore(folder, key.clone());
        } finally { Arrays.fill(key, (byte)0); }
    }

    private synchronized SecretKey key() throws IOException {
        if (session == null) throw new IOException();
        return new SecretKeySpec(session, "AES");
    }

    @Override public synchronized void close() {
        if (session != null) Arrays.fill(session, (byte)0);
        session = null;
    }

    File[] entries() {
        File[] files = folder.listFiles(f -> f.getName().endsWith(".photo") && f.isFile());
        if (files == null) throw new IllegalStateException("Storage unavailable");
        Arrays.sort(files);
        return files;
    }

    private static void save(File target, byte[] encrypted) throws IOException {
        File temp = File.createTempFile("write", ".tmp", target.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(encrypted);
                out.getFD().sync();
            }
            if (!temp.renameTo(target)) throw new IOException();
        } finally { temp.delete(); }
    }

    void changePassword(char[] password) throws Exception {
        validateLock(password);
        byte[] data = key().getEncoded();
        try {
            byte[] wrapped = GalleryKey.wrap(password,data);
            byte[] verified = GalleryKey.unwrap(password,wrapped);
            try {
                if (!MessageDigest.isEqual(data,verified)) throw new GeneralSecurityException();
            } finally { Arrays.fill(verified,(byte)0); }
            synchronized (this) {
                if (session == null) throw new IOException();
                save(new File(folder,"key"),wrapped);
            }
        } finally { Arrays.fill(data,(byte)0); }
    }

    File original(File entry) { return new File(folder,entry.getName()+".original"); }
    VideoSource video(File entry) throws IOException {
        return new VideoSource(new MediaRecord(original(entry),key()));
    }
    InputStream export(File entry) throws IOException {
        return new MediaRecord(original(entry),key()).stream();
    }

    String add(Context context, Uri uri, boolean video) throws Exception {
        return add(video,temp -> {
            try (InputStream in=context.getContentResolver().openInputStream(uri)) {
                if (in==null) throw new IOException();
                return MediaRecord.write(temp,in,key());
            }
        });
    }

    String copyPublic(File entry) throws Exception {
        File source=new File(entry,"video.mp4");
        boolean video=source.isFile();
        if (!video) {
            source=new File(entry,"original");
            if (!source.isFile()) source=new File(entry,"source.png"); // Legacy preview-only import
        }
        File media=source;
        return add(video,temp -> {
            try (InputStream in=new FileInputStream(media)) {
                return MediaRecord.write(temp,in,key());
            }
        });
    }

    File saveCutout(Bitmap bitmap) throws Exception {
        return saveCutout(out -> {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG,100,out)) throw new IOException();
        });
    }

    File saveCutout(MediaRecord.Encoder encoder) throws Exception {
        String name=add(false,temp -> MediaRecord.encode(temp,encoder,key()));
        return new File(folder,name);
    }

    InputStream previewStream(File entry) throws IOException {
        try {
            byte[] bytes=VaultCipher.open(key(),entry.getName(),Files.readAllBytes(entry.toPath()));
            return new ByteArrayInputStream(bytes) {
                @Override public void close() { Arrays.fill(buf,(byte)0); }
            };
        } catch (GeneralSecurityException e) { throw new IOException(e); }
    }

    private interface Writer { byte[] write(File temp) throws Exception; }

    private String add(boolean video,Writer writer) throws Exception {
        File temp=File.createTempFile("media",".tmp",folder);
        try {
            byte[] hash=writer.write(temp);
            Mac digest = Mac.getInstance("HmacSHA256");
            digest.init(new SecretKeySpec(key().getEncoded(),"HmacSHA256"));
            String name = (video ? "clip-" : "still-") + android.util.Base64.encodeToString(
                    digest.doFinal(hash),android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP) + ".photo";
            File entry = new File(folder,name);
            if (entry.exists() && original(entry).isFile()) return name;
            Bitmap image;
            if (video) {
                android.media.MediaMetadataRetriever reader = new android.media.MediaMetadataRetriever();
                try (VideoSource source = new VideoSource(new MediaRecord(temp,key()))) {
                    reader.setDataSource(source);
                    image = reader.getScaledFrameAtTime(0,
                            android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,1280,1280);
                } finally { reader.release(); }
                if (image==null) throw new IOException("No video preview");
            } else {
                image = BatchStore.preview(() -> new MediaRecord(temp,key()).stream(),PREVIEW_EDGE);
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try {
                if (!image.compress(Bitmap.CompressFormat.PNG,100,buffer)) throw new IOException();
            } finally { image.recycle(); }
            byte[] data = buffer.toByteArray();
            try {
                byte[] encrypted = VaultCipher.seal(key(),name,data);
                if (!temp.renameTo(original(entry))) throw new IOException();
                save(entry,encrypted);
            } finally { Arrays.fill(data,(byte)0); }
            return name;
        } finally { temp.delete(); }
    }

    Pools readPools() throws Exception {
        File file = new File(folder, "pools");
        return file.exists() ? Pools.decode(VaultCipher.open(key(), "pools",
                Files.readAllBytes(file.toPath()))) : new Pools();
    }

    void savePools(Pools pools) throws Exception {
        save(new File(folder, "pools"), VaultCipher.seal(key(), "pools", pools.encode()));
    }

    Bitmap decode(File file, int target) throws Exception {
        synchronized (decodeLock) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            // A single GCM preview can require several simultaneous buffers as large as
            // the PNG. For large stills use the independently authenticated original blocks.
            if ((target>PREVIEW_EDGE/2 || file.length()>(4L<<20))
                    && !file.getName().startsWith("clip-") && original(file).isFile()) {
                try {
                    Bitmap image=decodeOriginal(file,target);
                    if (image!=null) return image;
                } catch (InterruptedIOException cancelled) {
                    throw cancelled;
                } catch (IOException unavailable) {
                    // A cached preview may still work if the original is damaged.
                }
            }
            byte[] data = VaultCipher.open(key(), file.getName(), Files.readAllBytes(file.toPath()));
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data,0,data.length,options);
                PhotoLibrary.fitDecode(options,target);
                return BitmapFactory.decodeByteArray(data,0,data.length,options);
            } finally { Arrays.fill(data,(byte)0); }
        }
    }

    private Bitmap decodeOriginal(File file,int target) throws IOException {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        try (InputStream in=export(file)) {
            BitmapFactory.decodeStream(in,null,options);
        }
        if (options.outWidth<=0 || options.outHeight<=0) return null;
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        PhotoLibrary.fitDecode(options,target);
        try (InputStream in=export(file)) {
            return BitmapFactory.decodeStream(in,null,options);
        }
    }

    synchronized void remove(File file) throws IOException {
        if (session == null || !folder.equals(file.getParentFile()) ||
                !file.getName().endsWith(".photo")) throw new IOException();
        if (original(file).exists() && !original(file).delete()) throw new IOException();
        if (!file.delete()) throw new IOException();
    }
}
