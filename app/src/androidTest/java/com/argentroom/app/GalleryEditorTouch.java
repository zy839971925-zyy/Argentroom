/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import java.util.List;

/** Eligibility for physical taps on the three explicit editor controls. No default coordinates. */
final class GalleryEditorTouch {
    static final String TAB = "ar_composition_tab";
    static final String ROTATE = "ar_composition_rotate";
    static final String SAVE = "ar_editor_export";
    static final String PANEL = "ar_composition_scroll";
    private GalleryEditorTouch() {}

    static final class Proof {
        final GalleryExportSurface.Mark button, window, panel;

        Proof(GalleryExportSurface.Mark button, GalleryExportSurface.Mark window,
              GalleryExportSurface.Mark panel) {
            this.button = button;
            this.window = window;
            this.panel = panel;
        }

        int x() { return button.left + (button.right - button.left) / 2; }
        int y() { return button.top + (button.bottom - button.top) / 2; }

        boolean unchanged(Proof next, boolean sameNode) {
            return sameNode && next != null && sameRect(button, next.button)
                    && sameRect(window, next.window) && sameRect(panel, next.panel);
        }
    }

    private static boolean sameRect(GalleryExportSurface.Mark a, GalleryExportSurface.Mark b) {
        return a == null ? b == null : b != null
                && a.id.equals(b.id) && a.window == b.window
                && a.left == b.left && a.top == b.top && a.right == b.right && a.bottom == b.bottom;
    }

    static Proof match(List<GalleryExportSurface.Mark> marks, String id, String app,
                       GalleryExportSurface.Mark window) {
        if (!(TAB.equals(id) || ROTATE.equals(id) || SAVE.equals(id)) || !window.owner.equals(app)) return null;
        int selected = GalleryExportSurface.unique(marks, id, window.window, app);
        if (selected < 0) return null;
        GalleryExportSurface.Mark button = marks.get(selected);
        if (!button.clickable || !button.enabled || !button.within(window)
                || button.right - button.left < 24 || button.bottom - button.top < 24) return null;
        GalleryExportSurface.Mark panel = null;
        if (ROTATE.equals(id)) {
            int viewport = GalleryExportSurface.unique(marks, PANEL, window.window, app);
            if (viewport < 0) return null;
            panel = marks.get(viewport);
            if (!panel.within(window) || !button.within(panel)) return null;
        }
        return new Proof(button, window, panel);
    }
}
