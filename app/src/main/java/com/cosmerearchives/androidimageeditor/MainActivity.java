package com.cosmerearchives.androidimageeditor;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int INSTALL_PERMISSION = 1;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView status;
    private Button check;
    private PackageInfo installed;
    private File pending;
    private PhotoLibrary library;
    File exporting;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            installed = getPackageManager().getPackageInfo(getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException impossible) {
            throw new IllegalStateException(impossible);
        }

        var panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding, padding, padding);
        panel.setOnApplyWindowInsetsListener((view, insets) -> {

            view.setPadding(padding + insets.getSystemWindowInsetLeft(), padding + insets.getSystemWindowInsetTop(),
                    padding + insets.getSystemWindowInsetRight(), padding + insets.getSystemWindowInsetBottom());
            return insets;
        });

        library = new PhotoLibrary(this, panel);
        status = library.label("", 12);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setMaxLines(2);
        check = library.button("Updates · " + installed.versionName, v -> checkForUpdates());
        library.footer.addView(check);
        library.footer.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        setContentView(panel);
        if (getPackageName().endsWith(".preview")) {
            check.setVisibility(View.GONE);
            status.setText("Preview build · " + installed.versionName);
        } else checkForUpdates();
    }

    @Override public void onBackPressed() {
        if (!library.back()) super.onBackPressed();
    }

    private void checkForUpdates() {
        check.setEnabled(false);
        status.setText("Checking for updates…");
        var updater = new ReleaseUpdater(getApplicationContext(), installed);
        worker.execute(() -> {
            try {
                File apk = updater.downloadUpdate(message -> runOnUiThread(() -> {
                    if (!isDestroyed()) status.setText(message);
                }));
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (apk == null) {
                        finishCheck("You're up to date.");
                    } else {
                        pending = apk;
                        requestInstallation();
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        String message = error instanceof ReleaseUpdater.UpdateException
                                ? error.getMessage()
                                : "Check your internet connection and try again.";
                        finishCheck("Update failed. " + message);
                    }
                });
            }
        });
    }

    private void requestInstallation() {
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                status.setText("Allow installs from Android Image Editor in Settings, then return.");
                var settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(settings, INSTALL_PERMISSION);
                return;
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".updates", pending);
            var install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
            finishCheck("Android installer opened. Follow the system prompt to install.");
        } catch (RuntimeException error) {
            finishCheck("Android couldn't open the installer. Try checking for updates again.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PhotoLibrary.SAVE && result == RESULT_OK && data != null &&
                data.getData() != null && exporting != null) library.saveOriginal(exporting,data.getData());
        if (request == PhotoLibrary.PICK && result == RESULT_OK && data != null) library.add(data);
        if (request != INSTALL_PERMISSION || pending == null) return;
        if (getPackageManager().canRequestPackageInstalls()) {
            requestInstallation();
        } else {
            finishCheck("Installation permission was declined. Check again to retry.");
        }
    }

    private void finishCheck(String message) {
        pending = null;
        status.setText(message);
        check.setEnabled(true);
    }

    @Override protected void onStop() {
        library.dismissPreviews();
        super.onStop();
    }

    @Override protected void onDestroy() {
        library.close();
        worker.shutdownNow();
        super.onDestroy();
    }
}
