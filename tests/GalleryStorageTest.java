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

    private static void poolPicker() throws Exception {
        File publicPhoto=new File("public/image_one");
        File other=new File("public/image_two");
        File privatePhoto=new File("private/still-one.photo");
        File[] shared={publicPhoto,other}, locked={privatePhoto};
        PoolImport.Copy noCopy=file -> { throw new AssertionError("Unexpected copy"); };
        PoolImport pub=new PoolImport(false,shared,locked,new File[]{other});
        if (!Arrays.equals(pub.items(false),new File[]{publicPhoto}) || pub.items(true).length!=0)
            throw new AssertionError("Public picker exposed a private item or existing member");
        if (!pub.memberId(publicPhoto,noCopy).equals(publicPhoto.getName())) throw new AssertionError();
        try {
            pub.memberId(privatePhoto,noCopy);
            throw new AssertionError("Accepted a private item into a public pool");
        } catch (IllegalArgumentException expected) { }

        PoolImport priv=new PoolImport(true,shared,locked,new File[0]);
        if (!Arrays.equals(priv.items(true),locked) || !Arrays.equals(priv.items(false),shared))
            throw new AssertionError("Private picker missing source");
        String encryptedId=priv.memberId(publicPhoto,file -> {
            if (!file.equals(publicPhoto)) throw new AssertionError();
            return "still-copy.photo";
        });
        Pools pools=new Pools();
        List<String> mixed=List.of(priv.memberId(privatePhoto,noCopy),encryptedId);
        if (pools.add("Private",mixed)!=2 || pools.add("Private",mixed)!=0) throw new AssertionError();
        Pools reopened=Pools.decode(pools.encode());
        File[] expected={privatePhoto,new File("private/still-copy.photo")};
        if (!Arrays.equals(reopened.filter("Private",expected),expected) ||
                reopened.filter("Private",shared).length!=0) throw new AssertionError("Wrong gallery IDs");
        System.out.println("Public and private pool picker checks passed");
    }

    private static void organizePools() throws Exception {
        File a=new File("a"),b=new File("b"),c=new File("c"),d=new File("d");
        File[] all={a,b,c,d};
        Pools groups=new Pools();
        groups.add("A",List.of("c","b","a"));
        groups.add("B",List.of("a","b"));
        groups=Pools.decode(groups.encode());
        File[] draft=groups.filter("A",all);
        if (!Arrays.equals(draft,new File[]{a,b,c})) throw new AssertionError("Legacy order changed");
        Pools.move(draft,2,0);
        Pools.move(draft,1,2);
        if (!Arrays.equals(draft,new File[]{c,b,a}) || groups.filter("A",all)[0]!=a)
            throw new AssertionError("Draft moves");
        groups.reorder("A",draft);
        groups=Pools.decode(groups.encode());
        if (!groups.usesOrder("A",null) || groups.usesOrder("B",null) ||
                !Arrays.equals(groups.filter("A",all),draft) || groups.filter("B",all)[0]!=a)
            throw new AssertionError("Pool order isolation");
        PoolImport pub=new PoolImport(false,all,new File[0],groups.filter("B",all));
        if (!Arrays.equals(pub.unpooled(false,groups.assignedIds()),new File[]{d}) ||
                !Arrays.equals(pub.items(false),new File[]{c,d})) throw new AssertionError("All pool exclusion");
        File secret=new File("vault/d");
        Pools privateGroups=new Pools();
        privateGroups.add("A",List.of("d"));
        PoolImport priv=new PoolImport(true,all,new File[]{secret},new File[0]);
        if (priv.unpooled(true,privateGroups.assignedIds()).length!=0 ||
                !Arrays.equals(priv.unpooled(false,groups.assignedIds()),new File[]{d}))
            throw new AssertionError("Source galleries crossed");
        groups.add("A",List.of("b","d"));
        Pools.Cylinder design=new Pools.Cylinder();
        design.sources.addAll(List.of("A","B"));
        groups.cylinders.put("Show",design);
        groups.rename("A","Renamed");
        SecretKey key=KeyGenerator.getInstance("AES").generateKey();
        groups=Pools.decode(VaultCipher.open(key,"pools",VaultCipher.seal(key,"pools",groups.encode())));
        design=groups.cylinders.get("Show");
        if (!groups.usesOrder(null,design) || !Arrays.equals(groups.resolve(design,all),new File[]{c,b,a,d}))
            throw new AssertionError("Encrypted cylinder order");
        groups.remove("Renamed",List.of("c","a"));
        if (groups.assignedIds().contains("c") || !groups.assignedIds().contains("a"))
            throw new AssertionError("Membership after removal");
        groups.delete("Renamed");
        groups.add("Renamed",List.of("a"));
        if (groups.usesOrder("Renamed",null)) throw new AssertionError("Stale order");
        System.out.println("Unpooled filters and custom pool order passed");
    }

    public static void main(String[] args) throws Exception {
        poolPicker();
        organizePools();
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
