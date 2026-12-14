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
        return encode(target, out -> {
            byte[] chunk = new byte[BLOCK];
            try {
                int n;
                while ((n=in.read(chunk))!=-1) out.write(chunk,0,n);
            } finally { Arrays.fill(chunk,(byte)0); }
        },key);
    }

    interface Encoder { void write(OutputStream out) throws IOException; }

    // Stream PNG encoder output directly into authenticated blocks.
    static byte[] encode(File target, Encoder encoder, SecretKey key) throws Exception {
        byte[] id = new byte[16];
        new SecureRandom().nextBytes(id);
        String prefix = Base64.getEncoder().encodeToString(id) + "/";
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[BLOCK];

        try (RandomAccessFile out = new RandomAccessFile(target, "rw")) {
            out.setLength(0);
            out.seek(HEADER);
            class Blocks extends OutputStream {
                int used;
                long length;
                @Override public void write(int value) throws IOException {
                    buffer[used++]=(byte)value;
                    if (used==BLOCK) commit();
                }
                @Override public void write(byte[] bytes,int offset,int size) throws IOException {
                    while (size>0) {
                        int n=Math.min(BLOCK-used,size);
                        System.arraycopy(bytes,offset,buffer,used,n);
                        used+=n;
                        offset+=n;
                        size-=n;
                        if (used==BLOCK) commit();
                    }
                }
                void commit() throws IOException {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    if (used==0) return;
                    digest.update(buffer,0,used);
                    byte[] plain=used==BLOCK ? buffer : Arrays.copyOf(buffer,used);
                    try {
                        out.write(VaultCipher.seal(key,prefix+(length/BLOCK),plain));
                    } catch (GeneralSecurityException e) { throw new IOException(e); }
                    finally { if (plain!=buffer) Arrays.fill(plain,(byte)0); }
                    length+=used;
                    used=0;
                }
            }
            Blocks blocks=new Blocks();
            encoder.write(blocks);
            blocks.commit();
            long total=blocks.length;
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
