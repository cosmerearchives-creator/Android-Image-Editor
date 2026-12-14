package com.cosmerearchives.androidimageeditor;

import java.io.File;
import java.util.*;

public final class CutoutTest {
    public static void main(String[] args) throws Exception {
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
