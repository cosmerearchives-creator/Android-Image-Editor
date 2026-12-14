package com.cosmerearchives.androidimageeditor;

/** Spread sparse rows around the ring without duplicating the source photos. */
final class CylinderLayout {
    final int columns, rows;
    private final int count;

    CylinderLayout(int count, int density) {
        this.count = count;
        columns = Math.max(8, (int)Math.ceil(Math.sqrt((double)count * density)));
        rows = (count + columns - 1) / columns;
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
