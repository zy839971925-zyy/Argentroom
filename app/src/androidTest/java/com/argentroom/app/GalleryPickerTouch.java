/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import java.util.Arrays;

/** Strict eligibility for one real touch on the only photo in the disposable gallery. */
final class GalleryPickerTouch {
    private GalleryPickerTouch() {}

    static final class Proof {
        final int window;
        final boolean soleVisiblePhoto, selected, confirmationPresent, unobscured;
        private final int[] thumbnail, owner, viewport;

        Proof(int window, boolean soleVisiblePhoto, boolean selected, boolean confirmationPresent,
              boolean unobscured, int[] thumbnail, int[] owner, int[] viewport) {
            this.window = window;
            this.soleVisiblePhoto = soleVisiblePhoto;
            this.selected = selected;
            this.confirmationPresent = confirmationPresent;
            this.unobscured = unobscured;
            this.thumbnail = thumbnail.clone();
            this.owner = owner.clone();
            this.viewport = viewport.clone();
        }

        int x() { return thumbnail[0] + (thumbnail[2] - thumbnail[0]) / 2; }
        int y() { return thumbnail[1] + (thumbnail[3] - thumbnail[1]) / 2; }

        boolean available() {
            return window >= 0 && soleVisiblePhoto && !selected && unobscured
                    && thumbnail[2] - thumbnail[0] >= 24 && thumbnail[3] - thumbnail[1] >= 24
                    && inside(owner, x(), y()) && inside(viewport, x(), y());
        }

        private boolean safeForTouch() {
            return available() && !confirmationPresent;
        }

        /** sameNodes is Android's source/window ID equality for both thumbnail and owner. */
        boolean unchanged(Proof other, boolean sameNodes) {
            return sameNodes && other != null && safeForTouch() && other.safeForTouch() && window == other.window
                    && Arrays.equals(thumbnail, other.thumbnail) && Arrays.equals(owner, other.owner)
                    && Arrays.equals(viewport, other.viewport);
        }
    }

    private static boolean inside(int[] rect, int x, int y) {
        return rect[0] <= x && x < rect[2] && rect[1] <= y && y < rect[3];
    }
}
