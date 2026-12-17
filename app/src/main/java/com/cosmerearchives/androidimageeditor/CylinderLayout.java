package com.cosmerearchives.androidimageeditor;

/** Spread sparse rows around the ring without duplicating the source photos. */
final class CylinderLayout {
    final int columns, rows;
    private final int count;
    private final double[] centers,angles;
    private final float half;

    CylinderLayout(int count, int density) {
        this.count = count;
        columns = Math.max(8, (int)Math.ceil(Math.sqrt((double)count * density)));
        rows = (count + columns - 1) / columns;
        centers=new double[count];
        angles=new double[count];
        half=(float)Math.tan(Math.PI/columns);
    }

    // Use angular half-widths. Adjacent panel edges meet at most at the slot
    // boundary, including across the seam. Leave any unused arc behind the viewer.
    void arrange(float[] widths) {
        double pitch=2*Math.PI/columns;
        for (int start=0;start<count;start+=columns) {
            int n=Math.min(columns,count-start);
            boolean compact=false;
            for (int i=start;i<start+n;i++) {
                compact|=widths[i]>0;
                angles[i]=widths[i]>0 ? Math.atan(half*Math.min(1,widths[i])) : pitch/2;
            }
            if (!compact) {
                for (int i=0;i<n;i++) centers[start+i]=pitch*((i*columns+n-1)/n);
                continue;
            }
            centers[start]=0;
            for (int i=1;i<=n/2;i++) {
                int k=start+i;
                centers[k]=centers[k-1]+angles[k-1]+angles[k];
            }
            int next=start;
            for (int i=n-1;i>n/2;i--) {
                int k=start+i;
                centers[k]=centers[next]-angles[next]-angles[k];
                next=k;
            }
        }
    }

    double panelAngle(int index,double yaw) {
        return Math.IEEEremainder(centers[index]-yaw,2*Math.PI);
    }

    // Keep the projected top and bottom inside the row even when neighboring
    // rows have different panel angles. A single scale preserves the aspect ratio.
    void fit(int index,float width,float height,float vertical,float gap,float[] result) {
        float center=(2*(index/columns)+1-rows)*half-vertical;
        float cosine=(float)Math.cos(angles[index]);
        float low=center-half,high=center+half;
        float top=Math.max(low,low/cosine),bottom=Math.min(high,high/cosine);
        float maxWidth=(float)Math.tan(angles[index]);
        result[0]=(bottom+top)*.5f;
        result[1]=(1-2*gap)*Math.min(maxWidth/width,(bottom-top)*.5f/height);
    }

    double angle(int column, double yaw) {
        return Math.IEEEremainder(2 * Math.PI * column / columns - yaw, 2 * Math.PI);
    }

    int index(int row, int column) {
        int start = row * columns;
        int size = Math.min(columns, count - start);
        int slot = column * size / columns;
        return (slot * columns + size - 1) / size == column ? start + slot : -1;
    }
}
