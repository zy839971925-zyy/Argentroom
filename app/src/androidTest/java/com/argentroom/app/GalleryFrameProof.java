/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import java.util.Arrays;

/** Geometry/photometric witness for the shell-owned synthetic chart; Android-independent. */
final class GalleryFrameProof {
    static final int W = 1280, H = 768;
    private GalleryFrameProof() {}
    static void dimensions(int w, int h) {
        if (w != H || h != W) throw new AssertionError("Expected baked clockwise raster " +
                H+"x"+W+", got "+w+"x"+h);
    }
    static void quadrants(int[] means) {
        if (!(means.length == 4 && means[1]+3 < means[3] && means[3]+3 < means[0] && means[0]+3 < means[2]))
            throw new AssertionError("Wrong rotation or wrong asset: "+Arrays.toString(means));
    }
}
