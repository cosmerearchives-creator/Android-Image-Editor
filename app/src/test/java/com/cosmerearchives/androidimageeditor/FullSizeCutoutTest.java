package com.cosmerearchives.androidimageeditor;

import android.graphics.*;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35,shadows=FullSizeCutoutTest.Regions.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FullSizeCutoutTest {
    // Robolectric's stock region decoder always returns blank bitmaps. Use native
    // BitmapFactory for real input pixels and honor the requested strip coordinates.
    @Implements(BitmapRegionDecoder.class)
    public static class Regions {
        private Bitmap image;

        @Implementation protected static BitmapRegionDecoder newInstance(InputStream in,boolean shareable) {
            BitmapRegionDecoder decoder=org.robolectric.shadow.api.Shadow.newInstanceOf(BitmapRegionDecoder.class);
            Regions state=org.robolectric.shadow.api.Shadow.extract(decoder);
            state.image=BitmapFactory.decodeStream(in);
            return decoder;
        }

        @Implementation protected Bitmap decodeRegion(Rect rect,BitmapFactory.Options options) {
            return Bitmap.createBitmap(image,rect.left,rect.top,rect.width(),rect.height());
        }

        @Implementation protected void recycle() { image.recycle(); }
    }

    @Test public void editorMapsLetterboxedTouchesToThePhoto() {
        var context=RuntimeEnvironment.getApplication();
        java.util.List<float[]> marks=new java.util.ArrayList<>();
        RefineView view=new RefineView(context,(mode,xy,radius) -> marks.add(xy));
        Bitmap image=Bitmap.createBitmap(400,200,Bitmap.Config.ARGB_8888);
        view.display(image,image);
        view.layout(0,0,800,800);
        for (float y : new float[]{30,400}) {
            for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP}) {
                android.view.MotionEvent event=android.view.MotionEvent.obtain(0,1,action,300,y,0);
                view.onTouchEvent(event);
                event.recycle();
            }
        }
        assertEquals(1,marks.size());
        assertArrayEquals(new float[]{150,100},marks.get(0),.001f);
        image.recycle();
    }

    @Test public void publicEditsKeepSourceDimensionsColorAndAlpha() throws Exception {
        int w=723,h=409;
        ByteArrayOutputStream source=new ByteArrayOutputStream();
        CutoutPng.write(source,w,h,(y,row) -> {
            Arrays.fill(row,0xffb34463);
            row[0]=0x80ff0000;
        });
        byte[] png=source.toByteArray();
        var context=RuntimeEnvironment.getApplication();
        try (BackgroundRemoval tool=new BackgroundRemoval(context,new AtomicBoolean())) {
            CutoutMask mask=new CutoutMask(new EdgeMatte(new int[]{0},new float[]{1},1,1),w,h);
            mask.edits.add(new CutoutMask.Stroke(CutoutMask.Tool.ERASE,new float[]{200,200,500,200},50));
            mask.edits.add(new CutoutMask.Stroke(CutoutMask.Tool.RESTORE,new float[]{300,200},15));
            File result=tool.save(() -> new ByteArrayInputStream(png),null,mask);
            Bitmap image=BitmapFactory.decodeFile(new File(result,"original").getPath());
            assertEquals(w,image.getWidth());
            assertEquals(h,image.getHeight());
            assertEquals(0x80ff0000,image.getPixel(0,200));
            assertEquals(0xffb34463,image.getPixel(300,200));
            assertEquals(0,image.getPixel(400,200));
            image.recycle();
        }
    }

    @Test public void encryptedLargePhotoUsesOriginalPixelsAcrossStrips() throws Exception {
        int w=6011,h=5401;
        ByteArrayOutputStream source=new ByteArrayOutputStream();
        CutoutPng.write(source,w,h,(y,row) -> Arrays.fill(row,0xff245600|(y&255)));
        byte[] png=source.toByteArray();
        var context=RuntimeEnvironment.getApplication();
        try (PrivateStore vault=PrivateStore.open(context,PrivateStore.Mode.CREATE,new char[0],null);
             BackgroundRemoval tool=new BackgroundRemoval(context,new AtomicBoolean())) {
            File original=vault.saveCutout(out -> out.write(png));
            CutoutMask mask=new CutoutMask(new EdgeMatte(new int[]{0},new float[]{1},1,1),600,540);
            mask.edits.add(new CutoutMask.Stroke(CutoutMask.Tool.ERASE,new float[]{300,270},40));
            File result=tool.save(() -> vault.export(original),vault,mask);
            try (InputStream in=vault.export(result)) {
                Bitmap decoded=BitmapFactory.decodeStream(in);
                assertEquals(w,decoded.getWidth());
                assertEquals(h,decoded.getHeight());
                for (int y=0;y<h;y++) assertEquals(0xff245600|(y&255),decoded.getPixel(0,y));
                assertEquals(0,decoded.getPixel(w/2,h/2));
                decoded.recycle();
            }
            try (InputStream in=vault.export(original)) { assertArrayEquals(png,in.readAllBytes()); }
        }
    }
}
