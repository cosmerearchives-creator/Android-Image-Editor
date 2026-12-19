package com.cosmerearchives.androidimageeditor;

import android.app.Activity;
import android.graphics.*;
import android.os.Looper;
import java.io.File;
import java.time.Duration;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PhoneFlightTest {
    @Test public void concurrentFlightsStayInCylinderSpace() throws Exception {
        try (var controller=Robolectric.buildActivity(Activity.class).setup()) {
            Activity host=controller.get();
            Bitmap image=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);
            image.eraseColor(Color.RED);
            File[] tiles=new File[8];
            Map<File,Float> widths=new HashMap<>();
            for (int i=0;i<8;i++) {
                tiles[i]=new File(host.getCacheDir(),"tile"+i);
                widths.put(tiles[i],0f);
            }
            CylinderView view=new CylinderView(host,tiles,ignored -> {},(file,target) -> image,null,null,widths);
            host.setContentView(view);
            controller.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Bitmap frame=Bitmap.createBitmap(800,800,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(frame);
            view.layout(0,0,800,800);
            for(int i=0;i<100;i++) {
                view.draw(canvas);
                if (frame.getPixel(400,400)==Color.RED) break;
                Thread.sleep(10);
                Shadows.shadowOf(Looper.getMainLooper()).idle();
            }
            assertEquals(Color.RED,frame.getPixel(400,400));
            view.setInterval(1);
            List<?> flights=ReflectionHelpers.getField(view,"flights");
            for(int i=1;i<=4;i++) {
                ShadowSystemClock.advanceBy(Duration.ofSeconds(1));
                view.draw(canvas);
                assertEquals(i,flights.size());
            }
            // Draw only the moving layer. Turning around should reveal empty space.
            for (double yaw : new double[]{0,Math.PI}) {
                ReflectionHelpers.setField(view,"yaw",yaw);
                frame.eraseColor(Color.TRANSPARENT);
                ReflectionHelpers.callInstanceMethod(view,"drawFlights",
                        ReflectionHelpers.ClassParameter.from(Canvas.class,canvas),
                        ReflectionHelpers.ClassParameter.from(float.class,0f),
                        ReflectionHelpers.ClassParameter.from(float.class,0f),
                        ReflectionHelpers.ClassParameter.from(long.class,android.os.SystemClock.uptimeMillis()));
                assertEquals(yaw==0 ? Color.RED : 0,frame.getPixel(400,400));
            }
            view.setInterval(0);
            assertTrue(flights.isEmpty());
        }
    }
}
