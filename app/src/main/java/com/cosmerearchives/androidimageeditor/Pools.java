package com.cosmerearchives.androidimageeditor;

import java.io.*;
import java.util.*;

/** File names are stable library IDs. A pool never owns a copy of a photo. */
final class Pools {
    private final Map<String,Set<String>> groups = new LinkedHashMap<>();

    Set<String> names() { return Collections.unmodifiableSet(groups.keySet()); }

    File[] filter(String name, File[] all) {
        if (name == null) return all;
        Set<String> members = groups.getOrDefault(name, Collections.emptySet());
        return Arrays.stream(all).filter(f -> members.contains(f.getName())).toArray(File[]::new);
    }

    void add(String name, Collection<String> ids) {
        groups.computeIfAbsent(name, ignored -> new HashSet<>()).addAll(ids);
    }

    void remove(String name, Collection<String> ids) { groups.get(name).removeAll(ids); }
    void forget(String id) { for (Set<String> group : groups.values()) group.remove(id); }
    void delete(String name) { groups.remove(name); }
    void rename(String from, String to) { groups.put(to, groups.remove(from)); }

    byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(groups.size());
            for (String name : names()) {
                out.writeUTF(name);
                out.writeInt(groups.get(name).size());
                for (String id : groups.get(name)) out.writeUTF(id);
            }
        }
        return bytes.toByteArray();
    }

    static Pools decode(byte[] data) throws IOException {
        Pools pools = new Pools();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int count = in.readInt();
            if (count < 0) throw new IOException();
            for (int n = 0; n < count; n++) {
                String name = in.readUTF();
                int size = in.readInt();
                if (size < 0) throw new IOException();
                Set<String> members = new HashSet<>();
                for (int i = 0; i < size; i++) members.add(in.readUTF());
                pools.groups.put(name, members);
            }
            if (in.read() != -1) throw new IOException();
        }
        return pools;
    }
}
