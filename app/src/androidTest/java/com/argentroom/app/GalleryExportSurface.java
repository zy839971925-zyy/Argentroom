/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** What the fresh export form looks like in one Android window, independent of A11y parenting. */
final class GalleryExportSurface {
    static final String OPTIONS = "ar_export_options_scroll";
    static final String SIZE = "ar_export_size_summary";
    static final String FAST = "ar_export_route_fast";
    static final String EXACT = "ar_export_route_exact";
    static final String CONFIRM = "ar_export_confirm";
    static final String FORMAT = "ar_export_format";
    static final String JPEG = "ar_export_format_jpeg";
    static final List<String> ROLES = Collections.unmodifiableList(
            Arrays.asList(OPTIONS, SIZE, FAST, EXACT, CONFIRM, FORMAT, JPEG));
    private static final List<String> SIGNATURE = Arrays.asList(SIZE, FAST, EXACT);

    static final class Mark {
        final String id, owner;
        final int window, left, top, right, bottom;
        final boolean visible, enabled, clickable;
        Mark(String id, String owner, int window, boolean visible, boolean enabled, boolean clickable,
             int left, int top, int right, int bottom) {
            this.id = id; this.owner = owner; this.window = window;
            this.visible = visible; this.enabled = enabled; this.clickable = clickable;
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
        }
        boolean within(Mark surface) {
            // A visible centre and at least half the bounds must be inside
            // the panel, not merely a grazing hit behind its clipped edge.
            if (right <= left || bottom <= top || surface.right <= surface.left || surface.bottom <= surface.top) {
                return false;
            }
            long cx = (long)left + right, cy = (long)top + bottom;
            if (cx < 2L * surface.left || cx >= 2L * surface.right ||
                    cy < 2L * surface.top || cy >= 2L * surface.bottom) return false;
            long w = Math.min(right, surface.right) - Math.max(left, surface.left);
            long h = Math.min(bottom, surface.bottom) - Math.max(top, surface.top);
            return w > 0 && h > 0 && 2.0 * w * h >= ((long)right - left) * (double)((long)bottom - top);
        }
    }
    static final class Match {
        final int panel, confirm;
        final boolean signature;
        Match(int panel, int confirm, boolean signature) {
            this.panel = panel; this.confirm = confirm; this.signature = signature;
        }
    }

    private GalleryExportSurface() {}

    static boolean sameWindow(int window, int nodeWindow, String owner, String app) {
        // Real app root and its focused TYPE_APPLICATION window are already
        // verified by the caller. A virtual node may omit its package; a
        // contradictory owner or window never counts.
        return window >= 0 && nodeWindow == window && (owner.isEmpty() || owner.equals(app));
    }

    static boolean reportsFormat(String summary, String label) {
        return !label.isBlank() && (summary.equals(label) || summary.startsWith(label + " · "));
    }

    static int unique(List<Mark> nodes, String role, int window, String app) {
        int found = -1;
        for (int i = 0; i < nodes.size(); ++i) {
            Mark mark = nodes.get(i);
            if (mark.visible && role.equals(mark.id) && sameWindow(window, mark.window, mark.owner, app)) {
                if (found != -1) throw new AssertionError("More than one visible " + role);
                found = i;
            }
        }
        return found;
    }

    static int formatAnchor(List<Mark> nodes, int window, String app, int viewport) {
        if (viewport < 0) return -1;
        int anchor = unique(nodes, FORMAT, window, app);
        return anchor >= 0 && actionable(nodes.get(anchor)) && nodes.get(anchor).within(nodes.get(viewport))
                ? anchor : -1;
    }

    static int jpegOption(List<Mark> nodes, int window, String app) {
        // The popup's focus can transfer to a separate application window. It
        // cannot be reused as proof of an export form or a confirmation button.
        if (unique(nodes, OPTIONS, window, app) >= 0) return -1;
        int item = unique(nodes, JPEG, window, app);
        return item >= 0 && actionable(nodes.get(item)) ? item : -1;
    }

    static boolean hasUniqueContainedLabel(List<Mark> labels, Mark control, String app) {
        int matched = 0;
        for (Mark label : labels) {
            if (!label.visible || !sameWindow(control.window, label.window, label.owner, app)
                    || label.left >= label.right || label.top >= label.bottom) continue;
            // Reject a same-window duplicate or a label escaping the item;
            // neither a neighbouring menu row nor the inactive sheet can label it.
            if (++matched != 1 || label.left < control.left || label.top < control.top
                    || label.right > control.right || label.bottom > control.bottom) return false;
        }
        return matched == 1;
    }

    private static boolean actionable(Mark mark) {
        return mark.enabled && mark.clickable && mark.right > mark.left && mark.bottom > mark.top;
    }

    static Match match(List<Mark> nodes, int window, String app, boolean alreadyWitnessed) {
        int panel = unique(nodes, OPTIONS, window, app);
        if (panel < 0) return new Match(-1, -1, false);
        Mark viewport = nodes.get(panel);
        boolean signature = true;
        for (String role : SIGNATURE) {
            int location = unique(nodes, role, window, app);
            signature &= location >= 0 && nodes.get(location).within(viewport);
        }
        int confirm = unique(nodes, CONFIRM, window, app);
        if (confirm >= 0) {
            Mark action = nodes.get(confirm);
            if (!(signature || alreadyWitnessed) || !action.clickable || !action.enabled || !action.within(viewport)) {
                confirm = -1;
            }
        }
        return new Match(panel, confirm, signature);
    }
}
