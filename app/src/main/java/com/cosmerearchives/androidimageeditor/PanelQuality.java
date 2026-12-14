package com.cosmerearchives.androidimageeditor;

final class PanelQuality {
    // Stable size buckets avoid a new decode for every pinch event.
    static int target(float pixels, int visible, long budget) {
        int edge = 2048;
        while (edge > 32 && (edge / 2 >= pixels ||
                4L * edge * edge * visible > budget)) edge /= 2;
        return edge;
    }

    // Leave at least the requested detail, then scale the last fraction at decode time.
    static int sample(int edge, int target) {
        int sample = 1;
        while (edge / (2*sample) >= target && sample < (1<<24)) sample *= 2;
        return sample;
    }
}
