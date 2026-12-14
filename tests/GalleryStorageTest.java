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
        groups.remove("Shoot 1",List.of("two"));
        if (groups.filter("Shoot 1",all).length != 1 || groups.filter("Shoot 3",all).length != 2 ||
            groups.filter("Empty",all).length != 0 || groups.filter("missing",all).length != 0)
            throw new AssertionError();
        groups.delete("Shoot 1");
        if (groups.filter(null,all).length != 3) throw new AssertionError();
        groups.forget("two");
        if (!Arrays.equals(groups.filter("Shoot 3",all),new File[]{all[2]})) throw new AssertionError();
        System.out.println("Pool membership, encryption and tamper checks passed");
    }
}
