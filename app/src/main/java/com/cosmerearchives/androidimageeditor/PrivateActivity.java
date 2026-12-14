package com.cosmerearchives.androidimageeditor;

import android.app.*;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.Arrays;
import java.util.concurrent.*;

public final class PrivateActivity extends Activity {
    private static final int CREDENTIAL = 84;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PhotoLibrary library;
    String pool;
    private Intent picked;
    private byte[] legacyKey;
    private boolean busy;
    private int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private EditText field(String hint) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextColor(0xffffffff);
        input.setHintTextColor(0xffb8c2d9);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_DONE);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setSaveEnabled(false);
        input.setLongClickable(false);
        return input;
    }

    private static char[] read(EditText input) {
        char[] result = new char[input.length()];
        input.getText().getChars(0,result.length,result,0);
        input.getText().clear();
        return result;
    }

    private void lockedScreen() {
        PrivateStore.Mode mode = PrivateStore.mode(this);
        boolean setup = mode != PrivateStore.Mode.UNLOCK;
        boolean migrate = mode == PrivateStore.Mode.MIGRATE && legacyKey == null;
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xff10131b);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        panel.setPadding(pad,pad,pad,pad);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Private gallery");
        title.setTextSize(28);
        title.setTextColor(0xffffffff);
        panel.addView(title);
        TextView note = new TextView(this);
        note.setPadding(0,pad,0,pad);
        note.setTextColor(0xffc4cce0);
        note.setText(migrate ? "Unlock your existing gallery once with your device screen lock. Then create a separate gallery password." :
                setup ? "Choose at least 8 characters. A long passphrase is safer than a numeric PIN. There is no reset or recovery if you forget it." :
                "Enter your gallery PIN or passphrase.");
        panel.addView(note);
        EditText first = field("Gallery PIN or passphrase");
        EditText second = field("Confirm PIN or passphrase");
        if (!migrate) panel.addView(first);
        if (!migrate && setup) panel.addView(second);
        Button unlock = new Button(this);
        unlock.setText(busy ? "Please wait…" : migrate ? "Verify screen lock" :
                setup ? "Set gallery password" : "Unlock");
        unlock.setEnabled(!busy);
        unlock.setOnClickListener(v -> {
            if (busy) return;
            if (migrate) {
                Intent intent = getSystemService(KeyguardManager.class)
                        .createConfirmDeviceCredentialIntent("Transfer private gallery", null);
                if (intent != null) startActivityForResult(intent,CREDENTIAL);
                else note.setText("Your original device screen lock is required for transfer.");
                return;
            }
            char[] password = read(first);
            char[] confirmation = read(second);
            boolean valid = !setup || (password.length >= 8 && Arrays.equals(password,confirmation));
            Arrays.fill(confirmation,'\0');
            if (!valid || password.length == 0) {
                Arrays.fill(password,'\0');
                note.setText("Enter at least 8 characters and make sure both entries match.");
                return;
            }
            unlock.setEnabled(false);
            unlock.setText("Unlocking…");
            busy = true;
            int request = generation;
            byte[] transferred = legacyKey;
            legacyKey = null;
            worker.execute(() -> {
                PrivateStore result = null;
                try { result = PrivateStore.open(getApplicationContext(),mode,password,transferred); }
                catch (Exception ignored) { /* Never log credentials or photo metadata. */ }
                finally {
                    Arrays.fill(password,'\0');
                    if (transferred != null) Arrays.fill(transferred,(byte)0);
                }
                PrivateStore vault = result;
                runOnUiThread(() -> complete(request,vault));
            });
        });
        (setup ? second : first).setOnEditorActionListener((v,id,event) -> unlock.performClick());
        panel.addView(unlock);
        Button back = new Button(this);
        back.setText("Public gallery");
        back.setOnClickListener(v -> finish());
        panel.addView(back);
        scroll.addView(panel);
        setContentView(scroll);
    }

    private boolean resumed;

    private void complete(int request, PrivateStore vault) {
        busy = false;
        if (request != generation || !resumed || isFinishing() || isDestroyed()) {
            if (vault != null) vault.close();
            if (resumed && !isFinishing()) lockedScreen();
            return;
        }
        if (vault == null) {
            lockedScreen();
            Toast.makeText(this, "Could not unlock. Check your gallery password or retry verification.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout panel = new LinearLayout(this);
        panel.setFitsSystemWindows(true);
        panel.setOrientation(LinearLayout.VERTICAL);
        library = new PhotoLibrary(this,panel,vault);
        setContentView(panel);
        if (picked != null) library.add(picked);
        picked = null;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == CREDENTIAL && result == RESULT_OK) {
            try { legacyKey = PrivateStore.unlockLegacy(this); }
            catch (Exception e) {
                Toast.makeText(this,"Original gallery key unavailable",Toast.LENGTH_LONG).show();
            }
        }
        else if (request == PhotoLibrary.PICK) picked = result == RESULT_OK ? data : null;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        lockedScreen();
    }

    @Override protected void onPause() {
        resumed = false;
        if (legacyKey != null) Arrays.fill(legacyKey,(byte)0);
        legacyKey = null;
        generation++;
        if (library != null) {
            pool = library.activePool();
            library.close();
            library = null;
        }
        setContentView(new View(this));
        super.onPause();
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (library == null || !library.back()) super.onBackPressed();
    }
}
