package com.cosmerearchives.androidimageeditor;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.TextView;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PrivateExploreTest {
    private View find(View v,String name) {
        if (v instanceof TextView tv && name.contentEquals(tv.getText())) return v;
        if (v instanceof CylinderView && name.equals("cylinder")) return v;
        if (v instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) {
            View child=find(group.getChildAt(i),name);
            if (child!=null) return child;
        }
        return null;
    }

    private void seedGallery() throws Exception {
        try (PrivateStore store=PrivateStore.open(RuntimeEnvironment.getApplication(),
                PrivateStore.Mode.CREATE,new char[0],null)) {
            // Noisy pixels keep encrypted PNGs large even with compression.
            Bitmap bitmap=Bitmap.createBitmap(2048,2048,Bitmap.Config.ARGB_8888);
            int[] row=new int[2048];
            Random random=new Random(781);
            for (int y=0;y<2048;y++) {
                for (int x=0;x<2048;x++) row[x]=random.nextInt() | 0xff000000;
                bitmap.setPixels(row,0,2048,0,y,2048,1);
            }
            Canvas canvas=new Canvas(bitmap);
            android.graphics.Paint paint=new android.graphics.Paint();
            paint.setColor(Color.RED);
            canvas.drawRect(924,924,1124,1124,paint);
            for (int i=0;i<12;i++) {
                bitmap.setPixel(0,0,Color.BLUE+i);
                assertTrue(store.saveCutout(bitmap).length()>(1L<<20));
            }
            bitmap.recycle();
        }
    }

    @Test public void exploreWhilePrivateThumbnailsLoad() throws Exception {
        seedGallery();
        // An uncaught exception on a loader thread kills Android but can escape JUnit.
        AtomicReference<Throwable> failure=new AtomicReference<>();
        var previous=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t,e) -> failure.compareAndSet(null,e));
        try (var controller=Robolectric.buildActivity(PrivateActivity.class).setup()) {
            PrivateActivity host=controller.get();
            View root=host.getWindow().getDecorView();
            for (int i=0;i<250 && find(root,"Explore")==null;i++) {
                Thread.sleep(20);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
            }
            assertNotNull(find(root,"Explore"));
            find(root,"Explore").performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            CylinderView view=(CylinderView)find(root,"cylinder");
            assertNotNull(view);
            Bitmap target=Bitmap.createBitmap(800,800,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(target);
            view.layout(0,0,800,800);
            // Twelve stills occupy two rows. Sample the upper row, above the center gap.
            int upperY=Math.round(400-800*.88f*(float)Math.tan(Math.PI/8));
            for (int i=0;i<250;i++) {
                view.draw(canvas);
                if (target.getPixel(400,upperY)==Color.RED && target.getPixel(20,upperY)!=0xff080b13) break;
                Thread.sleep(20);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
            }
            assertEquals(Color.RED,target.getPixel(400,upperY));
            assertNotEquals(0xff080b13,target.getPixel(20,upperY));
            assertFalse(host.isFinishing());
            assertTrue((host.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE)!=0);
            find(root,"Library").performClick();
            assertNotNull(find(root,"Private"));
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }
        if (failure.get()!=null) throw new AssertionError(failure.get());
    }
}
