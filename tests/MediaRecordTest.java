package com.cosmerearchives.androidimageeditor;

import java.io.*;
import java.util.*;
import javax.crypto.*;

public final class MediaRecordTest {
    public static void main(String[] args) throws Exception {
        SecretKey key = KeyGenerator.getInstance("AES").generateKey();
        Random random = new Random(23);
        for (int length : new int[]{1,131071,131072,131073,2_700_123}) {
            File file = File.createTempFile("original", ".test");
            try {
                byte[] original = new byte[length];
                random.nextBytes(original);
                MediaRecord.write(file,new ByteArrayInputStream(original),key);
                try (MediaRecord record = new MediaRecord(file,key)) {
                    if (record.size()!=length) throw new AssertionError();
                    for (int i=0;i<30;i++) {
                        int pos=random.nextInt(length);
                        byte[] dst=new byte[9000];
                        int n=record.read(pos,dst,0,dst.length);
                        if (n<=0 || !Arrays.equals(original,pos,pos+n,dst,0,n)) throw new AssertionError();
                    }
                    if (!Arrays.equals(original,record.stream().readAllBytes())) throw new AssertionError();
                }
                MediaRecord.encode(file,out -> {
                    out.write(original[0]);
                    out.write(original,1,length-1);
                },key);
                try (MediaRecord record=new MediaRecord(file,key)) {
                    if (!Arrays.equals(original,record.stream().readAllBytes()))
                        throw new AssertionError("Encoded stream changed");
                }
                try (RandomAccessFile out = new RandomAccessFile(file,"rw")) {
                    out.seek(length);
                    int b=out.read();
                    out.seek(length);
                    out.write(b^1);
                }
                try (MediaRecord record = new MediaRecord(file,key)) {
                    record.stream().readAllBytes();
                    throw new AssertionError("Accepted modified media");
                } catch (IOException expected) { }
            } finally { file.delete(); }
        }
        byte[] data = new byte[32];
        random.nextBytes(data);
        for (String pin : List.of("", "1", "1234", "x".repeat(256))) {
            byte[] envelope=GalleryKey.wrap(pin.toCharArray(),data);
            if (!Arrays.equals(data,GalleryKey.unwrap(pin.toCharArray(),envelope))) throw new AssertionError();
        }
        System.out.println("Byte-exact export, seek, tamper, and optional lock checks passed");
    }
}
