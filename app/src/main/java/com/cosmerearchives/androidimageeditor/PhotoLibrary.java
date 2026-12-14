package com.cosmerearchives.androidimageeditor;

import android.app.*;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class PhotoLibrary implements AutoCloseable {
    static final int PICK = 42;
    private final Activity host;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService images = Executors.newFixedThreadPool(2);
    private final LruCache<File, Bitmap> cache = new LruCache<>(24);
    private final FrameLayout body;
    private final TextView title, detail;
    private final LinearLayout actions;
    final LinearLayout footer;
    private final Button add, explore, vr;
    private File[] entries = {};
    private CylinderView cylinder;
    private boolean busy;

    PhotoLibrary(Activity activity, LinearLayout panel) {
        this(activity,panel,null);
    }

    private final PrivateStore vault;
    private final LinearLayout navigation;
    private final Button poolButton, select;
    private final Set<String> selected = new HashSet<>();
    private final Set<Dialog> dialogs = new HashSet<>();
    private Pools pools = new Pools();
    private String pool;
    private boolean selecting, poolError;
    private volatile boolean closed;

    String activePool() { return pool; }

    private void message(String text) {
        if (!closed) Toast.makeText(host, text, Toast.LENGTH_LONG).show();
    }

    void show(Dialog dialog) {
        if (closed) return;
        if (vault != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialogs.add(dialog);
        dialog.setOnDismissListener(d -> dialogs.remove(dialog));
        dialog.show();
    }

    private File index() { return new File(host.getFilesDir(), "public-pools"); }

    private void loadPools() {
        try {
            if (vault != null) pools = vault.readPools();
            else if (index().exists()) pools = Pools.decode(java.nio.file.Files.readAllBytes(index().toPath()));
        } catch (Exception e) {
            poolError = true;
            message("Pools could not be read. Your photos are still available.");
        }
    }

    private void persist() throws Exception {
        if (poolError) throw new java.io.IOException();
        if (vault != null) vault.savePools(pools);
        else {
            android.util.AtomicFile file = new android.util.AtomicFile(index());
            java.io.FileOutputStream out = file.startWrite();
            try {
                out.write(pools.encode());
                file.finishWrite(out);
            } catch (Exception e) {
                file.failWrite(out);
                throw e;
            }
        }
    }

    private void update(Runnable edit) {
        try {
            edit.run();
            persist();
        } catch (Exception e) {
            loadPools();
            pool = null;
            message("Could not save pool changes");
        }
        refresh();
    }

    private void choosePool(boolean assign) {
        List<String> names = new ArrayList<>(pools.names());
        List<String> choices = new ArrayList<>();
        choices.add("+ New pool");
        if (!assign) choices.add("All photos");
        choices.addAll(names);
        if (!assign && pool != null) {
            choices.add("Rename current pool");
            choices.add("Delete current pool");
        }
        show(new AlertDialog.Builder(host).setTitle(assign ? "Add selection to" : "Photo pools")
                .setItems(choices.toArray(new String[0]), (d,i) -> {
                    int slot = i - (assign ? 1 : 2);
                    if (i == 0) namePool(false);
                    else if (slot < 0) { pool = null; refresh(); }
                    else if (slot < names.size()) {
                        String name = names.get(slot);
                        if (assign) update(() -> pools.add(name,selected));
                        else { pool = name; refresh(); }
                    } else if (slot == names.size()) namePool(true);
                    else show(new AlertDialog.Builder(host).setTitle("Delete " + pool + "?")
                            .setMessage("All photos will stay in your gallery.")
                            .setNegativeButton("Cancel",null)
                            .setPositiveButton("Delete",(a,b) -> update(() -> {
                                pools.delete(pool);
                                pool = null;
                            })).create());
                }).create());
    }

    private void namePool(boolean rename) {
        EditText input = new EditText(host);
        input.setSingleLine();
        input.setHint("Photoshoot 1");
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(60)});
        if (rename) input.setText(pool);
        if (vault != null) {
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        show(new AlertDialog.Builder(host).setTitle(rename ? "Rename pool" : "Create pool")
                .setView(input).setNegativeButton("Cancel",null)
                .setPositiveButton("Save",(d,w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty() || name.equalsIgnoreCase("All photos") || pools.names().contains(name)) {
                        message("Choose a unique pool name");
                        return;
                    }
                    update(() -> {
                        if (rename) pools.rename(pool,name);
                        else pools.add(name,selected);
                        pool = name;
                    });
                }).create());
    }

    private void selectionControls(GridView grid) {
        selecting = true;
        select.setText("Cancel");
        poolButton.setEnabled(false);
        detail.setText(selected.size() + " selected");
        Button all = button(selected.size()==entries.length ? "Clear" : "Select all", v -> {
            if (selected.size()==entries.length) selected.clear();
            else for (File entry : entries) selected.add(entry.getName());
            selectionControls(grid);
        });
        Button assign = button("Add to pool", v -> choosePool(true));
        assign.setEnabled(!selected.isEmpty());
        Button remove = button("Remove", v -> {
            List<File> targets = new ArrayList<>();
            for (File item : entries) if (selected.contains(item.getName())) targets.add(item);
            confirmRemoval(targets,null);
        });
        remove.setTextColor(0xffffb4ab);
        remove.setEnabled(!selected.isEmpty());
        controls(all,assign,remove);
        grid.invalidateViews();
    }

    private void confirmRemoval(List<File> targets, Dialog preview) {
        if (busy || targets.isEmpty()) return;
        String count = targets.size()==1 ? "1 item" : targets.size()+" items";
        if (pool == null) {
            confirmGalleryRemoval(targets,preview,count);
            return;
        }
        show(new AlertDialog.Builder(host).setTitle("Remove " + count + "?")
                .setItems(new String[]{"From this pool only", "From gallery and all pools…"}, (d,i) -> {
                    if (i == 1) {
                        confirmGalleryRemoval(targets,preview,count);
                        return;
                    }
                    if (preview != null) preview.dismiss();
                    Set<String> ids = new HashSet<>();
                    for (File item : targets) ids.add(item.getName());
                    update(() -> pools.remove(pool,ids));
                }).setNegativeButton("Cancel",null).create());
    }

    private void confirmGalleryRemoval(List<File> targets, Dialog preview, String count) {
        String gallery = vault == null ? "public" : "private";
        show(new AlertDialog.Builder(host)
                .setTitle("Remove " + count + " from the " + gallery + " gallery?")
                .setMessage("This permanently deletes the app’s copies from this gallery and all its pools. "
                        + "Files outside the app stay untouched. If this is your only copy, save it first.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Remove",(d,w) -> {
                    if (preview != null) preview.dismiss();
                    change(() -> {
                        try {
                            for (File item : targets) {
                                if (closed) break;
                                if (vault == null) BatchStore.remove(host,item);
                                else vault.remove(item);
                                cache.remove(item);
                                pools.forget(item.getName());
                            }
                        } finally {
                            if (!poolError) persist();
                        }
                        host.runOnUiThread(() -> message("Removed " + count));
                    });
                }).create());
    }

    PhotoLibrary(Activity activity, LinearLayout panel, PrivateStore store) {
        host = activity;
        vault = store;
        loadPools();
        if (activity instanceof PrivateActivity owner && owner.pool != null && pools.names().contains(owner.pool)) pool = owner.pool;
        panel.setBackgroundColor(0xff10131b);
        title = label("My gallery", 30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0,-2,1));
        Button privacy = button(vault==null ? "Private" : PrivateStore.mode(host)==PrivateStore.Mode.OPEN ? "Public" : "Lock", v -> {
            if (vault == null && busy) return;
            if (vault == null) host.startActivity(new Intent(host,PrivateActivity.class));
            else host.finish();
        });
        header.addView(privacy);
        panel.addView(header);
        navigation = new LinearLayout(host);
        poolButton = button("All photos",v -> choosePool(false));
        poolButton.setSingleLine();
        poolButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        navigation.addView(poolButton,new LinearLayout.LayoutParams(0,-2,1));
        select = button("Select",v -> {
            if (selecting) refresh();
            else selectionControls((GridView)bodyView());
        });
        navigation.addView(select);
        panel.addView(navigation);
        detail = label("", 14);
        detail.setPadding(0, dp(6), 0, dp(16));
        panel.addView(detail);
        body = new FrameLayout(host);
        panel.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        actions = new LinearLayout(host);
        actions.setPadding(0, dp(12), 0, dp(6));
        panel.addView(actions);
        add = button("+ Media", v -> {
            if (vault == null) pick();
            else show(new AlertDialog.Builder(host).setTitle("Add private copies?")
                    .setMessage("The originals stay where they are. Photos and videos are copied at original quality.")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Choose media",(d,w) -> pick()).create());
        });
        explore = button("Explore", v -> explore());
        vr = button("Quest VR", v -> {
            host.startActivity(new Intent(host, VrActivity.class).putExtra("pool",pool));
            host.finish();
        });
        if (vault != null || !host.getPackageManager().hasSystemFeature("android.hardware.vr.headtracking")
                && !"Oculus".equalsIgnoreCase(android.os.Build.MANUFACTURER)
                && !android.os.Build.MODEL.startsWith("Quest")) {
            vr.setVisibility(View.GONE);
        }
        footer = new LinearLayout(host);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        if (vault != null) {
            footer.addView(button("Gallery lock",v -> ((PrivateActivity)host).changeLock(vault)));
            footer.addView(label(PrivateStore.mode(host)==PrivateStore.Mode.OPEN ?
                    "  No PIN" : "  PIN or password enabled",13));
        }
        panel.addView(footer);
        refresh();
    }

    private void pick() {
        host.startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","video/*"})
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
    }

    private View bodyView() { return body.getChildAt(0); }

    private int dp(int n) { return Math.round(n * host.getResources().getDisplayMetrics().density); }

    TextView label(String text, int size) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(size > 18 ? Color.WHITE : 0xffb8c2d9);
        return view;
    }

    Button button(String text, View.OnClickListener listener) {
        Button button = new Button(host);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(Color.WHITE);
        button.setPadding(dp(4), 0, dp(4), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xff303849);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33ffffff), bg, null));
        button.setOnClickListener(listener);
        return button;
    }

    private void controls(Button... buttons) {
        actions.removeAllViews();
        for (Button b : buttons) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            if (actions.getChildCount() > 0) p.leftMargin = dp(6);
            actions.addView(b,p);
        }
    }

    private void refresh() {
        selecting = false;
        selected.clear();
        navigation.setVisibility(View.VISIBLE);
        poolButton.setEnabled(!poolError);
        poolButton.setText((pool == null ? "Pools · All photos" : pool) + "  ▾");
        entries = pools.filter(pool,vault == null ? BatchStore.importedImages(host) : vault.entries());
        select.setText("Select");
        select.setEnabled(!poolError && entries.length > 0);
        cylinder = null;
        body.removeAllViews();
        footer.setVisibility(View.VISIBLE);
        title.setText(vault == null ? "Public" : "Private");
        detail.setText(entries.length == 0 ? "Your collection is empty" :
                entries.length + " items  ·  Hold to select or remove");
        controls(add, explore, vr);
        explore.setEnabled(entries.length > 0);
        explore.setAlpha(entries.length > 0 ? 1f : .45f);
        add.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5453bc));
        if (entries.length == 0) {
            TextView hint = label(pool != null ? "Add media here or use Select in All photos." :
                    vault == null ? "Choose media or create a pool from All photos." :
                    "Private copies stay separate on this device.\nOriginals remain outside the vault.\nUninstalling or forgetting the gallery password can make copies unrecoverable.", 16);
            hint.setGravity(Gravity.CENTER);
            body.addView(hint);
            return;
        }
        GridView grid = new GridView(host);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(104));
        grid.setHorizontalSpacing(dp(4));
        grid.setVerticalSpacing(dp(4));
        grid.setAdapter(new BaseAdapter() {
            public int getCount() { return entries.length; }
            public File getItem(int i) { return entries[i]; }
            public long getItemId(int i) { return i; }
            public View getView(int i, View old, ViewGroup parent) {
                ImageView tile = old == null ? new ImageView(host) : (ImageView) old;
                tile.setLayoutParams(new AbsListView.LayoutParams(-1, dp(124)));
                tile.setScaleType(ImageView.ScaleType.CENTER_CROP);
                File file = entries[i];
                tile.setTag(file);
                tile.setForeground(isVideo(file) ? host.getDrawable(android.R.drawable.ic_media_play) : null);
                tile.setForegroundGravity(Gravity.CENTER);
                tile.setContentDescription(vault == null ? BatchStore.importedName(file) : (isVideo(file) ? "Private video " : "Private photo ") + (i+1));
                boolean marked = selected.contains(file.getName());
                int border = marked ? dp(5) : 0;
                tile.setPadding(border,border,border,border);
                tile.setBackgroundColor(marked ? 0xffaca5ff : Color.TRANSPARENT);
                tile.setSelected(marked);
                tile.setImageBitmap(cache.get(file));
                if (!closed && cache.get(file) == null) images.execute(() -> {

                    Bitmap thumb = decode(file, 4);
                    if (!closed && thumb != null) cache.put(file, thumb);
                    host.runOnUiThread(() -> {
                        if (!closed && tile.getTag() == file) tile.setImageBitmap(thumb);
                    });
                });
                return tile;
            }
        });
        grid.setOnItemClickListener((p,v,i,id) -> {
            if (busy || closed) return;
            if (!selecting) preview(entries[i]);
            else {
                String name = entries[i].getName();
                if (!selected.add(name)) selected.remove(name);
                selectionControls(grid);
            }
        });
        grid.setOnItemLongClickListener((p,v,i,id) -> {
            if (busy || closed || selecting) return false;
            selected.add(entries[i].getName());
            selectionControls(grid);
            return true;
        });
        body.addView(grid);
    }

    private Bitmap decode(File entry, int sample) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        if (vault != null) {
            try { return vault.decode(entry,opts); }
            catch (Exception e) {
                host.runOnUiThread(() -> message("Private photo could not be opened"));
                return null;
            }
        }
        return BitmapFactory.decodeFile(new File(entry,"source.png").getPath(), opts);
    }

    private void preview(File entry) {
        if (busy) return;
        ImageView photo = new ImageView(host);
        photo.setBackgroundColor(Color.BLACK);
        Dialog dialog = new Dialog(host, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        FrameLayout frame = new FrameLayout(host);
        boolean video = isVideo(entry);
        if (video) {
            FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(-1,-1);
            bounds.bottomMargin = dp(56);
            frame.addView(new ClipPlayer(host,entry,vault),bounds);
        } else frame.addView(photo);
        frame.setFitsSystemWindows(true);
        Button done = button("Close", v -> dialog.dismiss());
        frame.addView(done, new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END));
        photo.setOnClickListener(v -> dialog.dismiss());
        Button remove = button(pool == null ? "Remove from gallery" : "Remove…",
                v -> confirmRemoval(Collections.singletonList(entry),dialog));
        frame.addView(remove, new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL));
        if (original(entry).isFile()) {
            Button save = button("Save original",v -> {
                dialog.dismiss();
                if (vault != null) show(new AlertDialog.Builder(host)
                        .setMessage("Save an unencrypted copy outside the private gallery?")
                        .setNegativeButton("Cancel",null)
                        .setPositiveButton("Save",(d,w) -> chooseDestination(entry)).create());
                else chooseDestination(entry);
            });
            frame.addView(save,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START));
        }
        dialog.setContentView(frame);
        show(dialog);
        if (video) return;
        images.execute(() -> {
            Bitmap image = decode(entry,1);
            host.runOnUiThread(() -> { if (dialog.isShowing()) photo.setImageBitmap(image); });
        });
    }

    static final int SAVE = 43;

    void dismissPreviews() {
        for (Dialog d : new ArrayList<>(dialogs)) d.dismiss();
    }

    private boolean isVideo(File entry) {
        return vault == null ? new File(entry,"video.mp4").isFile() : entry.getName().startsWith("clip-");
    }

    private File original(File entry) {
        if (vault != null) return vault.original(entry);
        return new File(entry,isVideo(entry) ? "video.mp4" : "original");
    }

    private java.io.InputStream openOriginal(File entry) throws java.io.IOException {
        return vault != null ? vault.export(entry) : new java.io.FileInputStream(original(entry));
    }

    private void chooseDestination(File entry) {
        String mime = "application/octet-stream";
        try {
            if (isVideo(entry)) {
                android.media.MediaMetadataRetriever info = new android.media.MediaMetadataRetriever();
                try {
                    if (vault == null) info.setDataSource(original(entry).getPath());
                    else {
                        try (VideoSource source = vault.video(entry)) {
                            info.setDataSource(source);
                            mime = info.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
                        }
                    }
                    if (vault == null) mime = info.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
                } finally { info.release(); }
            } else {
                try (java.io.InputStream in = openOriginal(entry)) {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeStream(in,null,options);
                    mime = options.outMimeType;
                }
            }
        } catch (Exception ignored) { }
        if (mime == null) mime = "application/octet-stream";
        String ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (vault == null) ((MainActivity)host).exporting = entry;
        else ((PrivateActivity)host).exporting = entry;
        host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                .putExtra(Intent.EXTRA_TITLE,"Original" + (ext == null ? "" : "."+ext)), SAVE);
    }

    void saveOriginal(File entry, Uri destination) {
        change(() -> {
            try (java.io.InputStream in = openOriginal(entry);
                 java.io.OutputStream out = host.getContentResolver().openOutputStream(destination,"wt")) {
                if (out == null) throw new java.io.IOException();
                BatchStore.copy(in,out);
            }
            host.runOnUiThread(() -> message("Original saved"));
        });
    }

    void add(Intent data) {
        List<Uri> picked = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i=0; i<data.getClipData().getItemCount(); i++)
                picked.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData()!=null) picked.add(data.getData());
        change(() -> {
            Set<String> ids = new HashSet<>();
            java.util.function.IntConsumer progress = n -> host.runOnUiThread(() -> {
                if (!closed) detail.setText("Adding media  " + n + "%");
            });
            try {
                for (int i=0;i<picked.size() && !closed;i++) {
                    Uri uri = picked.get(i);
                    String mime = host.getContentResolver().getType(uri);
                    boolean video = mime != null && mime.startsWith("video/");
                    if (vault != null) ids.add(vault.add(host,uri,video));
                    else if (video) BatchStore.importVideo(host,uri,new AtomicBoolean(),ids::add);
                    else BatchStore.importImages(host,Collections.singletonList(uri),
                            new AtomicBoolean(),ignored -> {},ids::add);
                    progress.accept((i+1)*100/picked.size());
                }
            } finally {
                if (!closed && pool != null) {
                    pools.add(pool,ids);
                    persist();
                }
            }
        });
    }

    private interface Change { void run() throws Exception; }
    private void change(Change operation) {
        busy = true;
        navigation.setVisibility(View.GONE);
        actions.setVisibility(View.INVISIBLE);
        io.execute(() -> {
            try { operation.run(); }
            catch (Exception e) {
                host.runOnUiThread(() -> message("Could not finish the gallery update. Check All photos."));
            }
            host.runOnUiThread(() -> {
                if (closed || host.isDestroyed()) return;
                busy = false;
                actions.setVisibility(View.VISIBLE);
                refresh();
            });
        });
    }

    private void explore() {
        navigation.setVisibility(View.GONE);
        footer.setVisibility(View.GONE);
        title.setText("Explore");
        detail.setText("Drag to look around  ·  Pinch to zoom  ·  Tap to open");
        body.removeAllViews();
        cylinder = new CylinderView(host, BatchStore.sphereTiles(host, entries), this::preview, this::decode);
        body.addView(cylinder);
        controls(button("Library",v -> refresh()), button("Recenter",v -> cylinder.reset()), vr);
    }

    boolean back() {
        if (cylinder == null && !selecting) {
            if (pool == null || busy) return false;
            pool = null;
        }
        refresh();
        return true;
    }

    public void close() {
        closed = true;
        for (Dialog dialog : new ArrayList<>(dialogs)) dialog.dismiss();
        if (vault != null) vault.close();
        body.removeAllViews();
        cache.evictAll();
        io.shutdownNow();
        images.shutdownNow();
    }
}
