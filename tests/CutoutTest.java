package com.cosmerearchives.androidimageeditor;

import java.io.File;
import java.util.*;

public final class CutoutTest {
    private static void edits() {
        EdgeMatte empty=new EdgeMatte(new int[]{0},new float[]{0},1,1);
        EdgeMatte full=new EdgeMatte(new int[]{0},new float[]{1},1,1);
        CutoutMask mask=new CutoutMask(empty,100,100);
        mask.edits.add(new CutoutMask.Stroke(CutoutMask.Tool.RESTORE,new float[]{10,50,60,50},6));
        mask.edits.add(new CutoutMask.Stroke(CutoutMask.Tool.ERASE,new float[]{30,50},3));
        CutoutMask refined=new CutoutMask(mask);
        refined.edits.add(new CutoutMask.Stroke(CutoutMask.Tool.RECHECK,new float[]{80,50},6,full,65,35,30,30));
        for (int factor : new int[]{1,8,36}) {
            int[] row=new int[100*factor];
            Arrays.fill(row,0x80123456);
            refined.apply(row,50*factor,row.length,new float[row.length]);
            if (row[40*factor]!=0x80123456 || row[30*factor]!=0 || row[80*factor]!=0x80123456 ||
                    row[70*factor]!=0 || row[98*factor]!=0) throw new AssertionError("Correction bounds");
            Arrays.fill(row,0xff112233);
            mask.apply(row,50*factor,row.length,new float[row.length]);
            if (row[80*factor]!=0) throw new AssertionError("Draft modified its parent");
        }
    }

    private static void lossless() throws Exception {
        int w=503,h=371;
        int[] source=new Random(42).ints(w*h).toArray();
        var out=new java.io.ByteArrayOutputStream();
        CutoutPng.write(out,w,h,(y,row) -> System.arraycopy(source,w*y,row,0,w));
        var decoded=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(out.toByteArray()));
        if (decoded.getWidth()!=w || decoded.getHeight()!=h ||
                !Arrays.equals(source,decoded.getRGB(0,0,w,h,null,0,w)))
            throw new AssertionError("PNG pixel mismatch");
    }

    public static void main(String[] args) throws Exception {
        edits();
        lossless();
        EdgeMatte matte=new EdgeMatte(new int[]{0,0},new float[]{0,1},2,1);
        int[] row={0xff123456,0xff123456,0xff123456,0x80123456,0x00123456};
        matte.apply(row,0,1);
        if (row[0]!=0 || row[1]>>>24>=128 || row[2]>>>24!=128 ||
                row[3]>>>24>128 || row[4]!=0) throw new AssertionError("Invalid opacity");
        if ((row[2]&0xffffff)!=0x123456) throw new AssertionError("RGB changed");
        Pools groups=new Pools();
        groups.add("A",List.of("photo"));
        groups.add("B",List.of("photo"));
        groups.add("C",List.of("different"));
        groups.inherit("photo","png");
        groups.inherit("photo","png");
        groups=Pools.decode(groups.encode());
        File[] files={new File("photo"),new File("png")};
        if (groups.filter("A",files).length!=2 || groups.filter("B",files).length!=2 ||
                groups.filter("C",files).length!=0) throw new AssertionError("Pool inheritance");
        groups.forget("png");
        if (groups.filter("A",files).length!=1) throw new AssertionError("Lost original");
        System.out.println("Cutout opacity and pool tests passed");
    }
}
