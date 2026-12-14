package com.cosmerearchives.androidimageeditor;

/** Fit a local RGB-to-alpha model at mask resolution, then evaluate on original pixels. */
final class EdgeMatte {
    private final int width,height;
    private final float[] coefficients;

    EdgeMatte(int[] image,float[] mask,int w,int h) {
        width=w;
        height=h;
        coefficients=new float[4*w*h];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++){
            int i=y*w+x;
            float a=mask[i];
            int k=i*4;
            coefficients[k+3]=a;
            if(a<.015f || a>.985f) continue;
            float r=0,g=0,b=0,m=0,rr=0,rm=0,gm=0,bm=0;
            int n=0;
            for(int v=Math.max(0,y-2);v<=Math.min(h-1,y+2);v++){
                for(int u=Math.max(0,x-2);u<=Math.min(w-1,x+2);u++){
                    int j=v*w+u,p=image[j];
                    float red=(p>>16)&255,green=(p>>8)&255,blue=p&255;
                    r+=red; g+=green; b+=blue; m+=mask[j]; n++;
                    rr+=red*red+green*green+blue*blue;
                    rm+=red*mask[j]; gm+=green*mask[j]; bm+=blue*mask[j];
                }
            }
            float factor=1f/Math.max(1,rr-(r*r+g*g+b*b)/n+180*n);
            float cr=(rm-r*m/n)*factor,cg=(gm-g*m/n)*factor,cb=(bm-b*m/n)*factor;
            coefficients[k]=cr;
            coefficients[k+1]=cg;
            coefficients[k+2]=cb;
            coefficients[k+3]=.25f*a+(.75f*m-cr*r-cg*g-cb*b)/n;
        }
    }

    private float alpha(int i,int pixel) {
        float[] c=coefficients;
        return c[i]*((pixel>>16)&255)+c[i+1]*((pixel>>8)&255)+c[i+2]*(pixel&255)+c[i+3];
    }

    float coverage(float x,float y,int pixel) {
        float v=Math.min(height-1,Math.max(0,y*height-.5f));
        int top=(int)v,bottom=Math.min(height-1,top+1);
        float fy=v-top;
        float u=Math.min(width-1,Math.max(0,x*width-.5f));
        int left=(int)u,right=Math.min(width-1,left+1);
        float fx=u-left;
        int tl=(top*width+left)*4,tr=(top*width+right)*4;
        int bl=(bottom*width+left)*4,br=(bottom*width+right)*4;
        float a=(alpha(tl,pixel)*(1-fx)+alpha(tr,pixel)*fx)*(1-fy)
                +(alpha(bl,pixel)*(1-fx)+alpha(br,pixel)*fx)*fy;
        return Math.max(0,Math.min(1,(a-.025f)/.95f));
    }

    void apply(int[] row,int y,int h) {
        for (int x=0;x<row.length;x++) {
            int p=row[x];
            int opacity=Math.round((p>>>24)*coverage((x+.5f)/row.length,(y+.5f)/h,p));
            row[x]=opacity==0 ? 0 : (opacity<<24)|(p&0xffffff);
        }
    }
}
