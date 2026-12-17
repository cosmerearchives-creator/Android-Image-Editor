package com.cosmerearchives.androidimageeditor;

import android.app.Activity;
import android.graphics.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GalleryNavigationTest {
    @Test public void transparentMarginsOnly() {
        Bitmap image=Bitmap.createBitmap(80,80,Bitmap.Config.ARGB_8888);
        assertNull(PanelImage.content(image));
        image.setPixel(30,5,Color.WHITE);
        image.setPixel(49,64,0x01000000);
        PanelImage panel=new PanelImage(image);
        assertEquals(20,panel.bitmap.getWidth());
        assertEquals(60,panel.bitmap.getHeight());
        assertEquals(1f/3,panel.widthFraction(),.001f);
        assertEquals(80,image.getWidth());
        image.eraseColor(Color.BLACK);
        assertSame(image,new PanelImage(image).bitmap);
    }

    @Test public void questCutoutsStaySeparateAndUpright() throws Exception {
        try (var controller=Robolectric.buildActivity(Activity.class).setup()) {
            Activity host=controller.get();
            File[] files=new File[4];
            int[] colors={Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW};
            for (int i=0;i<4;i++) {
                File dir=files[i]=new File(host.getCacheDir(),"panel"+i);
                dir.mkdirs();
                try (var out=new java.io.FileOutputStream(new File(dir,"source.png"))) {
                    int color=colors[i];
                    CutoutPng.write(out,100,100,(y,row) -> {
                        Arrays.fill(row,0);
                        if (y>=10 && y<90) Arrays.fill(row,40,60,color);
                    });
                }
            }
            BatchStore.saveFlyInterval(host,0);
            Bitmap band=Bitmap.createBitmap(400,100,Bitmap.Config.ARGB_8888);
            BatchStore.drawTiles(host,files,new Canvas(band),400,100,4,1,false,true,null);
            for(int i=0;i<4;i++) {
                int center=200+(2*i-3)*14;
                assertEquals(colors[i],band.getPixel(center,5));
                assertEquals(colors[i],band.getPixel(center,94));
                assertEquals(0,band.getPixel(center+14,50));
            }
            BatchStore.saveFlyInterval(host,24);
            band.eraseColor(0);
            BatchStore.drawTiles(host,files,new Canvas(band),400,100,4,1,false,true,null);
            for(int i=0;i<4;i++) assertEquals(colors[i],band.getPixel(50+i*100,50));
        }
    }

    private void swipe(View pager,boolean left) {
        long start=android.os.SystemClock.uptimeMillis();
        assertTrue(pager.getWidth()>0);
        for(int i=0;i<=10;i++) {
            float x=(left ? .9f-.08f*i : .1f+.08f*i)*pager.getWidth();
            MotionEvent event=MotionEvent.obtain(start,start+i*16,
                    i==0 ? MotionEvent.ACTION_DOWN : i==10 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE,
                    x,pager.getHeight()/2f,0);
            pager.dispatchTouchEvent(event);
            event.recycle();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16));
        }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
        pager.computeScroll();
        pager.computeScroll();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
    }

    @Test public void swipeInPrivateOrder() throws Exception {
        try (var controller=Robolectric.buildActivity(Activity.class).setup()) {
            Activity host=controller.get();
            PrivateStore vault=PrivateStore.open(host,PrivateStore.Mode.CREATE,new char[0],null);
            File[] files=new File[3];
            for (int i=0;i<3;i++) {
                int color=Color.RED+i;
                files[i]=vault.saveCutout(out -> CutoutPng.write(out,128,128,(y,row) -> Arrays.fill(row,color)));
            }
            try (PhotoLibrary library=new PhotoLibrary(host,new LinearLayout(host),vault)) {
                library.browse(files,files[1]);
                android.app.Dialog dialog=ShadowDialog.getLatestDialog();
                assertTrue((dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE)!=0);
                ViewGroup root=dialog.findViewById(android.R.id.content);
                androidx.viewpager.widget.ViewPager pager=(androidx.viewpager.widget.ViewPager)root.getChildAt(0);
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
                assertEquals(1,pager.getCurrentItem());
                for(int target:new int[]{2,1,0}) {
                    swipe(pager,target==2);
                    assertTrue(dialog.isShowing());
                    assertEquals(target,pager.getCurrentItem());
                    FrameLayout active=pager.findViewWithTag(files[target]);
                    assertTrue(active.getChildCount()>1);
                    assertSame(files[target],active.getChildAt(0).getTag());
                }
                dialog.dismiss();
            }
        }
    }
}
