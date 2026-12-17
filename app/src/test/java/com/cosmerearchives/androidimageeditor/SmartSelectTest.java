package com.cosmerearchives.androidimageeditor;

import android.app.Activity;
import android.graphics.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SmartSelectTest {
    private View find(View v,String name) {
        if (v instanceof RefineView && name.equals("canvas")) return v;
        if (v instanceof Button button && name.contentEquals(button.getText())) return v;
        if (v instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) {
            View child=find(group.getChildAt(i),name);
            if (child!=null) return child;
        }
        return null;
    }

    private void await(BooleanSupplier ready) throws Exception {
        for (int i=0;i<250;i++) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if (ready.getAsBoolean()) return;
            Thread.sleep(20);
        }
        fail("Timed out waiting for the editor");
    }

    @Test public void selectRemovedShirtAndSavePrivateCopy() throws Exception {
        try (var controller=Robolectric.buildActivity(Activity.class).setup()) {
            Activity host=controller.get();
            PrivateStore vault=PrivateStore.open(host,PrivateStore.Mode.CREATE,new char[0],null);
            int shirt=0xff173b90;
            File source=vault.saveCutout(out -> CutoutPng.write(out,200,200,(y,row) -> {
                Arrays.fill(row,0xffc28349);
                if (y>=50 && y<150) Arrays.fill(row,70,130,shirt);
                row[5]=shirt;
            }));
            File automatic=vault.saveCutout(out -> CutoutPng.write(out,200,200,(y,row) -> Arrays.fill(row,0)));
            CutoutMask mask=new CutoutMask(new EdgeMatte(new int[]{0},new float[]{0},1,1),200,200);
            try (PhotoLibrary library=new PhotoLibrary(host,new LinearLayout(host),vault)) {
                library.preview(automatic,source,mask);
                find(ShadowDialog.getLatestDialog().getWindow().getDecorView(),"Refine").performClick();
                var dialog=ShadowDialog.getLatestDialog();
                assertTrue((dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE)!=0);
                View root=dialog.getWindow().getDecorView();
                RefineView editor=(RefineView)find(root,"canvas");
                await(editor::isEnabled);
                assertTrue(find(root,"Smart select").isSelected());
                for (int attempt=0;attempt<2;attempt++) {
                    for (int action : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
                        MotionEvent e=MotionEvent.obtain(0,1,action,editor.getWidth()/2f,editor.getHeight()/2f,0);
                        editor.onTouchEvent(e);
                        e.recycle();
                    }
                    await(() -> find(root,"Clear")!=null);
                    assertFalse(find(root,"Save copy").isEnabled());
                    find(root,"Restore").performClick();
                    await(() -> find(root,"Save copy").isEnabled());
                    if (attempt==0) {
                        find(root,"Undo").performClick();
                        await(editor::isEnabled);
                        assertFalse(find(root,"Save copy").isEnabled());
                    }
                }
                find(root,"Save copy").performClick();
                await(() -> !dialog.isShowing());
                assertEquals(3,vault.entries().length);
                for (File entry : vault.entries()) {
                    if (entry.equals(source) || entry.equals(automatic)) continue;
                    try (var in=vault.export(entry)) {
                        Bitmap image=BitmapFactory.decodeStream(in);
                        assertEquals(shirt,image.getPixel(75,52));
                        assertEquals(shirt,image.getPixel(120,140));
                        assertEquals(0,image.getPixel(5,100));
                        assertEquals(0,image.getPixel(135,100));
                    }
                }
            }
        }
    }
}
