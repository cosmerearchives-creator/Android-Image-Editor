package com.cosmerearchives.androidimageeditor;

public final class CylinderLayoutTest {
    public static void main(String[] args) {
        for (int size : new int[]{1, 2, 3, 7, 8, 9, 33, 96, 999}) {
            for (int density = 1; density <= 8; density++) {
                CylinderLayout layout = new CylinderLayout(size, density);
                float[] widths=new float[size];
                layout.arrange(widths);
                int expected = 0;
                for (int r = 0; r < layout.rows; r++) {
                    for (int c = 0; c < layout.columns; c++) {
                        int index = layout.index(r, c);
                        if (index >= 0 && (index != expected++ || Math.abs(layout.panelAngle(index,2*Math.PI*c/layout.columns))>1e-8)) throw new AssertionError("Tile order");
                        double yaw = 2 * Math.PI * c / layout.columns;
                        if (Math.abs(layout.angle(c, yaw - 2 * Math.PI)) > 1e-9)
                            throw new AssertionError("Wraparound");
                    }
                }
                for (int i=0;i<size;i++) widths[i]=i%3==2 ? 0 : .25f+.21f*(i%2);
                layout.arrange(widths);
                float half=(float)Math.tan(Math.PI/layout.columns);
                float[] fit=new float[2];
                for (int i=0;i<size;i++) {
                    int start=i/layout.columns*layout.columns;
                    int next=i+1<Math.min(size,start+layout.columns) ? i+1 : start;
                    double delta=layout.panelAngle(next,layout.panelAngle(i,0));
                    if (delta<=0) delta+=2*Math.PI;
                    float w=widths[i]==0 ? 1 : widths[i];
                    float other=widths[next]==0 ? 1 : widths[next];
                    if (delta+1e-6<Math.atan(w*half)+Math.atan(other*half))
                        throw new AssertionError("Panels overlap at "+i);
                    if (i==0 && size>1 && delta>=2*Math.PI/layout.columns)
                        throw new AssertionError("Cutouts still have square slots");
                    for (float pan:new float[]{-half*layout.rows,0,half*layout.rows}) {
                        layout.fit(i,w,1,pan,.02f,fit);
                        float center=(2*(i/layout.columns)+1-layout.rows)*half-pan;
                        if (!(fit[1]>0)) throw new AssertionError("Inverted panel");
                        for (int side:new int[]{-1,1}) for (int edge:new int[]{0,1}) {
                            double y=(fit[0]+side*fit[1])*Math.cos(Math.atan(edge*w*fit[1]));
                            if (Math.abs(y-center)>half+1e-5) throw new AssertionError("Row overlap");
                        }
                    }
                }
                if (expected != size || layout.index(0, 0) != 0) throw new AssertionError("Missing tile");
            }
        }
        long budget = 48L << 20;
        if (PanelQuality.target(1800,1,budget)!=2048 || PanelQuality.target(810,6,budget)!=1024)
            throw new AssertionError("Zoom resolution");
        for (int n : new int[]{1, 3, 9, 16, 75, 500}) {
            int target = PanelQuality.target(1800,n,budget);
            if (4L*target*target*n > budget) throw new AssertionError("Cache budget");
            for (int edge : new int[]{64, 413, 1000, 1025, 1600, 2048}) {
                int sample = PanelQuality.sample(edge,target);
                if (edge/sample < Math.min(edge,target)) throw new AssertionError("Lost detail");
            }
        }
        System.out.println("Cylinder layout and resolution checks passed");
    }
}
