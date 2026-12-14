package com.cosmerearchives.androidimageeditor;

import java.io.*;
import java.util.*;

/** File names are stable library IDs. A pool never owns a copy of a photo. */
final class Pools {
    private final Map<String,Set<String>> groups = new LinkedHashMap<>();

    private final Set<String> ordered = new LinkedHashSet<>();

    Set<String> assignedIds() {
        Set<String> ids=new HashSet<>();
        for (Set<String> group : groups.values()) ids.addAll(group);
        return ids;
    }

    static void move(File[] items,int from,int to) {
        List<File> range=Arrays.asList(items).subList(Math.min(from,to),Math.max(from,to)+1);
        Collections.rotate(range,Integer.compare(from,to));
    }

    void reorder(String name,File[] files) {
        Set<String> members=groups.get(name);
        Set<String> next=new LinkedHashSet<>();
        for (File file : files) {
            String id=file.getName();
            if (!members.contains(id) || !next.add(id)) throw new IllegalArgumentException("Invalid pool order");
        }
        next.addAll(members); // Retain temporarily missing media.
        groups.put(name,next);
        ordered.add(name);
    }

    // A named cylinder references live pools. An empty source list after deletion
    // must never silently change the cylinder to include the whole gallery.
    static final class Cylinder {
        boolean all;
        final Set<String> sources = new LinkedHashSet<>();
        int spacing=2, density=3, repeats=1, radius=300, interval=0, opacity=100;

        Cylinder copy() {
            Cylinder c=new Cylinder();
            c.all=all;
            c.sources.addAll(sources);
            c.spacing=spacing;
            c.density=density;
            c.repeats=repeats;
            c.radius=radius;
            c.interval=interval;
            c.opacity=opacity;
            return c;
        }
    }

    final Map<String,Cylinder> cylinders = new LinkedHashMap<>();

    boolean usesOrder(String pool,Cylinder design) {
        if (design==null) return ordered.contains(pool);
        return !design.all && !Collections.disjoint(ordered,design.sources);
    }

    File[] resolve(Cylinder cylinder, File[] files) {
        if (cylinder.all) return files;
        return collect(cylinder.sources,files);
    }

    private File[] collect(Set<String> sources,File[] files) {
        Set<String> ids=new LinkedHashSet<>();
        if (Collections.disjoint(ordered,sources)) {
            for (String name : sources) ids.addAll(groups.getOrDefault(name,Collections.emptySet()));
            return Arrays.stream(files).filter(file -> ids.contains(file.getName())).toArray(File[]::new);
        }
        Map<String,File> byId=new HashMap<>();
        for (File file : files) byId.put(file.getName(),file);
        for (String name : sources) {
            Set<String> members=groups.getOrDefault(name,Collections.emptySet());
            if (ordered.contains(name)) ids.addAll(members);
            else for (File file : files) if (members.contains(file.getName())) ids.add(file.getName());
        }
        return ids.stream().map(byId::get).filter(Objects::nonNull).toArray(File[]::new);
    }

    Set<String> names() { return Collections.unmodifiableSet(groups.keySet()); }

    File[] filter(String name, File[] all) {
        if (name == null) return all;
        return collect(Collections.singleton(name),all);
    }

    int add(String name, Collection<String> ids) {
        Set<String> members=groups.computeIfAbsent(name, ignored -> new LinkedHashSet<>());
        int before=members.size();
        members.addAll(ids);
        return members.size()-before;
    }

    void remove(String name, Collection<String> ids) { groups.get(name).removeAll(ids); }
    void inherit(String source,String copy) {
        for (Set<String> members : groups.values()) if (members.contains(source)) members.add(copy);
    }

    void forget(String id) { for (Set<String> group : groups.values()) group.remove(id); }
    void delete(String name) {
        groups.remove(name);
        ordered.remove(name);
        for (Cylinder c : cylinders.values()) c.sources.remove(name);
    }
    void rename(String from, String to) {
        groups.put(to, groups.remove(from));
        if (ordered.remove(from)) ordered.add(to);
        for (Cylinder c : cylinders.values()) {
            if (!c.sources.contains(from)) continue;
            List<String> sources=new ArrayList<>(c.sources);
            Collections.replaceAll(sources,from,to);
            c.sources.clear();
            c.sources.addAll(sources);
        }
    }

    byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(groups.size());
            for (String name : names()) {
                out.writeUTF(name);
                out.writeInt(groups.get(name).size());
                for (String id : groups.get(name)) out.writeUTF(id);
            }
            if (!cylinders.isEmpty() || !ordered.isEmpty()) {
                out.writeInt(0x43594c01);
                out.writeInt(cylinders.size());
                for (Map.Entry<String,Cylinder> entry : cylinders.entrySet()) {
                    Cylinder c=entry.getValue();
                    out.writeUTF(entry.getKey());
                    out.writeBoolean(c.all);
                    out.writeInt(c.sources.size());
                    for (String source : c.sources) out.writeUTF(source);
                    out.writeInt(c.spacing);
                    out.writeInt(c.density);
                    out.writeInt(c.repeats);
                    out.writeInt(c.radius);
                    out.writeInt(c.interval);
                    out.writeInt(c.opacity);
                }
            }
            // Older indexes serialized unordered sets. Trust member order only for marked pools.
            if (!ordered.isEmpty()) {
                out.writeInt(0x4f524401);
                out.writeInt(ordered.size());
                for (String name : ordered) out.writeUTF(name);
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
                Set<String> members = new LinkedHashSet<>();
                for (int i = 0; i < size; i++) members.add(in.readUTF());
                pools.groups.put(name, members);
            }
            if (in.available()==0) return pools; // Pre-studio library.
            if (in.readInt()!=0x43594c01) throw new IOException();
            int total=in.readInt();
            if (total<0) throw new IOException();
            for (int i=0;i<total;i++) {
                String name=in.readUTF();
                Cylinder c=new Cylinder();
                c.all=in.readBoolean();
                int size=in.readInt();
                if (size<0 || size>count) throw new IOException();
                for (int k=0;k<size;k++) c.sources.add(in.readUTF());
                c.spacing=in.readInt();
                c.density=in.readInt();
                c.repeats=in.readInt();
                c.radius=in.readInt();
                c.interval=in.readInt();
                c.opacity=in.readInt();
                if (c.spacing<0 || c.spacing>12 || c.density<1 || c.density>6 ||
                        c.repeats<1 || c.repeats>8 || c.radius<250 || c.radius>500 ||
                        c.interval<0 || c.interval>120 || c.opacity<10 || c.opacity>100 ||
                        !pools.names().containsAll(c.sources)) throw new IOException();
                pools.cylinders.put(name,c);
            }
            if (in.available()>0) {
                if (in.readInt()!=0x4f524401) throw new IOException();
                int orders=in.readInt();
                if (orders<0 || orders>count) throw new IOException();
                for (int i=0;i<orders;i++) {
                    String name=in.readUTF();
                    if (!pools.groups.containsKey(name) || !pools.ordered.add(name)) throw new IOException();
                }
            }
            if (in.read() != -1) throw new IOException();
        }
        return pools;
    }
}
