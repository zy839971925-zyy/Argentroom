/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import java.util.List;

/** Eligibility for the explicit editor controls and a real Composition panel. No default coordinates. */
final class GalleryEditorTouch {
    static final String TAB = "ar_composition_tab";
    static final String ROTATE = "ar_composition_rotate";
    static final String SAVE = "ar_editor_export";
    static final String PANEL = "ar_composition_scroll";
    static final String HEADING = "composition-heading";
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

    static boolean compositionPanel(GalleryExportSurface.Mark scroller, GalleryExportSurface.Mark heading,
                                    GalleryExportSurface.Mark window, String app) {
        if (scroller == null || heading == null || !PANEL.equals(scroller.id) || !heading.visible
                || !scroller.visible || heading.clickable || !heading.within(window) || !scroller.within(window)
                || !GalleryExportSurface.sameWindow(window.window, heading.window, heading.owner, app)
                || !GalleryExportSurface.sameWindow(window.window, scroller.window, scroller.owner, app)) {
            return false;
        }
        // The translated heading is in the panel's fixed chrome just above
        // its tagged scroll content; the tab label below the pane is not it.
        long cx = (long) heading.left + heading.right;
        long gap = (long) scroller.top - heading.bottom;
        return cx >= 2L * scroller.left && cx < 2L * scroller.right && gap >= 0
                && gap <= 3L * (heading.bottom - heading.top);
    }

    static boolean compositionVisible(List<GalleryExportSurface.Mark> marks,
                                      GalleryExportSurface.Mark window, String app) {
        Proof rotation = match(marks, ROTATE, app, window);
        if (rotation == null) return false;
        int headings = 0;
        for (GalleryExportSurface.Mark mark : marks) {
            if (HEADING.equals(mark.id) && compositionPanel(rotation.panel, mark, window, app)) {
                headings++;
            }
        }
        return headings == 1;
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
