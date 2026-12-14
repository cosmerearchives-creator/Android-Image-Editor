package com.cosmerearchives.androidimageeditor;

import java.io.File;
import java.util.*;
import javax.crypto.*;

public final class GalleryStorageTest {
    private static void reject(javax.crypto.SecretKey key, String name, byte[] data) throws Exception {
        try {
            VaultCipher.open(key, name, data);
            throw new AssertionError("Invalid record accepted");
        } catch (AEADBadTagException expected) { }
    }

    public static void main(String[] args) throws Exception {
        File[] all = {new File("one"),new File("two"),new File("three")};
        Pools groups = new Pools();
        groups.add("Shoot 1", List.of("one","two","one"));
        groups.add("Shoot 2", List.of("two","three"));
        groups.add("Empty", List.of());
        groups = Pools.decode(groups.encode());
        if (!groups.cylinders.isEmpty()) throw new AssertionError("Legacy pool format");
        Pools.Cylinder design=new Pools.Cylinder();
        design.sources.addAll(List.of("Shoot 1","Shoot 2"));
        design.spacing=7;
        design.radius=425;
        design.repeats=3;
        design.density=5;
        design.interval=36;
        design.opacity=60;
        groups.cylinders.put("Portfolio",design);
        if (!Arrays.equals(groups.resolve(design,all),all)) throw new AssertionError("Overlapping pools");
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();
        byte[] data = groups.encode();
        char[] password = "example gallery passphrase".toCharArray();
        byte[] wrapped = GalleryKey.wrap(password,key.getEncoded());
        if (!Arrays.equals(key.getEncoded(),GalleryKey.unwrap(password,wrapped))) throw new AssertionError();
        try {
            GalleryKey.unwrap("incorrect".toCharArray(),wrapped);
            throw new AssertionError("Wrong password accepted");
        } catch (AEADBadTagException expected) { }
        byte[] sealed = VaultCipher.seal(key,"pools",data);
        if (Arrays.equals(sealed,VaultCipher.seal(key,"pools",data))) throw new AssertionError();
        reject(generator.generateKey(),"pools",sealed);
        reject(key,"other",sealed);
        groups = Pools.decode(VaultCipher.open(key,"pools",sealed));
        sealed[sealed.length-1] ^= 1;
        reject(key,"pools",sealed);
        groups.rename("Shoot 2","Shoot 3");
        design=groups.cylinders.get("Portfolio");
        if (design==null || design.radius!=425 || design.spacing!=7 || design.repeats!=3 ||
                design.interval!=36 || design.opacity!=60 || design.density!=5 ||
                !design.sources.contains("Shoot 3")) throw new AssertionError("Cylinder settings");
        groups.remove("Shoot 1",List.of("two"));
        if (groups.filter("Shoot 1",all).length != 1 || groups.filter("Shoot 3",all).length != 2 ||
            groups.filter("Empty",all).length != 0 || groups.filter("missing",all).length != 0)
            throw new AssertionError();
        groups.delete("Shoot 1");
        if (groups.filter(null,all).length != 3) throw new AssertionError();
        groups.forget("two");
        if (!Arrays.equals(groups.filter("Shoot 3",all),new File[]{all[2]})) throw new AssertionError();
        if (!Arrays.equals(groups.resolve(design,all),new File[]{all[2]}))
            throw new AssertionError("Live changes");
        groups.delete("Shoot 3");
        groups.add("Shoot 3",List.of("one"));
        if (groups.resolve(design,all).length!=0) throw new AssertionError("Deleted pool resurfaced");
        design.all=true;
        if (!Arrays.equals(groups.resolve(design,all),all)) throw new AssertionError("All media");
        System.out.println("Pool, cylinder, encryption and tamper checks passed");
    }
}
