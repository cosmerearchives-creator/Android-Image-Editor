package com.cosmerearchives.androidimageeditor;

import java.util.*;

/** Edits stay in preview coordinates. Reevaluate them against each original-resolution scanline. */
final class CutoutMask {
    enum Tool { RESTORE, ERASE, RECHECK, SMART }

    static final class Stroke {
        final Tool tool;
        final float[] xy;
        final float radius;
        final EdgeMatte detail;
        final SmartSelection selection;
        final int left,top,width,height;

        Stroke(Tool tool,float[] points,float radius) {
            this(tool,points,radius,null,0,0,0,0);
        }

        Stroke(Tool tool,float[] points,float radius,EdgeMatte detail,int left,int top,int w,int h) {
            this(tool,points,radius,detail,left,top,w,h,null);
        }

        Stroke(Tool tool,SmartSelection selection) {
            this(tool,null,0,null,0,0,0,0,selection);
        }

        private Stroke(Tool tool,float[] points,float radius,EdgeMatte detail,int left,int top,
                       int w,int h,SmartSelection selection) {
            this.selection=selection;
            this.tool=tool;
            this.xy=points;
            this.radius=radius;
            this.detail=detail;
            this.left=left;
            this.top=top;
            width=w;
            height=h;
        }

        void paint(float[] alpha,int[] row,float step,float y) {
            if (selection!=null) {
                selection.paint(alpha,step,y,tool==Tool.RESTORE);
                return;
            }
            for (int i=0;i<xy.length;i+=2) {
                int j=Math.max(0,i-2);
                float x0=xy[j],y0=xy[j+1],x1=xy[i],y1=xy[i+1];
                if (y<Math.min(y0,y1)-radius || y>Math.max(y0,y1)+radius) continue;
                float dx=x1-x0,dy=y1-y0,length=dx*dx+dy*dy;
                int start=Math.max(0,(int)((Math.min(x0,x1)-radius)/step));
                int end=Math.min(row.length,(int)((Math.max(x0,x1)+radius)/step)+1);
                for (int k=start;k<end;k++) {
                    float x=(k+.5f)*step;
                    float t=length==0 ? 0 : Math.max(0,Math.min(1,((x-x0)*dx+(y-y0)*dy)/length));
                    float a=x-x0-t*dx,b=y-y0-t*dy;
                    float d2=a*a+b*b;
                    if (d2>=radius*radius) continue;
                    float fade=detail==null ? .12f : .35f;
                    float weight=Math.min(1,(1-(float)Math.sqrt(d2)/radius)/fade);
                    float target=tool==Tool.RESTORE ? 1 : 0;
                    if (detail!=null) target=detail.coverage((x-left)/width,(y-top)/height,row[k]);
                    alpha[k]+=(target-alpha[k])*weight;
                }
            }
        }
    }

    private final EdgeMatte base;
    final int width,height;
    final List<Stroke> edits=new ArrayList<>();

    CutoutMask(EdgeMatte base,int width,int height) {
        this.base=base;
        this.width=width;
        this.height=height;
    }

    CutoutMask(CutoutMask other) {
        this(other.base,other.width,other.height);
        edits.addAll(other.edits);
    }

    void apply(int[] row,int y,int h,float[] alpha) {
        if (edits.isEmpty()) {
            base.apply(row,y,h);
            return;
        }
        float v=(y+.5f)/h;
        for (int x=0;x<row.length;x++) alpha[x]=base.coverage((x+.5f)/row.length,v,row[x]);
        for (Stroke edit : edits) edit.paint(alpha,row,(float)width/row.length,v*height);
        for (int x=0;x<row.length;x++) {
            int opacity=Math.round((row[x]>>>24)*alpha[x]);
            row[x]=opacity==0 ? 0 : (opacity<<24)|(row[x]&0xffffff);
        }
    }
}
