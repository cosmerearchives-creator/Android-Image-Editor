package com.cosmerearchives.androidimageeditor;

import android.content.*;
import android.os.Looper;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class PrivateLockTest {
    private View find(View view,String label) {
        if (view instanceof TextView text && (label.equals(text.getText().toString())
                || label.equals(String.valueOf(text.getHint())))) return view;
        if (view instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) {
            View match=find(group.getChildAt(i),label);
            if (match!=null) return match;
        }
        return null;
    }

    private void awaitGallery(View root) throws Exception {
        for (int i=0;i<500 && find(root,"Explore")==null;i++) {
            Thread.sleep(20);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertNotNull(find(root,"Explore"));
    }

    @Test public void numericPinAndBackgroundExit() throws Exception {
        try (var controller=Robolectric.buildActivity(PrivateActivity.class).setup()) {
            PrivateActivity host=controller.get();
            View root=host.getWindow().getDecorView();
            EditText first=(EditText)find(root,"New 4-digit PIN");
            assertEquals(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD,first.getInputType());
            EditText second=(EditText)find(root,"Confirm 4-digit PIN");
            first.setText("001");
            second.setText("001");
            find(root,"Set PIN").performClick();
            assertEquals(PrivateStore.Mode.CREATE,PrivateStore.mode(host));
            first.setText("00123");
            assertEquals("0012",first.getText().toString());
            second.setText("0012");
            find(root,"Set PIN").performClick();
            awaitGallery(root);
            assertFalse(PrivateStore.oldLock(host));
            controller.pause();
            assertTrue(host.isFinishing());
            assertNull(find(root,"Explore"));
            try (PrivateStore store=PrivateStore.open(host,PrivateStore.Mode.UNLOCK,"0012".toCharArray(),null)) {
                assertThrows(IllegalArgumentException.class,() -> store.changePassword("12ab".toCharArray()));
                store.changePassword(new char[0]);
                assertEquals(PrivateStore.Mode.OPEN,PrivateStore.mode(host));
            }
        }
    }

    @Test public void oldPasswordCanMigrateWithoutLosingMedia() throws Exception {
        Context context=RuntimeEnvironment.getApplication();
        File folder=new File(context.getNoBackupFilesDir(),"gallery.private.v1");
        folder.mkdirs();
        Files.write(new File(folder,"key").toPath(),GalleryKey.wrap("old password".toCharArray(),new byte[32]));
        try (PrivateStore vault=PrivateStore.open(context,PrivateStore.Mode.UNLOCK,"old password".toCharArray(),null)) {
            vault.saveCutout(out -> CutoutPng.write(out,8,8,(y,row) -> Arrays.fill(row,-1)));
        }
        try (var controller=Robolectric.buildActivity(PrivateActivity.class).setup()) {
            PrivateActivity host=controller.get();
            View root=host.getWindow().getDecorView();
            find(root,"Use previous password or other PIN").performClick();
            ((EditText)find(root,"Previous PIN or password")).setText("old password");
            ((EditText)find(root,"New 4-digit PIN")).setText("0099");
            ((EditText)find(root,"Confirm 4-digit PIN")).setText("0099");
            find(root,"Set PIN").performClick();
            awaitGallery(root);
            try (PrivateStore vault=PrivateStore.open(host,PrivateStore.Mode.UNLOCK,"0099".toCharArray(),null)) {
                assertEquals(8,vault.decode(vault.entries()[0],128).getWidth());
            }
        }
    }

    @Test public void noPinMinimizeAndScreenOffDuringPicker() throws Exception {
        try (PrivateStore vault=PrivateStore.open(RuntimeEnvironment.getApplication(),
                PrivateStore.Mode.CREATE,new char[0],null)) {
            assertNotNull(vault);
        }
        for (boolean picker:new boolean[]{false,true}) {
            try (var controller=Robolectric.buildActivity(PrivateActivity.class).setup()) {
                PrivateActivity host=controller.get();
                View root=host.getWindow().getDecorView();
                awaitGallery(root);
                if (picker) host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT),PhotoLibrary.PICK);
                controller.pause();
                assertNull(find(root,"Explore"));
                if (picker) {
                    assertFalse(host.isFinishing());
                    host.sendBroadcast(new Intent(Intent.ACTION_SCREEN_OFF));
                    Shadows.shadowOf(Looper.getMainLooper()).idle();
                }
                assertTrue(host.isFinishing());
            }
        }
    }
}
