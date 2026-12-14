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
    private static final String ALIAS = "gallery.private.v1";
    private final File folder;
    private byte[] session;

    enum Mode { CREATE, MIGRATE, UNLOCK }

    static Mode mode(Context context) {
        File file = new File(new File(context.getNoBackupFilesDir(), ALIAS), "key");
        if (!file.exists()) return Mode.CREATE;
        return file.length() == 60 ? Mode.MIGRATE : Mode.UNLOCK;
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
        if (expected == Mode.UNLOCK) {
            return new PrivateStore(folder, GalleryKey.unwrap(password, Files.readAllBytes(envelope.toPath())));
        }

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

    String add(Context context, Uri uri) throws Exception {
        Bitmap image = BatchStore.decodeSelected(context, uri);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, buffer)) throw new IOException();
        } finally { image.recycle(); }

        byte[] data = buffer.toByteArray();
        try {
            Mac digest = Mac.getInstance("HmacSHA256");
            digest.init(new SecretKeySpec(key().getEncoded(),"HmacSHA256"));
            String name = android.util.Base64.encodeToString(digest.doFinal(data),
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP) + ".photo";
            File file = new File(folder, name);
            if (!file.exists()) save(file, VaultCipher.seal(key(), name, data));
            return name;
        }
        finally { Arrays.fill(data, (byte)0); }
    }

    Pools readPools() throws Exception {
        File file = new File(folder, "pools");
        return file.exists() ? Pools.decode(VaultCipher.open(key(), "pools",
                Files.readAllBytes(file.toPath()))) : new Pools();
    }

    void savePools(Pools pools) throws Exception {
        save(new File(folder, "pools"), VaultCipher.seal(key(), "pools", pools.encode()));
    }

    Bitmap decode(File file, BitmapFactory.Options options) throws Exception {
        byte[] data = VaultCipher.open(key(), file.getName(), Files.readAllBytes(file.toPath()));
        try { return BitmapFactory.decodeByteArray(data, 0, data.length, options); }
        finally { Arrays.fill(data, (byte)0); }
    }

    synchronized void remove(File file) throws IOException {
        if (session == null || !folder.equals(file.getParentFile()) ||
                !file.getName().endsWith(".photo") || !file.delete()) throw new IOException();
    }
}
