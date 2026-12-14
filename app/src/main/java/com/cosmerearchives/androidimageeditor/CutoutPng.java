package com.cosmerearchives.androidimageeditor;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.zip.*;

/** Stream straight-alpha RGBA scanlines. Never build a second full-size bitmap or PNG buffer. */
final class CutoutPng {
    interface Rows { void read(int y,int[] row) throws IOException; }

    private static void chunk(DataOutputStream out,int type,byte[] data,int n) throws IOException {
        CRC32 crc=new CRC32();
        for (int shift=24;shift>=0;shift-=8) crc.update(type>>>shift);
        crc.update(data,0,n);
        out.writeInt(n);
        out.writeInt(type);
        out.write(data,0,n);
        out.writeInt((int)crc.getValue());
    }

    static void write(OutputStream destination,int width,int height,Rows rows) throws IOException {
        DataOutputStream out=new DataOutputStream(destination);
        out.writeLong(0x89504e470d0a1a0aL);
        byte[] header=ByteBuffer.allocate(13).putInt(width).putInt(height)
                .put((byte)8).put((byte)6).array();
        chunk(out,0x49484452,header,13);
        byte[] data=new byte[65536];
        int[] row=new int[width];
        byte[] scan=new byte[Math.addExact(Math.multiplyExact(width,4),1)];
        scan[0]=1; // PNG Sub filter
        Deflater z=new Deflater(3);
        try {
            for (int y=0;y<height;y++) {
                rows.read(y,row);
                int prev=0,i=1;
                for (int p : row) {
                    scan[i++]=(byte)((p>>>16)-(prev>>>16));
                    scan[i++]=(byte)((p>>>8)-(prev>>>8));
                    scan[i++]=(byte)(p-prev);
                    scan[i++]=(byte)((p>>>24)-(prev>>>24));
                    prev=p;
                }
                z.setInput(scan);
                if (y==height-1) z.finish();
                while (y==height-1 ? !z.finished() : !z.needsInput()) {
                    int n=z.deflate(data);
                    if (n>0) chunk(out,0x49444154,data,n);
                }
            }
        } finally { z.end(); }
        chunk(out,0x49454e44,data,0);
    }
}
