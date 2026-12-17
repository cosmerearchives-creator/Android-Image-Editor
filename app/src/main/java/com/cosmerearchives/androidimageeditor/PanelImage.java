package com.cosmerearchives.androidimageeditor;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.widget.ImageView;

/** Display-only crop. Preserve every nonzero alpha pixel, including fine hair and shadows. */
final class PanelImage {
    final Bitmap bitmap;
    final boolean transparent;

    PanelImage(Bitmap image) {
        Rect bounds=content(image);
        transparent=bounds!=null;
        bitmap=bounds==null ? image : Bitmap.createBitmap(image,bounds.left,bounds.top,
                bounds.width(),bounds.height());
    }

    static Rect content(Bitmap image) {
        if (image==null || !image.hasAlpha()) return null;
        int w=image.getWidth(),h=image.getHeight();
        int l=w,t=h,r=0,b=0;
        int[] row=new int[w];
        boolean clear=false;
        for (int y=0;y<h;y++) {
            image.getPixels(row,0,w,0,y,w,1);
            int first=0,last=w-1;
            while (first<w && (row[first]>>>24)==0) first++;
            if (first==w) { clear=true; continue; }
            while ((row[last]>>>24)==0) last--;
            if (first!=0 || last!=w-1) clear=true;
            l=Math.min(l,first);
            r=Math.max(r,last+1);
            t=Math.min(t,y);
            b=y+1;
        }
        return clear && r>l ? new Rect(l,t,r,b) : null;
    }

    float widthFraction() {
        return transparent ? Math.min(1f,(float)bitmap.getWidth()/bitmap.getHeight()) : 0;
    }

    void show(ImageView tile) {
        tile.setScaleType(transparent ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        tile.setImageBitmap(bitmap);
    }
}
