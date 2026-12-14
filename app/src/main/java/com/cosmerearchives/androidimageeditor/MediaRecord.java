package com.cosmerearchives.androidimageeditor;

import java.io.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.util.*;
import javax.crypto.SecretKey;

/** Seekable authenticated media. A random record ID binds chunks to this file and offset. */
final class MediaRecord implements Closeable {
    private static final int BLOCK = 128 * 1024, TAG_AND_IV = 28, HEADER = 16 + 8 + TAG_AND_IV;
    private final RandomAccessFile file;
    private final String prefix;
    private final long length;
    private SecretKey key;
    private long cached = -1;
    private byte[] clear = new byte[0];

    static byte[] write(File target, InputStream in, SecretKey key) throws Exception {
        byte[] id = new byte[16];
        new SecureRandom().nextBytes(id);
        String prefix = Base64.getEncoder().encodeToString(id) + "/";
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[BLOCK];
        long total = 0;
        try (RandomAccessFile out = new RandomAccessFile(target, "rw")) {
            out.setLength(0);
            out.seek(HEADER);
            while (true) {
                int used = 0;
                while (used < BLOCK) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    int n = in.read(buffer, used, BLOCK-used);
                    if (n < 0) break;
                    used += n;
                }
                if (used == 0) break;
                digest.update(buffer,0,used);
                out.write(VaultCipher.seal(key,prefix+(total/BLOCK),
                        used==BLOCK ? buffer : Arrays.copyOf(buffer,used)));
                total += used;
                if (used < BLOCK) break;
            }
            if (total == 0) throw new EOFException();
            out.seek(0);
            out.write(id);
            out.write(VaultCipher.seal(key,prefix+"length",ByteBuffer.allocate(8).putLong(total).array()));
            out.getFD().sync();
            return digest.digest();
        } finally { Arrays.fill(buffer,(byte)0); }
    }

    MediaRecord(File path, SecretKey key) throws IOException {
        this.key = key;
        file = new RandomAccessFile(path,"r");
        try {
            byte[] id = new byte[16], header = new byte[HEADER-16];
            file.readFully(id);
            file.readFully(header);
            prefix = Base64.getEncoder().encodeToString(id) + "/";
            length = ByteBuffer.wrap(VaultCipher.open(key,prefix+"length",header)).getLong();
            if (length <= 0 || file.length()!=HEADER+length+((length-1)/BLOCK+1)*TAG_AND_IV)
                throw new IOException("Invalid media length");
        } catch (Exception e) {
            file.close();
            throw new IOException(e);
        }
    }

    long size() { return length; }

    synchronized int read(long position, byte[] dst, int off, int size) throws IOException {
        if (key == null || position < 0) throw new IOException();
        if (size == 0) return 0;
        if (position >= length) return -1;
        long block = position/BLOCK;
        if (block != cached) {
            file.seek(HEADER + block*(BLOCK+TAG_AND_IV));
            byte[] bytes = new byte[(int)Math.min(BLOCK,length-block*BLOCK)+TAG_AND_IV];
            file.readFully(bytes);
            try {
                byte[] next = VaultCipher.open(key,prefix+block,bytes);
                Arrays.fill(clear,(byte)0);
                clear = next;
                cached = block;
            } catch (GeneralSecurityException e) { throw new IOException(e); }
        }
        int start = (int)(position%BLOCK);
        int n = Math.min(size,clear.length-start);
        System.arraycopy(clear,start,dst,off,n);
        return n;
    }

    InputStream stream() {
        return new InputStream() {
            long pos;
            @Override public int read(byte[] dst,int off,int size) throws IOException {
                int n = MediaRecord.this.read(pos,dst,off,size);
                if (n>0) pos+=n;
                return n;
            }
            @Override public int read() throws IOException {
                byte[] b = new byte[1];
                return read(b,0,1)<0 ? -1 : b[0]&255;
            }
            @Override public void close() throws IOException { MediaRecord.this.close(); }
        };
    }

    @Override public synchronized void close() throws IOException {
        key = null;
        Arrays.fill(clear,(byte)0);
        file.close();
    }
}
