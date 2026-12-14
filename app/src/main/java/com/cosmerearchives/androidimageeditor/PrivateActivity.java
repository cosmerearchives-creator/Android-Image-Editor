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
    java.io.File exporting;
    private android.net.Uri destination;
    private byte[] legacyKey;
    private boolean busy, triedOpen;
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
        boolean open = mode == PrivateStore.Mode.OPEN;
        boolean setup = !open && mode != PrivateStore.Mode.UNLOCK;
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
                setup ? "Choose any length. Short PINs are easy to guess. There is no reset or recovery if you forget it." :
                "Enter your gallery PIN or passphrase.");
        panel.addView(note);
        EditText first = field("Gallery PIN or passphrase");
        EditText second = field("Confirm PIN or passphrase");
        if (!migrate) panel.addView(first);
        if (!migrate && setup) panel.addView(second);
        CheckBox skip = new CheckBox(this);
        skip.setText("No PIN · Anyone using this app can open the separate gallery");
        skip.setTextColor(0xffffffff);
        if (!migrate && setup) panel.addView(skip);
        Button unlock = new Button(this);
        skip.setOnCheckedChangeListener((button,checked) -> {
            first.setVisibility(checked ? View.GONE : View.VISIBLE);
            second.setVisibility(checked ? View.GONE : View.VISIBLE);
            first.getText().clear();
            second.getText().clear();
            unlock.setText(checked ? "Continue without a PIN" : "Set gallery password");
        });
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
            boolean valid = !setup || (Arrays.equals(password,confirmation));
            Arrays.fill(confirmation,'\0');
            if (!valid || (password.length == 0 && !open && !skip.isChecked())) {
                Arrays.fill(password,'\0');
                note.setText("Enter your PIN or passphrase and check the confirmation.");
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
        if (open && !busy && !triedOpen) {
            triedOpen = true;
            unlock.performClick();
        }
    }

    void changeLock(PrivateStore vault) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setBackgroundColor(0xff10131b);
        EditText first = field("New gallery PIN or passphrase");
        EditText again = field("Confirm PIN or passphrase");
        fields.addView(first);
        fields.addView(again);
        CheckBox skip = new CheckBox(this);
        skip.setText("Remove lock · Anyone using this app can open this gallery");
        skip.setTextColor(0xffffffff);
        fields.addView(skip);
        skip.setOnCheckedChangeListener((v,checked) -> {
            first.setEnabled(!checked);
            again.setEnabled(!checked);
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Gallery lock")
                .setMessage("Short PINs are easy to guess. Forgotten passwords cannot be recovered.")
                .setView(fields).setNegativeButton("Cancel",null)
                .setPositiveButton("Save",(d,w) -> {
                    char[] password = skip.isChecked() ? new char[0] : read(first);
                    char[] confirmation = read(again);
                    boolean valid = skip.isChecked() || (password.length>0 && Arrays.equals(password,confirmation));
                    Arrays.fill(confirmation,(char)0);
                    if (!valid) {
                        Arrays.fill(password,(char)0);
                        Toast.makeText(this,"Check both entries",Toast.LENGTH_SHORT).show();
                        return;
                    }
                    worker.execute(() -> {
                        try {
                            vault.changePassword(password);
                            runOnUiThread(() -> recreate());
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(this,"Lock unchanged",Toast.LENGTH_LONG).show());
                        } finally { Arrays.fill(password,(char)0); }
                    });
                }).create();
        library.show(dialog);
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
        if (exporting != null && destination != null) library.saveOriginal(exporting,destination);
        exporting = null;
        destination = null;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == CREDENTIAL && result == RESULT_OK) {
            try { legacyKey = PrivateStore.unlockLegacy(this); }
            catch (Exception e) {
                Toast.makeText(this,"Original gallery key unavailable",Toast.LENGTH_LONG).show();
            }
        }
        else if (request == PhotoLibrary.SAVE && result == RESULT_OK && data != null) destination = data.getData();
        else if (request == PhotoLibrary.PICK) picked = result == RESULT_OK ? data : null;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        triedOpen = false;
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
