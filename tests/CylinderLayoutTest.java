package com.cosmerearchives.androidimageeditor;

public final class CylinderLayoutTest {
    public static void main(String[] args) {
        for (int size : new int[]{1, 2, 3, 7, 8, 9, 33, 96, 999}) {
            for (int density = 1; density <= 8; density++) {
                CylinderLayout layout = new CylinderLayout(size, density);
                int expected = 0;
                for (int r = 0; r < layout.rows; r++) {
                    for (int c = 0; c < layout.columns; c++) {
                        int index = layout.index(r, c);
                        if (index >= 0 && index != expected++) throw new AssertionError("Tile order");
                        double yaw = 2 * Math.PI * c / layout.columns;
                        if (Math.abs(layout.angle(c, yaw - 2 * Math.PI)) > 1e-9)
                            throw new AssertionError("Wraparound");
                    }
                }
                if (expected != size || layout.index(0, 0) != 0) throw new AssertionError("Missing tile");
            }
        }
        System.out.println("Cylinder layout checks passed");
    }
}
