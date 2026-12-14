package com.cosmerearchives.androidimageeditor;

import java.io.File;
import java.util.*;

/** Snapshot of the media available when the pool picker opens. */
final class PoolImport {
    private final boolean privatePool;
    private final Set<File> local = new LinkedHashSet<>();
    private final Set<File> toEncrypt = new LinkedHashSet<>();

    PoolImport(boolean privatePool, File[] publicItems, File[] privateItems, File[] members) {
        this.privatePool = privatePool;
        Collections.addAll(local, privatePool ? privateItems : publicItems);
        local.removeAll(Arrays.asList(members));
        if (privatePool) Collections.addAll(toEncrypt,publicItems);
    }

    File[] items(boolean privateSource) {
        if (privateSource && !privatePool) return new File[0];
        return (privateSource == privatePool ? local : toEncrypt).toArray(new File[0]);
    }

    File[] unpooled(boolean privateSource, Set<String> assigned) {
        return Arrays.stream(items(privateSource))
                .filter(file -> !assigned.contains(file.getName())).toArray(File[]::new);
    }

    interface Copy { String encrypt(File entry) throws Exception; }

    String memberId(File file, Copy copy) throws Exception {
        if (local.contains(file)) return file.getName();
        if (privatePool && toEncrypt.contains(file)) return copy.encrypt(file);
        throw new IllegalArgumentException("Item is outside the available galleries");
    }
}
