package com.cosmerearchives.androidimageeditor;

import android.app.*;
import android.content.*;
import android.text.InputFilter;
import android.view.inputmethod.InputMethodManager;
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
    private boolean busy, triedOpen, upgrading;
    private int externalRequest=-1;
    private final BroadcastReceiver screenOff=new BroadcastReceiver() {
        @Override public void onReceive(Context context,Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) finish();
        }
    };

    @Override public void startActivityForResult(Intent intent,int request) {
        super.startActivityForResult(intent,request);
        if (request==CREDENTIAL || request==PhotoLibrary.PICK || request==PhotoLibrary.SAVE)
            externalRequest=request;
    }
    private int generation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        androidx.core.content.ContextCompat.registerReceiver(this,screenOff,
                new IntentFilter(Intent.ACTION_SCREEN_OFF),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private EditText field(String hint) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextColor(0xffffffff);
        input.setHintTextColor(0xffb8c2d9);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_DONE);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setSaveEnabled(false);
        input.setLongClickable(false);
        return input;
    }

    private void keyboard(EditText field,boolean show) {
        if (show) field.requestFocus();
        field.post(() -> {
            if (!field.isAttachedToWindow()) return;
            InputMethodManager ime=getSystemService(InputMethodManager.class);
            if (show && field.hasFocus() && field.isShown()) ime.showSoftInput(field,InputMethodManager.SHOW_IMPLICIT);
            else if (!show) ime.hideSoftInputFromWindow(field.getWindowToken(),0);
        });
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
        boolean old=mode==PrivateStore.Mode.UNLOCK && PrivateStore.oldLock(this);
        boolean replace=old && upgrading;
        boolean setup = replace || (!open && mode != PrivateStore.Mode.UNLOCK);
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
        note.setText(migrate ? "Verify your old device lock once to transfer the gallery." :
                replace ? "Enter the previous password, then choose a new 4-digit PIN or No PIN." :
                setup ? "Choose a 4-digit PIN or No PIN. A forgotten PIN cannot be recovered." :
                open ? "Opening gallery…" : "Enter your 4-digit PIN.");
        panel.addView(note);
        EditText previous=field("Previous PIN or password");
        if (replace) {
            previous.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            previous.setFilters(new InputFilter[0]);
            previous.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_NEXT);
            panel.addView(previous);
        }
        EditText first = field(setup ? "New 4-digit PIN" : "4-digit PIN");
        EditText second = field("Confirm 4-digit PIN");
        if (!migrate && !open) panel.addView(first);
        if (!migrate && setup) {
            first.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_NEXT);
            panel.addView(second);
        }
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
            keyboard(first,!checked);
            unlock.setText(checked ? "Continue without a PIN" : "Set PIN");
        });
        unlock.setText(busy ? "Please wait…" : migrate ? "Verify screen lock" :
                setup ? "Set PIN" : "Unlock");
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
            char[] password = open || skip.isChecked() ? new char[0] : read(first);
            char[] confirmation = read(second);
            boolean valid = open || skip.isChecked() || (GalleryKey.isPin(password)
                    && (!setup || Arrays.equals(password,confirmation)));
            Arrays.fill(confirmation,(char)0);
            if (!valid || (replace && previous.length()==0)) {
                Arrays.fill(password,(char)0);
                note.setText(replace && previous.length()==0 ? "Enter your previous password." :
                        setup ? "Enter the same four digits twice." : "Enter exactly four digits.");
                keyboard(replace && previous.length()==0 ? previous : first,true);
                return;
            }
            char[] original=read(previous);
            keyboard(replace ? previous : first,false);
            unlock.setEnabled(false);
            unlock.setText("Unlocking…");
            busy = true;
            int request = generation;
            byte[] transferred = legacyKey;
            legacyKey = null;
            worker.execute(() -> {
                PrivateStore result = null;
                try {
                    result = PrivateStore.open(getApplicationContext(),mode,replace ? original : password,transferred);
                    if (old) result.changePassword(password);
                } catch (Exception ignored) {
                    if (result!=null) result.close();
                    result=null;
                }
                finally {
                    Arrays.fill(password,'\0');
                    Arrays.fill(original,(char)0);
                    if (transferred != null) Arrays.fill(transferred,(byte)0);
                }
                PrivateStore vault = result;
                runOnUiThread(() -> complete(request,vault));
            });
        });
        (setup ? second : first).setOnEditorActionListener((v,id,event) -> unlock.performClick());
        panel.addView(unlock);
        if (old) {
            Button transfer=new Button(this);
            transfer.setText(replace ? "Use 4-digit PIN" : "Use previous password or other PIN");
            transfer.setEnabled(!busy);
            transfer.setOnClickListener(v -> { upgrading=!replace; lockedScreen(); });
            panel.addView(transfer);
        }
        Button back = new Button(this);
        back.setText("Public gallery");
        back.setOnClickListener(v -> finish());
        panel.addView(back);
        scroll.addView(panel);
        setContentView(scroll);
        if (!open && !migrate && !busy) keyboard(replace ? previous : first,true);
        if (open && !busy && !triedOpen) {
            triedOpen = true;
            unlock.performClick();
        }
    }

    void changeLock(PrivateStore vault) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setBackgroundColor(0xff10131b);
        EditText first = field("New 4-digit PIN");
        EditText again = field("Confirm 4-digit PIN");
        first.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_NEXT);
        fields.addView(first);
        fields.addView(again);
        CheckBox skip = new CheckBox(this);
        skip.setText("Remove lock · Anyone using this app can open this gallery");
        skip.setTextColor(0xffffffff);
        fields.addView(skip);
        skip.setOnCheckedChangeListener((v,checked) -> {
            first.setEnabled(!checked);
            again.setEnabled(!checked);
            first.getText().clear();
            again.getText().clear();
            keyboard(first,!checked);
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Gallery lock")
                .setMessage("Use four digits or remove the PIN. A forgotten PIN cannot be recovered.")
                .setView(fields).setNegativeButton("Cancel",null)
                .setPositiveButton("Save",null).create();
        library.show(dialog);
        keyboard(first,true);
        Button save=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        again.setOnEditorActionListener((v,id,event) -> save.performClick());
        save.setOnClickListener(v -> {
            char[] password = skip.isChecked() ? new char[0] : read(first);
            char[] confirmation = read(again);
            boolean valid = skip.isChecked() || (GalleryKey.isPin(password) && Arrays.equals(password,confirmation));
            Arrays.fill(confirmation,(char)0);
            if (!valid) {
                Arrays.fill(password,(char)0);
                first.setError("Enter the same four digits twice");
                keyboard(first,true);
                return;
            }
            dialog.dismiss();
            worker.execute(() -> {
                try {
                    vault.changePassword(password);
                    runOnUiThread(() -> { if (resumed && !isFinishing()) lockedScreenAfterChange(); });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this,"Lock unchanged",Toast.LENGTH_LONG).show());
                } finally { Arrays.fill(password,(char)0); }
            });
        });
    }

    private void lockedScreenAfterChange() {
        if (library!=null) library.close();
        library=null;
        triedOpen=false;
        lockedScreen();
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
            Toast.makeText(this, "Could not unlock. Check your PIN or previous credentials.",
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
        if (isFinishing()) return;
        if (request==externalRequest) externalRequest=-1;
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
        if (isFinishing()) return;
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
        // MainActivity stays underneath. Only an explicit picker or migration
        // round trip may resume this screen, and it must open the vault again.
        if (externalRequest<0 && !isChangingConfigurations() && !isFinishing()) finish();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(screenOff);
        worker.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (library == null || !library.back()) super.onBackPressed();
    }
}
