package com.cosmerearchives.androidimageeditor;

import java.util.BitSet;
import java.util.concurrent.CancellationException;

/** Connected selection from the original colors and current cutout opacity. */
final class SmartSelection {
    private final int width,height;
    private final BitSet selected;
    private int left,right,top,bottom;

    private SmartSelection(int w,int h) {
        width=w;
        height=h;
        selected=new BitSet(w*h);
        left=w;
        top=h;
    }

    // Compare chroma separately so shadows in fabric can stay connected.
    private static int difference(int p,int q) {
        int r=((p>>16)&255)-((q>>16)&255);
        int g=((p>>8)&255)-((q>>8)&255);
        int b=(p&255)-(q&255);
        int luma=(r+2*g+b)/4;
        int warmth=(r-b)/2,green=(2*g-r-b)/4;
        return luma*luma+3*(warmth*warmth+green*green);
    }

    static SmartSelection find(int[] original,byte[] coverage,int w,int h,int x,int y,int range) {
        if (x<0 || x>=w || y<0 || y>=h) return null;
        int seed=y*w+x;
        if ((original[seed]>>>24)==0) return null;
        SmartSelection region=new SmartSelection(w,h);
        int[] queue=new int[original.length];
        int reach=8+range*6/5,edge=6+range*2/3;
        int start=0,end=1;
        queue[0]=seed;
        region.selected.set(seed);
        int[] steps={-1,1,-w,w};
        while (start<end) {
            if ((start&4095)==0 && Thread.currentThread().isInterrupted()) throw new CancellationException();
            int p=queue[start++],px=p%w,py=p/w;
            region.left=Math.min(region.left,px);
            region.right=Math.max(region.right,px);
            region.top=Math.min(region.top,py);
            region.bottom=Math.max(region.bottom,py);
            for (int i=0;i<4;i++) {
                if ((i==0 && px==0) || (i==1 && px==w-1)) continue;
                int q=p+steps[i];
                if (q<0 || q>=original.length || region.selected.get(q) || original[q]>>>24==0) continue;
                // Never jump between fully kept and removed regions even if colors match.
                if (Math.abs((coverage[q]&255)-(coverage[seed]&255))>70+range) continue;
                if (difference(original[q],original[seed])>reach*reach ||
                        difference(original[q],original[p])>edge*edge) continue;
                region.selected.set(q);
                queue[end++]=q;
            }
        }
        return region;
    }

    boolean contains(int x,int y) {
        return x>=0 && x<width && y>=0 && y<height && selected.get(y*width+x);
    }

    void highlight(int[] pixels) {
        for (int i=selected.nextSetBit(0);i>=0;i=selected.nextSetBit(i+1)) {
            int x=i%width,y=i/width;
            boolean inside=contains(x-1,y) && contains(x+1,y) && contains(x,y-1) && contains(x,y+1);
            pixels[i]=inside ? 0x8800daca : 0xffbffff7;
        }
    }

    // Scale the selection, preserving the RGB and existing alpha of original pixels.
    void paint(float[] alpha,float step,float y,boolean restore) {
        if (y<top-.5f || y>bottom+1.5f) return;
        float v=Math.max(0,Math.min(height-1,y-.5f));
        int a=(int)v,b=Math.min(height-1,a+1);
        int end=Math.min(alpha.length,(int)((right+2)/step)+1);
        for (int k=Math.max(0,(int)((left-1)/step));k<end;k++) {
            float u=Math.max(0,Math.min(width-1,(k+.5f)*step-.5f));
            int l=(int)u,r=Math.min(width-1,l+1);
            float weight=span(a,l,r,u-l)*(1-(v-a))+span(b,l,r,u-l)*(v-a);
            alpha[k]+=((restore ? 1f : 0f)-alpha[k])*weight;
        }
    }

    private float span(int row,int l,int r,float f) {
        return (selected.get(row*width+l) ? 1-f : 0)+(selected.get(row*width+r) ? f : 0);
    }
}
