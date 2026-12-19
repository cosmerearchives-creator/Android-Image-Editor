package com.cosmerearchives.androidimageeditor;

import android.app.*;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;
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
    private final Map<File,Float> panelWidths=new ConcurrentHashMap<>();
    private final LruCache<File, PanelImage> cache = new LruCache<File,PanelImage>(16<<20) {
        @Override protected int sizeOf(File file, PanelImage image) { return image.bitmap.getAllocationByteCount(); }
    };
    private final FrameLayout body;
    private final TextView title, detail;
    private final LinearLayout actions;
    final LinearLayout footer;
    private final Button add, explore, vr, reorder;
    private File[] entries = {};
    private CylinderView cylinder;
    private boolean busy;

    PhotoLibrary(Activity activity, LinearLayout panel) {
        this(activity,panel,null);
    }

    private final PrivateStore vault;
    private final LinearLayout navigation;
    private final Button poolButton, select, newPool, studioButton;
    private final Set<String> selected = new LinkedHashSet<>();
    private final Set<Dialog> dialogs = new HashSet<>();
    private Pools pools = new Pools();
    private String pool;
    private boolean selecting, poolError;
    private volatile boolean closed;
    private volatile int gridGeneration;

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
        reorder.setVisibility(View.GONE);
        selecting = true;
        select.setText("Cancel");
        poolButton.setEnabled(false);
        newPool.setVisibility(View.GONE);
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
        List<File> photos=new ArrayList<>();
        for (File entry : entries)
            if (selected.contains(entry.getName()) && !isVideo(entry)) photos.add(entry);
        Button cut=button("Cut out",v -> cutouts(photos));
        cut.setEnabled(!photos.isEmpty());
        cut.setContentDescription("Remove background from "+photos.size()+" photos");
        controls(all,assign,cut,remove);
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
                    Set<String> ids = new LinkedHashSet<>();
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
                                panelWidths.remove(item);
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
        newPool=button("+ Pool",v -> namePool(false));
        navigation.addView(newPool);
        navigation.addView(select);
        panel.addView(navigation);
        detail = label("", 14);
        detail.setPadding(0, dp(6), 0, dp(16));
        LinearLayout summary=new LinearLayout(host);
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.addView(detail,new LinearLayout.LayoutParams(0,-2,1));
        reorder=button("Reorder",v -> new PoolOrder().open());
        summary.addView(reorder);
        panel.addView(summary);
        body = new FrameLayout(host);
        panel.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        actions = new LinearLayout(host);
        actions.setPadding(0, dp(12), 0, dp(6));
        panel.addView(actions);
        add = button("+ Media", v -> {
            if (pool==null) pickDevice();
            else new PoolPicker().open();
        });
        explore = button("Explore", v -> viewCylinder(entries,null,null));
        studioButton=button("Cylinders",v -> cylinders());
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
                    "  No PIN" : "  4-digit PIN enabled",13));
        }
        panel.addView(footer);
        refresh();
    }

    private void row(LinearLayout panel,Button... buttons) {
        LinearLayout line=new LinearLayout(host);
        for (Button button : buttons) {
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(0,-2,1);
            if (line.getChildCount()>0) size.leftMargin=dp(6);
            line.addView(button,size);
        }
        panel.addView(line);
    }

    private final class PoolOrder {
        private final File[] draft=entries.clone();
        private final Dialog dialog=new Dialog(host,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        private final TextView hint=label("",15);
        private int picked=-1, hover=-1;
        private final GridView grid=mediaGrid(draft,vault,
                file -> (picked>=0 && draft[picked]==file) || (hover>=0 && draft[hover]==file));
        private final Button first=button("First",v -> move(0));
        private final Button last=button("Last",v -> move(draft.length-1));
        private final Button save=button("Save",v -> {
            dialog.dismiss();
            update(() -> pools.reorder(pool,draft));
        });

        void open() {
            LinearLayout panel=new LinearLayout(host);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackgroundColor(0xff10131b);
            panel.setFitsSystemWindows(true);
            panel.setPadding(dp(14),dp(18),dp(14),dp(14));
            TextView heading=label("Reorder "+pool,22);
            heading.setSingleLine();
            heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
            panel.addView(heading);
            hint.setPadding(0,dp(12),0,dp(12));
            hint.setMinLines(2);
            panel.addView(hint);
            panel.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
            row(panel,button("Cancel",v -> dialog.dismiss()),first,last,save);
            save.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5453bc));
            grid.setOnItemClickListener((parent,v,i,id) -> {
                if (picked<0) selectItem(i);
                else move(i);
            });
            grid.setOnItemLongClickListener((parent,v,i,id) -> {
                selectItem(i);
                v.startDragAndDrop(android.content.ClipData.newPlainText("Move",""),
                        new View.DragShadowBuilder(v),this,0);
                return true;
            });
            grid.setOnDragListener((v,event) -> {
                if (event.getLocalState()!=this) return false;
                int x=(int)event.getX(),y=(int)event.getY();
                switch (event.getAction()) {
                    case DragEvent.ACTION_DRAG_LOCATION:
                        int target=grid.pointToPosition(x,y);
                        if (target!=hover) {
                            hover=target;
                            grid.invalidateViews();
                        }
                        break;
                    case DragEvent.ACTION_DROP:
                        move(grid.pointToPosition(x,y));
                        break;
                    case DragEvent.ACTION_DRAG_ENDED:
                        selectItem(-1);
                        break;
                }
                return true;
            });
            selectItem(-1);
            dialog.setContentView(panel);
            show(dialog);
        }

        private void selectItem(int position) {
            hover=-1;
            picked=position;
            hint.setText(picked<0 ? "Hold and drag, or tap an item and then its new position."
                    : "Moving item "+(picked+1)+" of "+draft.length+". Tap its new position.");
            first.setEnabled(picked>0);
            last.setEnabled(picked>=0 && picked<draft.length-1);
            save.setEnabled(!Arrays.equals(draft,entries));
            save.setAlpha(save.isEnabled() ? 1f : .5f);
            grid.invalidateViews();
        }

        private void move(int target) {
            if (picked>=0 && target>=0 && picked!=target) {
                Pools.move(draft,picked,target);
                ((BaseAdapter)grid.getAdapter()).notifyDataSetChanged();
                if (target<grid.getFirstVisiblePosition() || target>grid.getLastVisiblePosition())
                    grid.setSelection(target);
            }
            selectItem(-1);
        }
    }

    private final class PoolPicker {
        private final PoolImport available=new PoolImport(vault!=null,BatchStore.importedImages(host),
                vault==null ? new File[0] : vault.entries(),entries);
        private final Set<File> chosen=new LinkedHashSet<>();
        private final Dialog dialog=new Dialog(host,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        private final FrameLayout content=new FrameLayout(host);
        private final TextView info=label("",14);
        private final Switch onlyFree=new Switch(host);
        private final android.content.SharedPreferences settings=host.getSharedPreferences(
                "pool-picker",android.content.Context.MODE_PRIVATE);
        private final String preference=vault==null ? "public-only-unpooled" : "private-only-unpooled";
        private Set<File> free;
        private final Button publicTab=button("Public",v -> browse(false));
        private final Button privateTab=button("Private",v -> browse(true));
        private final Button all=button("Select all",v -> toggleAll());
        private final Button submit=button("Add",v -> submit());
        private final Button device=button("From device",v -> {
            dialog.dismiss();
            pickDevice();
        });
        private File[] visible;
        private GridView grid;

        void open() {
            LinearLayout panel=new LinearLayout(host);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackgroundColor(0xff10131b);
            panel.setFitsSystemWindows(true);
            panel.setPadding(dp(14),dp(18),dp(14),dp(14));
            TextView title=label("Add to "+pool,22);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setPadding(0,0,0,dp(12));
            panel.addView(title);
            if (vault!=null) row(panel,privateTab,publicTab);
            info.setPadding(0,dp(10),0,dp(10));
            panel.addView(info);
            onlyFree.setText("Only unpooled");
            onlyFree.setTextColor(Color.WHITE);
            onlyFree.setMinHeight(dp(48));
            onlyFree.setChecked(settings.getBoolean(preference,false));
            onlyFree.setOnCheckedChangeListener((v,enabled) -> {
                settings.edit().putBoolean(preference,enabled).apply();
                browse(privateTab.isSelected());
            });
            panel.addView(onlyFree);
            panel.addView(content,new LinearLayout.LayoutParams(-1,0,1));
            row(panel,button("Cancel",v -> dialog.dismiss()),all,device,submit);
            dialog.setContentView(panel);
            browse(vault!=null);
            show(dialog);
        }

        private void browse(boolean fromPrivate) {
            visible=available.items(fromPrivate);
            if (onlyFree.isChecked()) {
                if (free==null) free=unpooledItems();
                int previous=chosen.size();
                chosen.retainAll(free);
                if (chosen.size()!=previous) message("Deselected items already in a pool");
                visible=Arrays.stream(visible).filter(free::contains).toArray(File[]::new);
            }
            publicTab.setBackgroundTintList(android.content.res.ColorStateList.valueOf(fromPrivate ? 0xff303849 : 0xff5453bc));
            privateTab.setBackgroundTintList(android.content.res.ColorStateList.valueOf(fromPrivate ? 0xff5453bc : 0xff303849));
            publicTab.setSelected(!fromPrivate);
            privateTab.setSelected(fromPrivate);
            info.setText(vault==null ? "Public gallery · Choose photos and videos" : fromPrivate
                    ? "Choose items from your private gallery."
                    : "Public items will be copied into private storage. Originals stay public.");
            content.removeAllViews();
            grid=mediaGrid(visible,fromPrivate ? vault : null,chosen::contains);
            grid.setOnItemClickListener((parent,v,i,id) -> {
                File file=(File)parent.getItemAtPosition(i);
                if (!chosen.add(file)) chosen.remove(file);
                updateSelection();
            });
            if (visible.length==0) {
                TextView empty=label(onlyFree.isChecked() ? "No unpooled items here. Turn off Only unpooled to see more."
                        : "No more items to add from this gallery.",16);
                empty.setGravity(Gravity.CENTER);
                content.addView(empty);
            } else content.addView(grid);
            updateSelection();
        }

        private Set<File> unpooledItems() {
            Set<File> result=new HashSet<>();
            Collections.addAll(result,available.unpooled(vault!=null,pools.assignedIds()));
            if (vault!=null) {
                try {
                    Pools publicPools=index().exists() ? Pools.decode(new android.util.AtomicFile(index()).readFully()) : new Pools();
                    Collections.addAll(result,available.unpooled(false,publicPools.assignedIds()));
                } catch (java.io.IOException e) {
                    message("Couldn’t check public pools. Turn off Only unpooled to see public items.");
                }
            }
            return result;
        }

        private void toggleAll() {
            List<File> files=Arrays.asList(visible);
            if (chosen.containsAll(files)) chosen.removeAll(files);
            else chosen.addAll(files);
            updateSelection();
        }

        private void updateSelection() {
            all.setEnabled(visible.length>0);
            all.setText(visible.length>0 && chosen.containsAll(Arrays.asList(visible)) ? "Clear" : "Select all");
            device.setVisibility(chosen.isEmpty() ? View.VISIBLE : View.GONE);
            submit.setVisibility(chosen.isEmpty() ? View.GONE : View.VISIBLE);
            submit.setText("Add "+chosen.size());
            submit.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5453bc));
            grid.invalidateViews();
        }

        private void submit() {
            if (closed || busy || chosen.isEmpty()) return;
            dialog.dismiss();
            String destination=pool;
            change(() -> {
                Set<String> ids=new LinkedHashSet<>();
                int done=0;
                try {
                    for (File file : chosen) {
                        if (closed) return;
                        int index=++done;
                        host.runOnUiThread(() -> {
                            if (!closed && busy) detail.setText("Adding "+index+" of "+chosen.size());
                        });
                        ids.add(available.memberId(file,entry -> vault.copyPublic(entry)));
                    }
                } finally {
                    if (!closed && !ids.isEmpty()) {
                        int added=pools.add(destination,ids);
                        persist();
                        host.runOnUiThread(() -> message(added==0 ? "Already in this pool" :
                                "Added "+added+" to "+destination));
                    }
                }
            });
        }
    }

    private void pickDevice() {
        if (vault == null) pick();
        else show(new AlertDialog.Builder(host).setTitle("Add private copies?")
                .setMessage("The originals stay where they are. Photos and videos are copied at original quality.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Choose media",(d,w) -> pick()).create());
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
        studio=false;
        draft=null;
        savedName=null;
        cylinderName=null;
        newPool.setVisibility(View.VISIBLE);
        newPool.setEnabled(!poolError);
        studioButton.setEnabled(!poolError);
        selecting = false;
        selected.clear();
        navigation.setVisibility(View.VISIBLE);
        poolButton.setEnabled(!poolError);
        poolButton.setText((pool == null ? "Pools · All photos" : pool) + "  ▾");
        entries = pools.filter(pool,vault == null ? BatchStore.importedImages(host) : vault.entries());
        reorder.setVisibility(pool!=null && entries.length>1 && !poolError ? View.VISIBLE : View.GONE);
        select.setText("Select");
        select.setEnabled(!poolError && entries.length > 0);
        cylinder = null;
        body.removeAllViews();
        footer.setVisibility(View.VISIBLE);
        title.setText(vault == null ? "Public" : "Private");
        detail.setText(entries.length == 0 ? "Your collection is empty" :
                entries.length + " items  ·  Hold to select or remove");
        add.setText(pool==null ? "+ Media" : "+ Add");
        controls(add, explore, studioButton, vr);
        explore.setEnabled(entries.length > 0);
        explore.setAlpha(entries.length > 0 ? 1f : .45f);
        add.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5453bc));
        if (entries.length == 0) {
            TextView hint = label(pool != null ? "Tap + Add to choose from your gallery or device." :
                    vault == null ? "Choose media or tap + Pool to organize your library." :
                    "Private copies stay separate on this device.\nOriginals remain outside the vault.\nUninstalling or forgetting the gallery PIN can make copies unrecoverable.", 16);
            hint.setGravity(Gravity.CENTER);
            body.addView(hint);
            return;
        }
        GridView grid=mediaGrid(entries,vault,file -> selected.contains(file.getName()));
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

    private GridView mediaGrid(File[] files,PrivateStore source,java.util.function.Predicate<File> markedFiles) {
        int generation=gridGeneration;
        GridView grid = new GridView(host);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(104));
        grid.setHorizontalSpacing(dp(4));
        grid.setVerticalSpacing(dp(4));
        grid.setAdapter(new BaseAdapter() {
            public int getCount() { return files.length; }
            public File getItem(int i) { return files[i]; }
            public long getItemId(int i) { return i; }
            public View getView(int i, View old, ViewGroup parent) {
                ImageView tile = old == null ? new ImageView(host) : (ImageView) old;
                tile.setLayoutParams(new AbsListView.LayoutParams(-1, dp(124)));
                tile.setScaleType(ImageView.ScaleType.CENTER_CROP);
                File file = files[i];
                tile.setTag(file);
                tile.setForeground(isVideo(file,source) ? host.getDrawable(android.R.drawable.ic_media_play) : null);
                tile.setForegroundGravity(Gravity.CENTER);
                tile.setContentDescription(source == null ? BatchStore.importedName(file) : (isVideo(file,source) ? "Private video " : "Private photo ") + (i+1));
                boolean marked = markedFiles.test(file);
                int border = marked ? dp(5) : 0;
                tile.setPadding(border,border,border,border);
                tile.setBackgroundColor(marked ? 0xffaca5ff : Color.TRANSPARENT);
                tile.setSelected(marked);
                PanelImage cached=cache.get(file);
                if (cached!=null) cached.show(tile);
                else {
                    tile.setImageBitmap(null);
                    if (!closed) images.execute(() -> {
                        if (closed || generation!=gridGeneration) return;
                        PanelImage existing=cache.get(file);
                        PanelImage thumb=existing!=null ? existing : new PanelImage(decode(file,512,source));
                        if (closed || generation!=gridGeneration || thumb.bitmap==null) return;
                        panelWidths.put(file,thumb.widthFraction());
                        cache.put(file,thumb);
                        host.runOnUiThread(() -> {
                            if (!closed && generation==gridGeneration && tile.getTag()==file) thumb.show(tile);
                        });
                    });
                }
                return tile;
            }
        });
        return grid;
    }

    static void fitDecode(BitmapFactory.Options opts, int target) {
        int edge = Math.max(opts.outWidth,opts.outHeight);
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = PanelQuality.sample(edge,target);
        if (edge > target * opts.inSampleSize) {
            opts.inScaled = true;
            opts.inDensity = edge;
            opts.inTargetDensity = target * opts.inSampleSize;
        }
    }

    private Bitmap decode(File entry,int target) { return decode(entry,target,vault); }

    private Bitmap decode(File entry,int target,PrivateStore source) {
        BitmapFactory.Options opts = new BitmapFactory.Options();

        if (source != null) {
            try { return source.decode(entry,target); }
            catch (java.io.InterruptedIOException cancelled) { return null; }
            catch (OutOfMemoryError exhausted) {
                cache.evictAll();
                host.runOnUiThread(() -> message("Not enough memory for this private preview"));
                return null;
            } catch (Exception e) {
                host.runOnUiThread(() -> message("Private photo could not be opened"));
                return null;
            }
        }
        String path = new File(entry,"source.png").getPath();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path,opts);
        fitDecode(opts,target);
        return BitmapFactory.decodeFile(path,opts);
    }

    private BatchStore.Source cutoutSource(File source) {
        return () -> original(source).isFile() ? openOriginal(source)
                : vault!=null ? vault.previewStream(source)
                : new java.io.FileInputStream(new File(source,"source.png"));
    }

    private void cutouts(List<File> targets) {
        if (busy || targets.isEmpty()) return;
        busy=true;
        AtomicBoolean cancel=new AtomicBoolean();
        AlertDialog progress=new AlertDialog.Builder(host)
                .setTitle("Removing background")
                .setMessage("Saving transparent copies on this device…")
                .setCancelable(false).setNegativeButton("Cancel",null).create();
        show(progress);
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            cancel.set(true);
            v.setEnabled(false);
            progress.setMessage("Stopping… Completed copies will stay in the gallery.");
        });
        io.execute(() -> {
            Map<File,File> results=new LinkedHashMap<>();
            CutoutMask single=null;
            String error=null;
            try (BackgroundRemoval tool=new BackgroundRemoval(host,cancel)) {
                for (int i=0;i<targets.size();i++) {
                    if (closed || cancel.get()) break;
                    File source=targets.get(i);
                    int index=i+1;
                    host.runOnUiThread(() -> {
                        if (!cancel.get() && progress.isShowing())
                            progress.setMessage("Photo "+index+" of "+targets.size()+" · Original stays unchanged");
                    });
                    try {
                        BatchStore.Source input=cutoutSource(source);
                        CutoutMask mask=tool.analyze(input);
                        File copy=tool.save(input,vault,mask);
                        if (!source.equals(copy)) {
                            results.put(source,copy);
                            if (targets.size()==1) single=mask;
                        }
                    } catch (BackgroundRemoval.FullSizeException e) {
                        error="This photo couldn’t be decoded at full size. Original kept.";
                    } catch (Exception e) {
                        error="Couldn’t isolate or save the subject. Try a clearer photo or check free space.";
                    }
                }
            } catch (OutOfMemoryError e) {
                error="Insufficient memory. Try a smaller photo.";
            } catch (Exception | LinkageError e) {
                error="Background removal is unavailable on this device.";
            }
            String status=cancel.get() ? "Stopped" : error;
            CutoutMask resultMask=single;
            host.runOnUiThread(() -> {
                if (closed) return;
                busy=false;
                boolean visible=progress.isShowing();
                progress.dismiss();
                if (!results.isEmpty() && !poolError) {
                    results.forEach((source,copy) -> pools.inherit(source.getName(),copy.getName()));
                    try { persist(); }
                    catch (Exception e) {
                        loadPools();
                        pool=null;
                        message("Copies saved to All photos. Couldn’t update pools.");
                    }
                }
                refresh();
                if (!visible) return;
                String report=results.size()+" of "+targets.size()+" cutouts saved";
                if (targets.size()==1 && !results.isEmpty()) {
                    preview(results.values().iterator().next(),targets.get(0),resultMask);
                    message(original(targets.get(0)).isFile() ? "Full-size PNG saved · Original kept"
                            : "PNG saved from the only available preview");
                } else message(status==null ? report : status+" · "+report);
            });
        });
    }

    private final class Refiner {
        private final File source;
        private final CutoutMask mask;
        private final Dialog previous;
        private final Dialog dialog=new Dialog(host,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        private final RefineView view=new RefineView(host,this::stroke);
        private final TextView hint=label("",14);
        private final LinearLayout panel=new LinearLayout(host);
        private final Button undo=button("Undo",v -> undo());
        private final Button save=button("Save copy",v -> save());
        private final Button cancel=button("Cancel",v -> dialog.dismiss());
        private final Button[] modes=new Button[4];
        private final TextView amount=label("Size",15);
        private final SeekBar slider=new SeekBar(host);
        private SmartSelection selection;
        private Bitmap output;
        private int tolerance=40,seedX,seedY;
        private final AtomicBoolean stopped=new AtomicBoolean();
        private Bitmap input;
        private final int initial;
        private boolean working;

        Refiner(File source,CutoutMask mask,Dialog previous) {
            this.source=source;
            this.mask=new CutoutMask(mask);
            this.previous=previous;
            initial=mask.edits.size();
        }

        void open() {
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setFitsSystemWindows(true);
            panel.setBackgroundColor(0xff10131b);
            panel.setPadding(dp(10),dp(12),dp(10),dp(12));
            save.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5453bc));
            row(panel,cancel,undo,save);
            hint.setGravity(Gravity.CENTER);
            hint.setMinLines(2);
            hint.setPadding(0,dp(6),0,dp(6));
            panel.addView(hint);
            panel.addView(view,new LinearLayout.LayoutParams(-1,0,1));
            CheckBox ghost=new CheckBox(host);
            ghost.setText("Show removed areas faintly");
            ghost.setTextColor(Color.WHITE);
            ghost.setChecked(true);
            ghost.setOnCheckedChangeListener((b,on) -> { view.ghost=on; view.invalidate(); });
            panel.addView(ghost);
            LinearLayout size=new LinearLayout(host);
            size.setGravity(Gravity.CENTER_VERTICAL);
            size.addView(amount);
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s,int value,boolean user) {
                    if (!user) return;
                    if (view.tool==CutoutMask.Tool.SMART) tolerance=value;
                    else view.size=value;
                }
                public void onStartTrackingTouch(SeekBar s) {}
                public void onStopTrackingTouch(SeekBar s) {
                    if (selection!=null) smartTap(seedX,seedY);
                }
            });
            size.addView(slider,new LinearLayout.LayoutParams(0,dp(48),1));
            panel.addView(size);
            modes[0]=button("Restore",v -> chooseMode(CutoutMask.Tool.RESTORE));
            modes[1]=button("Erase",v -> chooseMode(CutoutMask.Tool.ERASE));
            modes[2]=button("Recheck",v -> chooseMode(CutoutMask.Tool.RECHECK));
            modes[3]=button("Smart select",v -> chooseMode(CutoutMask.Tool.SMART));
            row(panel,modes[3],modes[2],modes[0],modes[1]);
            dialog.setContentView(panel);
            show(dialog);
            dialog.setOnDismissListener(d -> { stopped.set(true); dialogs.remove(dialog); });
            selectTool(CutoutMask.Tool.SMART);
            render(null,null,0);
        }

        private void smartTap(int x,int y) {
            if (working || output==null) return;
            seedX=x;
            seedY=y;
            int range=tolerance;
            working(true,"Finding connected area…");
            io.execute(() -> {
                if (stopped.get()) return;
                SmartSelection region=null;
                Bitmap overlay=null;
                String message=null;
                try {
                    int w=input.getWidth(),h=input.getHeight();
                    int[] pixels=new int[w*h];
                    byte[] coverage=new byte[w*h];
                    int[] line=new int[w];
                    input.getPixels(pixels,0,w,0,0,w,h);
                    for (int j=0;j<h;j++) {
                        if (stopped.get()) return;
                        output.getPixels(line,0,w,0,j,w,1);
                        for (int i=0;i<w;i++) {
                            int original=pixels[j*w+i]>>>24;
                            if (original!=0) coverage[j*w+i]=(byte)Math.min(255,255*(line[i]>>>24)/original);
                        }
                    }
                    region=SmartSelection.find(pixels,coverage,w,h,x,y,range);
                    if (region==null) message="Tap a visible part of the original photo.";
                    else {
                        Arrays.fill(pixels,0);
                        region.highlight(pixels);
                        overlay=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
                    }
                } catch (RuntimeException | OutOfMemoryError e) {
                    message="Couldn’t select this area. Try a brush.";
                    region=null;
                }
                SmartSelection found=region;
                Bitmap tint=overlay;
                String error=message;
                host.runOnUiThread(() -> {
                    if (closed || !dialog.isShowing()) return;
                    selection=found;
                    view.highlight(tint);
                    working(false,error);
                });
            });
        }

        private void clearSelection() {
            selection=null;
            view.highlight(null);
        }

        private void chooseMode(CutoutMask.Tool tool) {
            if (working) return;
            if (selection!=null && (tool==CutoutMask.Tool.RESTORE || tool==CutoutMask.Tool.ERASE)) {
                render(tool,null,0);
                return;
            }
            clearSelection();
            view.tool=tool;
            working(false,null);
        }

        private void selectTool(CutoutMask.Tool tool) {
            view.tool=tool;
            boolean smart=tool==CutoutMask.Tool.SMART;
            modes[3].setText(selection==null ? "Smart select" : "Clear");
            amount.setText(smart ? "Range" : "Size");
            slider.setContentDescription(smart ? "Selection tolerance" : "Brush radius");
            slider.setMin(smart ? 0 : 3);
            slider.setMax(smart ? 100 : 120);
            slider.setProgress(smart ? tolerance : view.size);
            for (int i=0;i<modes.length;i++) {
                modes[i].setSelected(i==tool.ordinal());
                modes[i].setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        i==tool.ordinal() ? 0xff5453bc : 0xff303849));
            }
            if (smart) {
                hint.setText(selection==null ? "Tap an area to select it. Pinch to zoom." :
                        "Adjust Range, then Restore or Erase the highlighted area.");
            } else if (!working) hint.setText((tool==CutoutMask.Tool.RECHECK ?
                    "Tap an area to analyze it again." : tool==CutoutMask.Tool.RESTORE ?
                    "Paint back the original." : "Paint away the background.")+
                    " Use two fingers to zoom and pan.");
        }

        private void working(boolean on,String text) {
            working=on;
            view.setEnabled(!on && output!=null);
            for (Button mode : modes) mode.setEnabled(!on);
            slider.setEnabled(!on);
            undo.setEnabled(!on && (selection!=null || mask.edits.size()>initial));
            save.setEnabled(!on && selection==null && mask.edits.size()>initial);
            undo.setAlpha(undo.isEnabled() ? 1f : .45f);
            save.setAlpha(save.isEnabled() ? 1f : .45f);
            if (!on) selectTool(view.tool);
            if (text!=null) hint.setText(text);
        }

        private void stroke(CutoutMask.Tool tool,float[] points,float radius) {
            if (working) return;
            if (tool==CutoutMask.Tool.SMART) {
                smartTap((int)points[0],(int)points[1]);
                return;
            }
            if (tool==CutoutMask.Tool.RECHECK &&
                    mask.edits.stream().filter(edit -> edit.detail!=null).count()>=6) {
                hint.setText("Six local passes used. Continue with Restore or Erase.");
                return;
            }
            render(tool,points,radius);
        }

        private void undo() {
            if (working) return;
            if (selection!=null) {
                clearSelection();
                working(false,null);
                return;
            }
            if (mask.edits.size()<=initial) return;
            render(null,null,-1);
        }

        private void render(CutoutMask.Tool mode,float[] points,float radius) {
            working(true,mode==CutoutMask.Tool.RECHECK ? "Rechecking this area…" : "Updating cutout…");
            io.execute(() -> {
                if (stopped.get()) return;
                CutoutMask next=new CutoutMask(mask);
                String problem=null;
                Bitmap result=null;
                try {
                    if (input==null) input=BackgroundRemoval.workingImage(cutoutSource(source));
                    if (radius<0) next.edits.remove(next.edits.size()-1);
                    else if (mode==CutoutMask.Tool.RECHECK) {
                        try (BackgroundRemoval tool=new BackgroundRemoval(host,stopped)) {
                            CutoutMask.Stroke detail=tool.recheck(input,points[0],points[1],radius);
                            if (detail!=null) next.edits.add(detail);
                            else problem="No clear edge found. Try a larger circle or paint manually.";
                        }
                    } else if (selection!=null) next.edits.add(new CutoutMask.Stroke(mode,selection));
                    else if (mode!=null) next.edits.add(new CutoutMask.Stroke(mode,points,radius));
                    if (problem==null) result=BackgroundRemoval.preview(input,next,stopped);
                } catch (Exception | OutOfMemoryError | LinkageError e) {
                    problem="Couldn’t update the cutout. Try a manual correction.";
                }
                Bitmap edited=result;
                String error=problem;
                host.runOnUiThread(() -> {
                    if (closed || !dialog.isShowing()) return;
                    if (edited!=null) {
                        mask.edits.clear();
                        mask.edits.addAll(next.edits);
                        clearSelection();
                        output=edited;
                        view.display(input,edited);
                    }
                    working(false,error);
                });
            });
        }

        private void save() {
            if (working || closed) return;
            working(true,"Saving full-size PNG…");
            dialog.setCancelable(false);
            cancel.setEnabled(false);
            io.execute(() -> {
                File copy=null;
                try (BackgroundRemoval tool=new BackgroundRemoval(host,stopped)) {
                    copy=tool.save(cutoutSource(source),vault,mask);
                } catch (Exception | OutOfMemoryError e) { /* Keep the draft available to retry. */ }
                File result=copy;
                host.runOnUiThread(() -> {
                    if (closed || !dialog.isShowing()) return;
                    if (result==null || result.equals(source)) {
                        cancel.setEnabled(true);
                        dialog.setCancelable(true);
                        working(false,"Couldn’t save. Check free space and keep some subject and transparency.");
                        return;
                    }
                    dialog.dismiss();
                    previous.dismiss();
                    if (!poolError) update(() -> pools.inherit(source.getName(),result.getName()));
                    else refresh();
                    preview(result,source,mask);
                    message("Refined PNG saved · Original kept");
                });
            });
        }
    }

    private void checkerboard(ImageView photo) {
        int n=dp(12);
        Bitmap tile=Bitmap.createBitmap(n*2,n*2,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(tile);
        canvas.drawColor(0xff242936);
        Paint paint=new Paint();
        paint.setColor(0xff393f4d);
        canvas.drawRect(0,0,n,n,paint);
        canvas.drawRect(n,n,2*n,2*n,paint);
        android.graphics.drawable.BitmapDrawable bg=
                new android.graphics.drawable.BitmapDrawable(host.getResources(),tile);
        bg.setTileModeXY(Shader.TileMode.REPEAT,Shader.TileMode.REPEAT);
        photo.setBackground(bg);
    }

    private void preview(File entry) { browse(entries,entry); }

    void browse(File[] items,File entry) {
        if (busy || closed) return;
        int index=Arrays.asList(items).indexOf(entry);
        if (items.length<2 || index<0) {
            preview(entry,null,null);
            return;
        }
        Dialog dialog=new Dialog(host,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        ViewPager pager=new ViewPager(host);
        pager.setBackgroundColor(Color.BLACK);
        pager.setAdapter(new PagerAdapter() {
            FrameLayout active;

            @Override public int getCount() { return items.length; }
            @Override public boolean isViewFromObject(View view,Object page) { return view==page; }

            // Neighboring pages only need a poster. A video decoder belongs to the active page.
            private void poster(FrameLayout page) {
                page.removeAllViews();
                File item=(File)page.getTag();
                ImageView image=new ImageView(host);
                FrameLayout.LayoutParams size=new FrameLayout.LayoutParams(-1,-1);
                size.topMargin=dp(56);
                size.bottomMargin=dp(64);
                page.addView(image,size);
                display(dialog,image,item,768);
            }

            @Override public Object instantiateItem(ViewGroup parent,int position) {
                FrameLayout page=new FrameLayout(host);
                page.setTag(items[position]);
                parent.addView(page);
                if (position!=pager.getCurrentItem()) poster(page);
                return page;
            }

            @Override public void setPrimaryItem(ViewGroup parent,int position,Object current) {
                if (current==active || closed) return;
                if (active!=null && active.getParent()!=null) poster(active);
                active=(FrameLayout)current;
                showPage(dialog,active,items[position],null,null);
            }

            @Override public void destroyItem(ViewGroup parent,int position,Object object) {
                FrameLayout page=(FrameLayout)object;
                if (active==page) active=null;
                page.removeAllViews();
                parent.removeView(page);
            }
        });
        pager.setCurrentItem(index,false);
        dialog.setContentView(pager);
        show(dialog);
    }

    void preview(File entry,File before,CutoutMask mask) {
        if (busy) return;
        Dialog dialog=new Dialog(host,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        FrameLayout frame=new FrameLayout(host);
        dialog.setContentView(frame);
        show(dialog);
        showPage(dialog,frame,entry,before,mask);
    }

    private void showPage(Dialog dialog,FrameLayout frame,File entry,File before,CutoutMask mask) {
        // Keep the poster visible until the full-resolution preview arrives.
        ImageView photo=frame.getChildAt(0) instanceof ImageView poster ? poster : new ImageView(host);
        frame.removeAllViews();
        photo.setBackgroundColor(Color.BLACK);
        boolean video = isVideo(entry);
        if (video) {
            FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(-1,-1);
            bounds.bottomMargin = dp(56);
            frame.addView(new ClipPlayer(host,entry,vault),bounds);
        } else {
            FrameLayout.LayoutParams bounds=new FrameLayout.LayoutParams(-1,-1);
            bounds.topMargin=dp(56);
            bounds.bottomMargin=dp(64);
            frame.addView(photo,bounds);
            if (before!=null) checkerboard(photo);
        }
        frame.setFitsSystemWindows(true);
        Button done = button("Close", v -> dialog.dismiss());
        frame.addView(done, new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END));
        photo.setOnClickListener(v -> dialog.dismiss());
        Button remove = button(pool == null ? "Remove from gallery" : "Remove…",
                v -> confirmRemoval(Collections.singletonList(entry),dialog));
        LinearLayout tools=new LinearLayout(host);
        tools.setGravity(Gravity.CENTER);
        tools.setPadding(dp(8),0,dp(8),dp(8));
        if (!video) {
            remove.setText(before==null ? "Remove…" : "Delete PNG…");
            remove.setTextColor(0xffffb4ab);
            if (before!=null) remove.setOnClickListener(v ->
                    confirmGalleryRemoval(Collections.singletonList(entry),dialog,"1 cutout"));
            Button action=button(before==null ? "Remove background" : "Show original",v -> {
                if (before==null) {
                    dialog.dismiss();
                    cutouts(Collections.singletonList(entry));
                } else {
                    boolean original=photo.getTag()==entry;
                    File target=original ? before : entry;
                    ((Button)v).setText(original ? "Show cutout" : "Show original");
                    if (original) photo.setBackgroundColor(Color.BLACK);
                    else checkerboard(photo);
                    display(dialog,photo,target);
                }
            });
            action.setTextColor(0xff93ebd7);
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(0,-2,1);
            size.rightMargin=dp(8);
            tools.addView(action,size);
            if (mask!=null) {
                Button refine=button("Refine",v -> new Refiner(before,mask,dialog).open());
                refine.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5453bc));
                tools.addView(refine,new LinearLayout.LayoutParams(0,-2,1));
            }
        }
        tools.addView(remove);
        frame.addView(tools,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        if (original(entry).isFile()) {
            Button save = button(before==null ? "Save original" : "Save PNG",v -> {
                dialog.dismiss();
                if (vault != null) show(new AlertDialog.Builder(host)
                        .setMessage("Save an unencrypted copy outside the private gallery?")
                        .setNegativeButton("Cancel",null)
                        .setPositiveButton("Save",(d,w) -> chooseDestination(entry)).create());
                else chooseDestination(entry);
            });
            frame.addView(save,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START));
        }
        if (!video) display(dialog,photo,entry);
    }

    private void display(Dialog dialog,ImageView photo,File entry) {
        display(dialog,photo,entry,2048);
    }

    private void display(Dialog dialog,ImageView photo,File entry,int target) {
        if (closed) return;
        photo.setTag(entry);
        Future<?> request=images.submit(() -> {
            Bitmap image=decode(entry,target);
            host.runOnUiThread(() -> {
                if (!closed && dialog.isShowing() && photo.getParent()!=null && photo.getTag()==entry)
                    photo.setImageBitmap(image);
            });
        });
        photo.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) {}
            public void onViewDetachedFromWindow(View v) { request.cancel(false); }
        });
    }

    static final int SAVE = 43;

    void dismissPreviews() {
        for (Dialog d : new ArrayList<>(dialogs)) d.dismiss();
    }

    private boolean isVideo(File entry) { return isVideo(entry,vault); }

    private static boolean isVideo(File entry,PrivateStore source) {
        return source == null ? new File(entry,"video.mp4").isFile() : entry.getName().startsWith("clip-");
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
            Set<String> ids = new LinkedHashSet<>();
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
        reorder.setVisibility(View.GONE);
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

    private boolean studio;
    private String savedName;
    private Pools.Cylinder draft;
    private EditText cylinderName;

    private File[] collection() {
        return vault==null ? BatchStore.importedImages(host) : vault.entries();
    }

    private LinearLayout studioPage(String heading, String hint) {
        studio=true;
        cylinder=null;
        reorder.setVisibility(View.GONE);
        navigation.setVisibility(View.GONE);
        footer.setVisibility(View.GONE);
        title.setText(heading);
        detail.setText(hint);
        body.removeAllViews();
        ScrollView scroll=new ScrollView(host);
        LinearLayout content=new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        body.addView(scroll);
        return content;
    }

    private void cylinders() {
        savedName=null;
        draft=null;
        cylinderName=null;
        LinearLayout page=studioPage("Cylinders",vault==null ? "Public gallery" : "Private gallery");
        Button create=button("+ Create cylinder",v -> {
            draft=new Pools.Cylinder();
            draft.all=pool==null;
            if (pool!=null) draft.sources.add(pool);
            editor("");
        });
        create.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5453bc));
        page.addView(create);
        TextView section=label("Saved cylinders",18);
        section.setPadding(0,dp(22),0,dp(10));
        page.addView(section);
        if (pools.cylinders.isEmpty()) {
            page.addView(label("Choose all media or combine pools into a cylinder. Your media stays in the library.",15));
        }
        File[] all=collection();
        for (Map.Entry<String,Pools.Cylinder> item : pools.cylinders.entrySet()) {
            String name=item.getKey();
            Pools.Cylinder design=item.getValue();
            File[] media=pools.resolve(design,all);
            LinearLayout row=new LinearLayout(host);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0,dp(4),0,dp(4));
            Button open=button(name+"  ·  "+media.length+" items", v -> {
                savedName=name;
                draft=design.copy();
                if (media.length==0) editor(name);
                else viewCylinder(media,draft,name);
            });
            row.addView(open,new LinearLayout.LayoutParams(0,-2,1));
            row.addView(button("Edit",v -> {
                savedName=name;
                draft=design.copy();
                editor(name);
            }));
            page.addView(row);
        }
        controls(button("Library",v -> refresh()));
    }

    private void flightInterval(LinearLayout page,int value,java.util.function.IntConsumer change) {
        TextView caption=label("",15);
        caption.setPadding(0,dp(10),0,0);
        page.addView(caption);
        SeekBar seek=new SeekBar(host);
        seek.setContentDescription("Seconds between launches");
        seek.setMax(120);
        seek.setMinimumHeight(dp(44));
        java.util.function.IntConsumer update=n -> {
            change.accept(n);
            caption.setText(n==0 ? "Fly-through off" : "Launch every "+n+(n==1 ? " second" : " seconds"));
        };
        seek.setProgress(value);
        update.accept(value);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar,int n,boolean user) { update.accept(n); }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        page.addView(seek);
        row(page,button("Off",v -> seek.setProgress(0)),
                button("−1 sec",v -> seek.incrementProgressBy(-1)),
                button("+1 sec",v -> seek.incrementProgressBy(1)));
        page.addView(label("Flights last 4 seconds. Choose 1–3 seconds for overlapping flights.",14));
    }

    private void slider(LinearLayout page,String text,int start,int step,int count,
                        int value,String unit,java.util.function.IntConsumer change) {
        TextView caption=label("",15);
        caption.setPadding(0,dp(10),0,0);
        page.addView(caption);
        SeekBar seek=new SeekBar(host);
        seek.setContentDescription(text);
        seek.setMax(count);
        seek.setMinimumHeight(dp(44));
        java.util.function.IntConsumer set = position -> {
            int n=start+step*position;
            change.accept(n);
            caption.setText(text+"   "+n+unit);
        };
        seek.setProgress((value-start)/step);
        set.accept(seek.getProgress());
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int n,boolean user) { if (user) set.accept(n); }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        page.addView(seek);
    }

    private void editor(String initialName) {
        LinearLayout page=studioPage(savedName==null ? "New cylinder" : "Edit cylinder",
                "Choose media and adjust the layout.");
        Pools.Cylinder design=draft;
        cylinderName=new EditText(host);
        cylinderName.setSingleLine();
        cylinderName.setTextColor(Color.WHITE);
        cylinderName.setHintTextColor(0xffb8c2d9);
        cylinderName.setHint("Cylinder name");
        cylinderName.setText(initialName);
        cylinderName.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(60)});
        cylinderName.setSaveEnabled(false);
        if (vault!=null) {
            cylinderName.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            cylinderName.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        page.addView(cylinderName);
        File[] all=collection();
        CheckBox entire=new CheckBox(host);
        entire.setText("All media");
        entire.setTextColor(Color.WHITE);
        entire.setChecked(design.all);
        page.addView(entire);
        List<CheckBox> boxes=new ArrayList<>();
        Runnable count=() -> detail.setText(pools.resolve(design,all).length+" items  ·  "+
                (vault==null ? "Public" : "Private"));
        count.run();
        for (String source : pools.names()) {
            CheckBox box=new CheckBox(host);
            box.setText(source);
            box.setTextColor(Color.WHITE);
            box.setChecked(design.sources.contains(source));
            box.setOnCheckedChangeListener((v,on) -> {
                if (on) {
                    entire.setChecked(false);
                    design.sources.add(source);
                } else design.sources.remove(source);
                count.run();
            });
            boxes.add(box);
            page.addView(box);
        }
        entire.setOnCheckedChangeListener((v,on) -> {
            design.all=on;
            if (on) for (CheckBox box : boxes) box.setChecked(false);
            count.run();
        });
        page.addView(label(boxes.isEmpty() ? "Create pools in Library to use a subset." :
                "Check one or more pools. Changes to those pools carry over.",14));
        slider(page,"Spacing",0,1,12,design.spacing,"%",n -> design.spacing=n);
        slider(page,"Column density",1,1,5,design.density,"",n -> design.density=n);
        slider(page,"Display copies",1,1,7,design.repeats,"×",n -> design.repeats=n);
        slider(page,"Radius",250,25,10,design.radius," cm",n -> design.radius=n);
        flightInterval(page,design.interval,n -> design.interval=n);
        slider(page,"Fly-through opacity",10,10,9,design.opacity,"%",n -> design.opacity=n);
        if (savedName!=null) page.addView(button("Delete cylinder",v ->
            show(new AlertDialog.Builder(host).setTitle("Delete "+savedName+"?")
                .setMessage("Media and pools will stay in your library.")
                .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w) -> {
                    pools.cylinders.remove(savedName);
                    if (saveDesigns()) cylinders();
                }).create())));
        controls(button("Cancel",v -> cylinders()),button("Preview",v -> finishDesign(false)),
                button("Save",v -> finishDesign(true)));
    }

    private boolean saveDesigns() {
        try { persist(); return true; }
        catch (Exception e) {
            pools=new Pools();
            loadPools();
            message("Could not save cylinders");
            refresh();
            return false;
        }
    }

    private void finishDesign(boolean save) {
        String name=cylinderName.getText().toString().trim();
        File[] media=pools.resolve(draft,collection());
        if (media.length==0) {
            message("Choose a pool with media or select All media.");
            return;
        }
        if (save) {
            if (name.isEmpty() || (!name.equals(savedName) && pools.cylinders.containsKey(name))) {
                if (cylinder!=null) editor(name);
                message("Choose a unique cylinder name");
                return;
            }
            if (savedName!=null) pools.cylinders.remove(savedName);
            pools.cylinders.put(name,draft.copy());
            if (!saveDesigns()) return;
            savedName=name;
            message("Cylinder saved");
        }
        viewCylinder(media,draft,save ? name : null);
    }

    private void viewCylinder(File[] media,Pools.Cylinder design,String name) {
        reorder.setVisibility(View.GONE);
        navigation.setVisibility(View.GONE);
        footer.setVisibility(View.GONE);
        title.setText(design==null ? "Explore" : name==null ? "Preview" : name);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        detail.setText("Drag to look around  ·  Pinch to zoom  ·  Tap to open");
        body.removeAllViews();
        gridGeneration++;
        if (vault!=null) cache.evictAll();
        int repeats=design==null ? BatchStore.galleryMultiplier(host) : design.repeats;
        File[] tiles=BatchStore.sphereTiles(media,repeats,pools.usesOrder(pool,design));
        File[] sequence=new LinkedHashSet<>(Arrays.asList(tiles)).toArray(new File[0]);
        cylinder=new CylinderView(host,tiles,file -> browse(sequence,file),this::decode,vault,design,panelWidths);
        body.addView(cylinder);
        Button center=button("Recenter",v -> cylinder.reset());
        if (design==null) {
            android.content.SharedPreferences settings=host.getSharedPreferences("phone_gallery",0);
            String key=vault==null ? "interval" : "privateInterval";
            cylinder.setInterval(settings.getInt(key,0));
            Button flights=button("Flights",v -> {
                LinearLayout page=new LinearLayout(host);
                page.setOrientation(LinearLayout.VERTICAL);
                page.setPadding(dp(16),dp(8),dp(16),dp(12));
                page.setBackgroundColor(0xff10131b);
                int[] interval={settings.getInt(key,0)};
                flightInterval(page,interval[0],n -> interval[0]=n);
                show(new AlertDialog.Builder(host).setTitle("Fly-through")
                        .setView(page).setNegativeButton("Cancel",null)
                        .setPositiveButton("Apply",(d,w) -> {
                            settings.edit().putInt(key,interval[0]).apply();
                            cylinder.setInterval(interval[0]);
                        }).create());
            });
            controls(button("Library",v -> refresh()),center,flights,vr);
        } else if (name==null) {
            controls(button("Edit",v -> editor(cylinderName.getText().toString())),
                    center,button("Save",v -> finishDesign(true)));
        } else {
            cylinderName=null;
            Button list=button("Cylinders",v -> cylinders());
            Button edit=button("Edit",v -> editor(name));
            if (vault==null && vr.getVisibility()==View.VISIBLE) {
                controls(list,edit,center,button("Quest VR",v -> {
                    host.startActivity(new Intent(host,VrActivity.class).putExtra("cylinder",name));
                    host.finish();
                }));
            } else controls(list,edit,center);
        }
    }

    boolean back() {
        if (studio) {
            if (cylinder!=null && cylinderName!=null) editor(cylinderName.getText().toString());
            else if (draft!=null) cylinders();
            else refresh();
            return true;
        }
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
