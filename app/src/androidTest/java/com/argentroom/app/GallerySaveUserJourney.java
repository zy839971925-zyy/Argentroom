/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Region;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.Display;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Black-box UI journey for the exact, minified signed APK. No call into app
 * internals, fake picker result, mocked MediaStore, permission elevation,
 * preview wait after the edit, or repeated tap of either export button.
 * Invoke using tools/ci/gallery_save_probe.py on a disposable API 35 emulator.
 */
public final class GallerySaveUserJourney {
    private static final String APP = "com.argentroom.app";
    private static final int W = GalleryFrameProof.W, H = GalleryFrameProof.H;
    private static final long UI_WAIT = 45_000L;
    private static final String OPTIONS = GalleryExportSurface.OPTIONS;
    private static final String CONFIRM = GalleryExportSurface.CONFIRM;
    private static final Uri IMAGES =
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private final Instrumentation instrument;
    private final Context context;
    private final String systemPicker;
    private final boolean captureSyntheticModal;
    private boolean sentModalCapture;
    private final UiAutomation ui;
    private final List<String> steps = new ArrayList<>();
    private final Set<String> knownSelectors = new LinkedHashSet<>();
    private boolean acknowledgedImmersiveHelp;
    private boolean settledImmersiveHelp;
    private int immersiveHelpWindow = -1;
    private long activityLaunchTick;
    private final Map<Integer, String> systemIncidents = new LinkedHashMap<>();
    private String nextAction = "start";
    private String exportTopology = "export surface not sampled";
    private String witnessedExportTopology = "";
    private String processingDiagnostics = "";
    private final Map<String, Integer> stageObservations = new LinkedHashMap<>();
    private final List<String> stageTransitions = new ArrayList<>();
    private String priorStageObservation = "";
    private String pickerDiagnostics = "";
    private String editorTouchDiagnostics = "";
    private String compositionDiagnostics = "";
    private final List<String> editorTouches = new ArrayList<>();
    private GallerySaveUserJourney(Instrumentation i, String systemPicker, boolean captureSyntheticModal) {
        this.instrument = i;
        this.context = i.getTargetContext();
        this.ui = i.getUiAutomation();
        this.systemPicker = systemPicker;
        this.captureSyntheticModal = captureSyntheticModal;
    }

    static String run(Instrumentation i, String picker, boolean captureSyntheticModal) throws Exception {
        check(Build.VERSION.SDK_INT == 35 && APP.equals(i.getTargetContext().getPackageName()),
                "This probe is for the exact API 35 release guest only");
        check(picker != null && !picker.equals(APP) && picker.matches("[A-Za-z][A-Za-z0-9_.]+"),
                "Missing resolved system Photo Picker");
        boolean captureHere = captureSyntheticModal && Build.PRODUCT.startsWith("sdk_gphone")
                && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE));
        GallerySaveUserJourney p = new GallerySaveUserJourney(i, picker, captureHere);
        try {
            return p.journey();
        } catch (Exception | AssertionError failure) {
            throw new AssertionError("gallery save stopped after: " + p.steps, failure);
        }
    }

    private String journey() throws Exception {
        final String locale = context.getResources().getConfiguration().getLocales().get(0).getLanguage();
        check("en".equals(locale), "Use a disposable English API 35 guest: " + locale);
        final AccessibilityServiceInfo config = ui.getServiceInfo();
        config.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(config);
        final Set<Long> before = published();
        check(before.isEmpty(), "Existing app-owned gallery outputs; use a clean test guest");
        final Intent launch = context.getPackageManager().getLaunchIntentForPackage(APP);
        check(launch != null, "No app launcher");
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        final long startupWall = System.currentTimeMillis();
        final long startupClock = now();
        activityLaunchTick = startupClock;
        final Activity a = instrument.startActivitySync(launch);
        final long activitySyncMs = now() - startupClock;
        try {
            // Use Library → Add photos → Open photo, not a mock or an injected
            // Intent carrying a content URI. Only the optional welcome guide is skipped.
            final String openLabel = label("editor_open_photo"), addLabel = label("library_sources_add");
            final String skipLabel = label("screen_welcome_skip"), geometryLabel = label("sp_stage_geometry");
            final String rotationLabel = label("tool_crop_rotate"), confirmLabel = label("tool_export_action");
            final Predicate<AccessibilityNodeInfo> open = n -> appId(n, "ar_library_open_photo")
                    || text(n).equals(openLabel);
            final Predicate<AccessibilityNodeInfo> add = n -> appId(n, "ar_library_add")
                    || desc(n).equals(addLabel);
            final Predicate<AccessibilityNodeInfo> skip = n -> appId(n, "ar_welcome_dismiss")
                    || text(n).equals(skipLabel);
            knownSelectors.addAll(Arrays.asList(openLabel, addLabel, skipLabel, geometryLabel,
                    rotationLabel, confirmLabel));
            final Set<String> phaseLabels = new LinkedHashSet<>();
            for (String stage : Arrays.asList("source", "decode", "metadata", "simulate", "grade",
                    "encode", "publish", "finalize")) phaseLabels.add(label("export_stage_" + stage));
            final String stagePlaceholder = label("export_stage_unknown");
            knownSelectors.addAll(phaseLabels);
            knownSelectors.add(stagePlaceholder);
            final long end = now() + UI_WAIT;
            boolean usedAdd = false, usedOpen = false, skippedGuide = false;
            while (now() < end && root(systemPicker) == null) {
                nextAction = !usedAdd ? "Library Add photos (dismiss optional guide if present)"
                        : !usedOpen ? "Library Open photo" : "real OS Photo Picker";
                if (!usedAdd && !skippedGuide && clickIfPresent(APP, skip)) {
                    skippedGuide = true;
                    steps.add("optional welcome guide dismissed");
                } else if (usedAdd && !usedOpen && clickIfPresent(APP, open)) {
                    usedOpen = true;
                    steps.add("single-photo action");
                } else if (!usedOpen && !usedAdd && clickIfPresent(APP, add)) {
                    usedAdd = true;
                    steps.add("Library: Add photos");
                }
                SystemClock.sleep(100);
            }
            check(usedAdd, "No enabled Library Add photos action reached");
            check(usedOpen, "No enabled Library Open photo action reached after Add");
            check(root(systemPicker) != null, "No real OS Photo Picker after single-photo action");
            // The launcher wrapper requires zero indexed images initially and
            // exactly one externally owned image before starting this process.
            // Fail instead of choosing another thumbnail when any ambiguity exists.
            chooseUniquePickerThumbnail();
            // Newer picker builds sometimes request a single explicit Done.
            // Only the real picker, after selecting the sole synthetic asset, may be confirmed.
            long pickedUntil = now() + UI_WAIT;
            boolean pickerDone = false;
            while (root(APP) == null && now() < pickedUntil) {
                acknowledgeImmersiveHelpIfPresent();
                if (!pickerDone && clickIfPresent(systemPicker, GallerySaveUserJourney::pickerConfirmation)) {
                    pickerDone = true;
                }
                SystemClock.sleep(75);
            }
            awaitPresent(APP, n -> appId(n, "ar_editor_export"), "returned editor", UI_WAIT, true);
            awaitPresent(APP, n -> text(n).contains(W + " × " + H), "fixture source dimensions", UI_WAIT, true);
            prepareEditorAfterImmersiveHelp();
            openComposition(geometryLabel, UI_WAIT);
            touchEditor(GalleryEditorTouch.ROTATE, "Rotate 90°", UI_WAIT);
            // Do NOT wait for the new preview or close/reopen the image.
            touchEditor(GalleryEditorTouch.SAVE, "first Save", 8_000L);
            confirmFreshExportOptions();

            // It is a valid first-run path to deny notifications; never grant
            // broad photo, filesystem, location, or package-install access.
            nextAction = "observed processing stage and one finished MediaStore save";
            final long deadline = now() + 180_000L;
            boolean dismissedNotifications = false;
            final long processingStarted = now();
            long nextStageSample = processingStarted;
            final Set<String> observed = new LinkedHashSet<>();
            Set<Long> after = new LinkedHashSet<>();
            long firstPublishedAt = 0L;
            Long firstPublishedId = null;
            while (now() < deadline) {
                if (!dismissedNotifications) {
                    AccessibilityNodeInfo active = ui.getRootInActiveWindow();
                    String pkg = active == null ? "" : string(active.getPackageName());
                    if ((pkg.equals("com.android.permissioncontroller") ||
                            pkg.equals("com.google.android.permissioncontroller")) &&
                        present(pkg, n -> text(n).toLowerCase(Locale.ROOT).contains("notification"))) {
                        dismissedNotifications = clickIfPresent(pkg, n -> id(n).endsWith(":id/permission_deny_button"));
                    }
                }
                // A quick/cached stage can legitimately pass between snapshots.
                // Only record technical labels that actually reached the screen.
                if (now() >= nextStageSample) {
                    observeRenderedStages(phaseLabels, stagePlaceholder, observed);
                    nextStageSample = now() + 150L;
                }
                after = published();
                after.removeAll(before);
                processingDiagnostics = "; processingMs=" + (now() - processingStarted)
                        + " notificationsDenied=" + dismissedNotifications
                        + " visibleStages=" + observed + " stageSamples=" + stageObservations
                        + " stageTransitions=" + stageTransitions + " matchingRows=" + after.size();
                check(after.size() <= 1, "More than one published output");
                if (!after.isEmpty()) {
                    Long row = after.iterator().next();
                    if (firstPublishedId == null) {
                        firstPublishedAt = now();
                        firstPublishedId = row;
                    }
                    check(row.equals(firstPublishedId), "The published output changed rows");
                    // Allow the final on-screen phase to be observed and reject a second write.
                    if (now() - firstPublishedAt >= 900L) break;
                } else {
                    check(firstPublishedId == null, "The published output disappeared");
                }
                SystemClock.sleep(observed.isEmpty() ? 65 : 120);
            }
            check(after.size() == 1 && now() - firstPublishedAt >= 900L,
                    "Expected one stable, newly published app-owned JPEG; got " + after.size());
            Uri output = ContentUris.withAppendedId(IMAGES, after.iterator().next());
            int[] y = inspectOutput(output);
            check(published().equals(after), "More than one published output");
            steps.add("decoded completed app-owned MediaStore JPEG");
            // Keep the independent synthetic JPEG proof even if the separate
            // presentation gate below is red. This status is not a test pass.
            final Bundle durable = new Bundle();
            durable.putString("gallery_output_verified", "row=" + output.getLastPathSegment()
                    + " JPEG " + H + "x" + W + " TL,TR,BL,BR=" + Arrays.toString(y));
            instrument.sendStatus(0, durable);
            check(!observed.isEmpty(), "Save completed but no technical stage was witnessed on screen");
            return "GALLERY_SAVE: " + steps + "\n" +
                    "GALLERY_SAVE_PICKER_TOUCH:" + pickerDiagnostics + "\n" +
                    "GALLERY_SAVE_COMPOSITION: " + compositionDiagnostics + "\n" +
                    "GALLERY_SAVE_EDITOR_TOUCHES: " + editorTouches + "\n" +
                    "GALLERY_SAVE_EXPORT_SURFACE: " + witnessedExportTopology + "\n" +
                    "GALLERY_SAVE_PIXELS: " + H + "x" + W + " TL,TR,BL,BR=" + Arrays.toString(y) + "\n" +
                    "GALLERY_SAVE_STAGES_OBSERVED: " + String.join(" | ", observed) + "\n" +
                    "GALLERY_SAVE_ROW: " + output.getLastPathSegment() + "\n" +
                    "GALLERY_SAVE_USER_JOURNEY: PASS\n";
        } catch (Exception | AssertionError failure) {
            // Capture before finishing the activity. Do not dump arbitrary UI text or screenshots.
            final String incident = failureSnapshot(a, startupWall, activitySyncMs);
            throw new AssertionError("next=" + nextAction + "; " + exportTopology
                    + processingDiagnostics + (processingDiagnostics.isEmpty() ? ""
                        : " targetOwnedPendingExports=" + countPendingExports())
                    + pickerDiagnostics + "; " + compositionDiagnostics + "; "
                    + editorTouchDiagnostics + "; " + windowSnapshot() + incident, failure);
        } finally {
            instrument.runOnMainSync(() -> { if (a != null && !a.isFinishing()) a.finish(); });
        }
    }

    private static boolean pickerThumbnail(AccessibilityNodeInfo node) {
        String d = desc(node);
        return id(node).endsWith(":id/icon_thumbnail") || "Media".equals(d)
                || d.startsWith("Photo taken on ") || d.startsWith("Photo taken at ");
    }

    private static boolean pickerConfirmation(AccessibilityNodeInfo node) {
        String t = text(node);
        return t.equals("Done") || t.equals("Add (1)") || t.equals("Add 1");
    }

    private static final class PickerTarget {
        final AccessibilityNodeInfo owner, thumbnail;
        final GalleryPickerTouch.Proof proof;
        PickerTarget(AccessibilityNodeInfo owner, AccessibilityNodeInfo thumbnail,
                     GalleryPickerTouch.Proof proof) {
            this.owner = owner;
            this.thumbnail = thumbnail;
            this.proof = proof;
        }
        boolean hasSameNodes(PickerTarget other) {
            return other != null && owner.equals(other.owner) && thumbnail.equals(other.thumbnail)
                    && id(owner).equals(id(other.owner)) && id(thumbnail).equals(id(other.thumbnail))
                    && desc(thumbnail).equals(desc(other.thumbnail));
        }
    }

    private PickerTarget noPickerTarget(String reason) {
        pickerDiagnostics = "; picker state=" + reason;
        return null;
    }

    private PickerTarget focusedPickerTarget() {
        // Reacquire the native window and nodes, not cached objects collected
        // before the OS picker open animation and RecyclerView layout finish.
        if (!ui.clearCache()) return noPickerTarget("cache-not-cleared");
        final List<AccessibilityWindowInfo> windows = ui.getWindows();
        noteFocusedSystemWindow(windows);
        AccessibilityWindowInfo front = null;
        for (AccessibilityWindowInfo window : windows) {
            if (!window.isFocused() || window.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
            if (front != null) return noPickerTarget("multiple-focused-windows");
            front = window;
        }
        if (front == null) return noPickerTarget("no-focused-window");
        if (!front.isActive() || front.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
            return noPickerTarget("focused-window-not-active-picker-app");
        }
        final int pickerWindow = front.getId();
        final AccessibilityNodeInfo picker = front.getRoot(0);
        if (!inPackage(picker, systemPicker) || picker.getWindowId() != pickerWindow) {
            return noPickerTarget("front-window-not-resolved-picker");
        }

        List<AccessibilityNodeInfo> hits = inVisibleTree(picker, n ->
                n.getWindowId() == pickerWindow && inPackage(n, systemPicker) && pickerThumbnail(n));
        Map<AccessibilityNodeInfo, AccessibilityNodeInfo> actions = new LinkedHashMap<>();
        for (AccessibilityNodeInfo hit : hits) {
            for (AccessibilityNodeInfo a = hit; a != null; a = a.getParent()) {
                if (a.getWindowId() != pickerWindow || !inPackage(a, systemPicker)) break;
                if (a.isEnabled() && a.isVisibleToUser() && a.isClickable()) {
                    AccessibilityNodeInfo existing = actions.get(a);
                    if (existing == null || (!id(existing).endsWith(":id/icon_thumbnail")
                            && id(hit).endsWith(":id/icon_thumbnail"))) actions.put(a, hit);
                    break;
                }
            }
        }
        pickerDiagnostics = "; picker window=" + pickerWindow + " visibleMatches=" + hits.size()
                + " actionableOwners=" + actions.size();
        check(actions.size() <= 1, "More than one system picker thumbnail action");
        if (actions.isEmpty()) return null;

        Map.Entry<AccessibilityNodeInfo, AccessibilityNodeInfo> action = actions.entrySet().iterator().next();
        AccessibilityNodeInfo owner = action.getKey(), thumb = action.getValue();
        Rect thumbnailBounds = new Rect(), ownerBounds = new Rect(), viewport = new Rect();
        thumb.getBoundsInScreen(thumbnailBounds);
        owner.getBoundsInScreen(ownerBounds);
        front.getBoundsInScreen(viewport);
        final int x = thumbnailBounds.centerX(), y = thumbnailBounds.centerY();
        final Region ownRegion = new Region();
        front.getRegionInScreen(ownRegion);
        final boolean ownsPoint = ownRegion.contains(x, y);
        boolean obscured = false;
        for (AccessibilityWindowInfo above : windows) {
            if (above.getId() == pickerWindow || above.getDisplayId() != front.getDisplayId()) continue;
            if (above.isFocused()) { obscured = true; break; }
            if (above.getLayer() <= front.getLayer()) continue;
            Region region = new Region();
            above.getRegionInScreen(region);
            if (region.contains(x, y)) { obscured = true; break; }
        }

        final AccessibilityNodeInfo active = ui.getRootInActiveWindow();
        final boolean stillActive = inPackage(active, systemPicker) && active.getWindowId() == pickerWindow;
        boolean selected = owner.isSelected() || owner.isChecked() || thumb.isSelected() || thumb.isChecked();
        boolean confirm = !inVisibleTree(picker, n -> n.getWindowId() == pickerWindow
                && inPackage(n, systemPicker) && pickerConfirmation(n)).isEmpty();
        GalleryPickerTouch.Proof proof = new GalleryPickerTouch.Proof(pickerWindow, true,
                selected, confirm, ownsPoint && !obscured && stillActive,
                packed(thumbnailBounds), packed(ownerBounds), packed(viewport));
        pickerDiagnostics += " thumbnail=" + thumbnailBounds.toShortString()
                + " owner=" + ownerBounds.toShortString() + " viewport=" + viewport.toShortString()
                + " thumbnailIsOwner=" + owner.equals(thumb)
                + " ownsPoint=" + ownsPoint + " activeMatches=" + stillActive
                + " selected=" + selected + " confirm=" + confirm + " obscured=" + obscured;
        return new PickerTarget(owner, thumb, proof);
    }

    private static int[] packed(Rect r) {
        return new int[]{r.left, r.top, r.right, r.bottom};
    }

    private void chooseUniquePickerThumbnail() {
        nextAction = "unique system-picker thumbnail";
        final GalleryPickerTouch.OneTouch gate = new GalleryPickerTouch.OneTouch();
        final long started = now(), deadline = started + UI_WAIT;
        PickerTarget previous = null;
        int count = 0;
        do {
            final PickerTarget live = focusedPickerTarget();
            final boolean sameNodes = live != null && live.hasSameNodes(previous);
            final GalleryPickerTouch.Decision decision = gate.observe(now(), live == null ? null : live.proof, sameNodes);
            pickerDiagnostics += " sample=" + (++count) + " stable=" + decision
                    + " readyMs=" + (now() - started) + " sameNodes=" + sameNodes;
            if (decision == GalleryPickerTouch.Decision.TAP) {
                // There is no preceding semantic click. Returned-editor,
                // rotated JPEG and source checks must still prove the result.
                check(pickerTouch(live.proof.x(), live.proof.y()),
                        "Picker input rejected its only ordinary touch; not retrying");
                steps.add(nextAction);
                steps.add("system picker used one touch on the verified thumbnail");
                return;
            }
            previous = live;
            SystemClock.sleep(75);
        } while (now() < deadline);
        throw new AssertionError("No stable, visible, unselected target in the live OS Photo Picker");
    }

    private boolean pickerTouch(int x, int y) {
        final long downTime = SystemClock.uptimeMillis();
        if (!injectMotion(x, y, downTime, MotionEvent.ACTION_DOWN, false)) return false;
        // Don't block on the recipient finishing DOWN processing before
        // sending UP, which could turn the intended tap into a long press.
        SystemClock.sleep(50L);
        if (injectMotion(x, y, downTime, MotionEvent.ACTION_UP, false)) return true;
        injectMotion(x, y, downTime, MotionEvent.ACTION_CANCEL, false);
        return false;
    }

    private boolean ordinaryTouch(int x, int y) {
        final long downTime = SystemClock.uptimeMillis();
        if (!injectMotion(x, y, downTime, MotionEvent.ACTION_DOWN, true)) return false;
        if (injectMotion(x, y, downTime, MotionEvent.ACTION_UP, true)) return true;
        injectMotion(x, y, downTime, MotionEvent.ACTION_CANCEL, true);
        return false;
    }

    private boolean injectMotion(int x, int y, long downTime, int action, boolean sync) {
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
        try {
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            return ui.injectInputEvent(event, sync);
        } finally {
            event.recycle();
        }
    }

    private List<AccessibilityNodeInfo> inVisibleTree(AccessibilityNodeInfo root,
                                                      Predicate<AccessibilityNodeInfo> selector) {
        List<AccessibilityNodeInfo> found = new ArrayList<>();
        walk(root, selector, found, 0, true);
        return found;
    }

    private static final class EditorTarget {
        final AccessibilityNodeInfo node;
        final GalleryEditorTouch.Proof proof;

        EditorTarget(AccessibilityNodeInfo node, GalleryEditorTouch.Proof proof) {
            this.node = node;
            this.proof = proof;
        }

        boolean unchanged(EditorTarget fresh) {
            return fresh != null && proof.unchanged(fresh.proof, node.equals(fresh.node));
        }
    }

    private AccessibilityWindowInfo foregroundEditorWindow(List<AccessibilityWindowInfo> windows) {
        noteFocusedSystemWindow(windows);
        AccessibilityWindowInfo top = null;
        for (AccessibilityWindowInfo window : windows) {
            if (window.getDisplayId() != Display.DEFAULT_DISPLAY || !window.isFocused()) continue;
            if (top != null || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) return null;
            top = window;
        }
        return top != null && top.isActive() ? top : null;
    }

    private EditorTarget editorTarget(String role) {
        final List<AccessibilityWindowInfo> windows = ui.getWindows();
        final AccessibilityWindowInfo top = foregroundEditorWindow(windows);
        if (top == null) return null;
        final int window = top.getId();
        final AccessibilityNodeInfo editor = top.getRoot();
        if (!inPackage(editor, APP) || editor.getWindowId() != window) return null;
        final Rect viewport = new Rect();
        top.getBoundsInScreen(viewport);

        if (GalleryEditorTouch.SAVE.equals(role)) {
            check(exportNodes(editor).stream().noneMatch(n -> appId(n, OPTIONS) || appId(n, CONFIRM)),
                    "Export options already open before first Save");
        }
        final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        // Walk even if a virtual ancestor reports detached/hidden. Test the
        // actual ID node's own visibility, window and hit region. A translated
        // label or a clickable ancestor without the role cannot become a tap.
        walk(editor, n -> appId(n, role) || appId(n, GalleryEditorTouch.PANEL), nodes, 0, false);
        final List<GalleryExportSurface.Mark> marks = new ArrayList<>();
        final List<String> trace = new ArrayList<>();
        for (AccessibilityNodeInfo node : nodes) {
            final String nodeRole = appId(node, role) ? role : GalleryEditorTouch.PANEL;
            final String owner = string(node.getPackageName());
            final Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            marks.add(mark(nodeRole, owner, node.getWindowId(), node.isVisibleToUser(),
                    node.isEnabled(), node.isClickable(), bounds));
            if (trace.size() < 8) {
                trace.add(nodeRole + "@" + node.getWindowId()
                        + (owner.isEmpty() ? "/virtual" : APP.equals(owner) ? "/app" : "/foreign")
                        + (node.isVisibleToUser() ? "/visible" : "/hidden")
                        + (node.isEnabled() ? "/enabled" : "/disabled")
                        + (node.isClickable() ? "/clickable " : "/node ") + bounds.toShortString());
            }
        }
        editorTouchDiagnostics = "editorTouch " + role + " focusedWindow=" + window + " candidates=" + trace;
        final GalleryEditorTouch.Proof proof = GalleryEditorTouch.match(marks, role, APP,
                mark("viewport", APP, window, true, true, false, viewport));
        if (proof == null) return null;
        for (AccessibilityWindowInfo above : windows) {
            if (above.getDisplayId() != Display.DEFAULT_DISPLAY || above.getId() == window
                    || above.getLayer() <= top.getLayer()) continue;
            final Region covered = new Region();
            above.getRegionInScreen(covered);
            if (covered.contains(proof.x(), proof.y())) {
                editorTouchDiagnostics += " coveredAtCenter=true";
                return null;
            }
        }
        final AccessibilityNodeInfo node = nodes.get(marks.indexOf(proof.button));
        return new EditorTarget(node, proof);
    }

    private static GalleryExportSurface.Mark mark(String role, String owner, int window,
                                                   boolean visible, boolean enabled, boolean clickable,
                                                   Rect r) {
        return new GalleryExportSurface.Mark(role, owner, window, visible, enabled, clickable,
                r.left, r.top, r.right, r.bottom);
    }

    private static String compositionRole(AccessibilityNodeInfo node, String title) {
        if (appId(node, GalleryEditorTouch.PANEL)) return GalleryEditorTouch.PANEL;
        if (appId(node, GalleryEditorTouch.ROTATE)) return GalleryEditorTouch.ROTATE;
        return !appId(node, GalleryEditorTouch.TAB)
                && (text(node).equals(title) || (node.isHeading() && desc(node).equals(title)))
                ? GalleryEditorTouch.HEADING : "";
    }

    private boolean compositionVisible(String title, int requestedWindow) {
        compositionDiagnostics = "composition live snapshot unavailable";
        if (!ui.clearCache()) return false;
        final AccessibilityWindowInfo front = foregroundEditorWindow(ui.getWindows());
        if (front == null || (requestedWindow >= 0 && front.getId() != requestedWindow)) return false;
        final int window = front.getId();
        final AccessibilityNodeInfo root = front.getRoot(0);
        if (!inPackage(root, APP) || root.getWindowId() != window) return false;
        final Rect bounds = new Rect();
        front.getBoundsInScreen(bounds);
        final List<AccessibilityNodeInfo> found = new ArrayList<>();
        // Read the actual foreground window independently of the capsule tab.
        // Compose can expose these roles as siblings or in virtual subtrees.
        walk(root, n -> !compositionRole(n, title).isEmpty(), found, 0, false);
        final List<GalleryExportSurface.Mark> marks = new ArrayList<>();
        final List<String> trace = new ArrayList<>();
        for (AccessibilityNodeInfo n : new LinkedHashSet<>(found)) {
            final Rect rect = new Rect();
            n.getBoundsInScreen(rect);
            final String role = compositionRole(n, title), owner = string(n.getPackageName());
            marks.add(mark(role, owner, n.getWindowId(), n.isVisibleToUser(), n.isEnabled(), n.isClickable(), rect));
            if (trace.size() < 8) {
                trace.add(role + "@" + n.getWindowId()
                        + (owner.isEmpty() ? "/virtual" : APP.equals(owner) ? "/app" : "/foreign")
                        + (n.isVisibleToUser() ? "/visible" : "/hidden")
                        + (n.isEnabled() ? "/enabled" : "/disabled")
                        + (n.isClickable() ? "/clickable " : "/node ") + rect.toShortString());
            }
        }
        compositionDiagnostics = "composition live window=" + window + " requestedWindow="
                + requestedWindow + " observed=" + trace;
        final boolean visible = GalleryEditorTouch.compositionVisible(marks,
                mark("viewport", APP, window, true, true, false, bounds), APP);
        if (!visible) return false;
        final AccessibilityNodeInfo active = ui.getRootInActiveWindow();
        final boolean stillActive = inPackage(active, APP) && active.getWindowId() == window;
        compositionDiagnostics += " activeMatches=" + stillActive;
        return stillActive;
    }

    private void openComposition(String geometryLabel, long timeout) {
        nextAction = "open the visible Composition panel";
        long end = now() + timeout;
        boolean issued = false;
        int requestWindow = -1;
        do {
            // The system lesson may appear after the first editor snapshot.
            // Settle as soon as the actual window is acknowledged.
            prepareEditorAfterImmersiveHelp();
            if (compositionVisible(geometryLabel, requestWindow)) {
                steps.add("visible Composition panel");
                return;
            }
            if (!issued) {
                EditorTarget tab = editorTarget(GalleryEditorTouch.TAB);
                if (tab != null && tab.node.refresh()) {
                    EditorTarget fresh = editorTarget(GalleryEditorTouch.TAB);
                    if (tab.unchanged(fresh)) {
                        // Use the real capsule accessibility action once.
                        // A stationary long press intentionally has a separate gesture.
                        if (compositionVisible(geometryLabel, fresh.proof.window.window)) {
                            steps.add("visible Composition panel");
                            return;
                        }
                        // Reacquire the tab after the independent scan cleared
                        // A11y caches, and require it still lives in that window.
                        final EditorTarget target = editorTarget(GalleryEditorTouch.TAB);
                        if (fresh.unchanged(target)) {
                            check(target.node.performAction(AccessibilityNodeInfo.ACTION_CLICK),
                                    "The visible Composition control refused its one accessibility click");
                            requestWindow = target.proof.window.window;
                            issued = true;
                            nextAction = "Composition heading, scroll panel and Rotate after the tab action";
                            end = now() + 8_000L;
                        }
                    }
                }
            }
            SystemClock.sleep(65);
        } while (now() < end);
        throw new AssertionError("No real visible Composition panel; tab action accepted=" + issued);
    }

    private void touchEditor(String role, String step, long timeout) {
        nextAction = step;
        final long deadline = now() + timeout;
        long nextScroll = now() + 350L;
        int scrolls = 0;
        do {
            // A lesson can also arrive after the read-only pane witness. Wait
            // before editing, never between a real Rotate and the first Save.
            if (GalleryEditorTouch.ROTATE.equals(role)) prepareEditorAfterImmersiveHelp();
            final EditorTarget snapshot = editorTarget(role);
            if (snapshot != null) {
                // Invalidate cached A11y data on the exact target. A second
                // complete front-window snapshot must agree immediately, not
                // after waiting for the ongoing preview to finish.
                final EditorTarget verified = snapshot.node.refresh() ? editorTarget(role) : null;
                if (snapshot.unchanged(verified)) {
                    check(ordinaryTouch(verified.proof.x(), verified.proof.y()),
                            "Visible " + step + " did not accept its only physical tap");
                    editorTouches.add(role);
                    steps.add(step);
                    return;
                }
            } else if (GalleryEditorTouch.ROTATE.equals(role) && now() >= nextScroll && scrolls < 4
                    && scrollNamedPanel(APP, GalleryEditorTouch.PANEL)) {
                steps.add("scrolled " + GalleryEditorTouch.PANEL);
                scrolls++;
                nextScroll = now() + 350L;
            }
            SystemClock.sleep(65);
        } while (now() < deadline);
        throw new AssertionError("No stable, visible on-screen target for " + step);
    }

    private String exportRole(AccessibilityNodeInfo node) {
        for (String role : GalleryExportSurface.ROLES) if (appId(node, role)) return role;
        return "";
    }

    private List<AccessibilityNodeInfo> exportNodes(AccessibilityNodeInfo editor) {
        // Disabled passive labels are still visible proof. Compose may expose
        // these IDs as virtual siblings rather than children of the scroller.
        List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        walk(editor, n -> n.isVisibleToUser() && !exportRole(n).isEmpty(), nodes, 0, false);
        return nodes;
    }

    private AccessibilityNodeInfo focusedEditorForExport() {
        AccessibilityNodeInfo editor = root(APP);
        if (editor == null) return null;
        for (AccessibilityWindowInfo window : ui.getWindows()) {
            if (window.isFocused() && window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                    && window.getId() == editor.getWindowId()) return editor;
        }
        return null;
    }

    private void confirmFreshExportOptions() {
        final String jpeg = label("tool_export_format_jpeg");
        final String png = label("tool_export_format_png");
        knownSelectors.add(jpeg);
        knownSelectors.add(label("tool_export_format"));
        nextAction = "new export sheet with render controls";
        long expiration = now() + 8_000L;
        int witnessedWindow = -1;
        boolean openedFormat = false, pickedJpeg = false, verifiedJpeg = false;
        long nextScroll = now() + 250L;
        int down = 0, up = 0;
        do {
            AccessibilityNodeInfo editor = focusedEditorForExport();
            if (editor != null) {
                int window = editor.getWindowId();
                List<AccessibilityNodeInfo> nodes = exportNodes(editor);
                List<GalleryExportSurface.Mark> marks = new ArrayList<>();
                List<String> trace = new ArrayList<>();
                for (AccessibilityNodeInfo node : nodes) {
                    Rect bounds = new Rect();
                    node.getBoundsInScreen(bounds);
                    String role = exportRole(node);
                    String owner = string(node.getPackageName());
                    marks.add(new GalleryExportSurface.Mark(role, owner, node.getWindowId(),
                            node.isVisibleToUser(), node.isEnabled(), node.isClickable(),
                            bounds.left, bounds.top, bounds.right, bounds.bottom));
                    if (trace.size() < 12) {
                        trace.add(role + "@" + node.getWindowId()
                                + (owner.isEmpty() ? "/virtual" : APP.equals(owner) ? "/app" : "/foreign")
                                + (node.isEnabled() ? "" : "/disabled")
                                + (node.isClickable() ? "/click " : "/node ") + bounds.toShortString());
                    }
                }
                final int summaryNode = GalleryExportSurface.unique(
                        marks, GalleryExportSurface.SIZE, window, APP);
                GalleryExportSurface.Match match = GalleryExportSurface.match(marks, window, APP,
                        window == witnessedWindow);
                final boolean summaryInPanel = summaryNode >= 0 && match.panel >= 0
                        && marks.get(summaryNode).within(marks.get(match.panel));
                final boolean saysJpeg = summaryInPanel && (reportsFormat(nodes.get(summaryNode), jpeg)
                        || (pickedJpeg && hasContainedLabel(editor, marks.get(summaryNode), n -> reportsFormat(n, jpeg))));
                final boolean saysPng = summaryInPanel && reportsFormat(nodes.get(summaryNode), png);
                exportTopology = "exportSurface window=" + window + " format="
                        + (saysJpeg ? "JPEG" : saysPng ? "PNG" : summaryInPanel ? "other" : "hidden") + " " + trace;
                if (witnessedWindow < 0 && match.signature) {
                    witnessedWindow = window;
                    steps.add(nextAction);
                    witnessedExportTopology = exportTopology;
                    nextAction = "export file format menu";
                    expiration = now() + 16_000L;
                }
                if (window == witnessedWindow && match.panel >= 0 && !openedFormat) {
                    int format = GalleryExportSurface.formatAnchor(marks, window, APP, match.panel);
                    if (format >= 0) {
                        check(nodes.get(format).performAction(AccessibilityNodeInfo.ACTION_CLICK),
                                "Visible file format menu refused; not retrying the tap");
                        openedFormat = true;
                        steps.add("opened export file format menu");
                        nextAction = "JPEG in the app-owned export format menu";
                    } else if (now() >= nextScroll && down < 5 && scrollNamedPanel(APP, OPTIONS)) {
                        ++down;
                        nextScroll = now() + 350L;
                    }
                } else if (openedFormat && !pickedJpeg && window != witnessedWindow) {
                    int choice = GalleryExportSurface.jpegOption(marks, window, APP);
                    if (choice >= 0) {
                        // In the real popup, the tagged, clickable row and
                        // its visible Text node are distinct accessibility nodes.
                        if (hasContainedLabel(editor, marks.get(choice),
                                n -> text(n).equals(jpeg) || desc(n).equals(jpeg))) {
                            check(nodes.get(choice).performAction(AccessibilityNodeInfo.ACTION_CLICK),
                                    "Visible JPEG choice refused; not retrying the tap");
                            pickedJpeg = true;
                            steps.add("selected JPEG in the export form");
                            nextAction = "verified JPEG on the original export sheet";
                        } else {
                            exportTopology += " awaiting unique exact JPEG label inside item";
                        }
                    }
                } else if (pickedJpeg && window == witnessedWindow && match.panel >= 0) {
                    if (saysJpeg && !verifiedJpeg) {
                        verifiedJpeg = true;
                        steps.add("verified JPEG on the original export sheet");
                        witnessedExportTopology = exportTopology;
                        nextAction = "single export confirmation";
                    }
                    if (verifiedJpeg && match.confirm >= 0 && saysJpeg) {
                        check(nodes.get(match.confirm).performAction(AccessibilityNodeInfo.ACTION_CLICK),
                                "Visible export confirmation refused; not retrying the tap");
                        steps.add("single export confirmation");
                        steps.add("verified export form in focused Android window " + window);
                        return;
                    } else if (now() >= nextScroll && up < 5 && scrollNamedPanel(APP, OPTIONS, false)) {
                        ++up;
                        nextScroll = now() + 350L;
                    }
                }
            }
            SystemClock.sleep(65);
        } while (now() < expiration);
        throw new AssertionError("Did not see " + nextAction + " (scroll down=" + down + ", up=" + up + ")");
    }

    private boolean hasContainedLabel(AccessibilityNodeInfo surface, GalleryExportSurface.Mark control,
                                      Predicate<AccessibilityNodeInfo> predicate) {
        List<AccessibilityNodeInfo> found = new ArrayList<>();
        walk(surface, n -> n.isVisibleToUser() && predicate.test(n), found, 0, false);
        List<GalleryExportSurface.Mark> labels = new ArrayList<>();
        for (AccessibilityNodeInfo node : new LinkedHashSet<>(found)) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            labels.add(mark("visible-label", string(node.getPackageName()), node.getWindowId(),
                    node.isVisibleToUser(), node.isEnabled(), node.isClickable(), bounds));
        }
        return GalleryExportSurface.hasUniqueContainedLabel(labels, control, APP);
    }

    private static boolean reportsFormat(AccessibilityNodeInfo node, String label) {
        return GalleryExportSurface.reportsFormat(text(node), label)
                || GalleryExportSurface.reportsFormat(desc(node), label);
    }

    private void stageObservation(String classification) {
        stageObservations.merge(classification, 1, Integer::sum);
        if (!classification.equals(priorStageObservation) && stageTransitions.size() < 12) {
            stageTransitions.add(System.currentTimeMillis() + ":" + classification);
        }
        priorStageObservation = classification;
    }

    private void observeRenderedStages(Set<String> expected, String placeholder, Set<String> observed) {
        // Snapshot the live editor, not a retained tree from the JPEG menu or
        // the permission activity. No native/worker breadcrumb is a UI witness.
        if (!ui.clearCache()) { stageObservation("cache-unavailable"); return; }
        final List<AccessibilityWindowInfo> windows = ui.getWindows();
        final AccessibilityWindowInfo front = foregroundEditorWindow(windows);
        if (front == null) { stageObservation("no-focused-app-window"); return; }
        final int window = front.getId();
        final AccessibilityNodeInfo app = front.getRoot(0);
        if (!inPackage(app, APP) || app.getWindowId() != window) {
            stageObservation("foreground-not-editor");
            return;
        }
        final Region region = new Region();
        front.getRegionInScreen(region);
        final List<AccessibilityNodeInfo> labels = new ArrayList<>();
        walk(app, n -> GalleryExportSurface.sameWindow(window, n.getWindowId(),
                        string(n.getPackageName()), APP)
                        && (appId(n, "ar_export_real_stage")
                        || expected.contains(text(n).trim()) || expected.contains(desc(n).trim())
                        || placeholder.equals(text(n).trim()) || placeholder.equals(desc(n).trim())),
                labels, 0, false);

        final AccessibilityNodeInfo active = ui.getRootInActiveWindow();
        if (!inPackage(active, APP) || active.getWindowId() != window) {
            stageObservation("active-window-changed");
            return;
        }

        boolean tagged = false, taggedVisible = false, placeholderVisible = false, rendered = false;
        for (AccessibilityNodeInfo node : labels) {
            final boolean isTag = appId(node, "ar_export_real_stage");
            tagged |= isTag;
            final Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (!node.isVisibleToUser() || bounds.isEmpty() || !region.contains(bounds.centerX(), bounds.centerY())) {
                continue;
            }
            boolean obscured = false;
            for (AccessibilityWindowInfo other : windows) {
                if (other.getId() == window || other.getDisplayId() != Display.DEFAULT_DISPLAY
                        || other.getLayer() <= front.getLayer()) continue;
                final Region covered = new Region();
                other.getRegionInScreen(covered);
                if (covered.contains(bounds.centerX(), bounds.centerY())) { obscured = true; break; }
            }
            if (obscured) continue;
            taggedVisible |= isTag;
            final String visibleText = text(node).trim(), visibleDescription = desc(node).trim();
            placeholderVisible |= placeholder.equals(visibleText) || placeholder.equals(visibleDescription);
            final String phase = expected.contains(visibleText) ? visibleText : visibleDescription;
            if (expected.contains(phase)) {
                rendered = true;
                observed.add(phase);
            }
        }
        stageObservation(rendered ? (taggedVisible ? "live-stage-tagged" : "live-stage-text")
                : placeholderVisible ? "live-stage-placeholder"
                : taggedVisible ? "visible-tag-no-recognized-label"
                : tagged ? "stage-tag-clipped-or-obscured" : "no-stage-node");
    }

    private Set<Long> published() {
        final ContentResolver resolver = context.getContentResolver();
        final Set<Long> rows = new LinkedHashSet<>();
        // Excludes the shell-owned input, temporary pending rows, and other apps.
        try (Cursor c = resolver.query(IMAGES, new String[]{"_id"},
                "owner_package_name=? AND is_pending=0 AND relative_path IN (?,?) AND mime_type=?",
                new String[]{APP,"Pictures/Argentroom/","Pictures/Argentroom","image/jpeg"}, null)) {
            check(c != null, "MediaProvider did not return a cursor");
            while (c.moveToNext()) rows.add(c.getLong(0));
        }
        return rows;
    }

    private String countPendingExports() {
        // Diagnostic only, using the same target context/UID. Pending rows
        // never count as successful and no row names or IDs are retained.
        Bundle args = new Bundle();
        args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY);
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "owner_package_name=? AND is_pending=1 AND relative_path IN (?,?)");
        args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                new String[]{APP, "Pictures/Argentroom/", "Pictures/Argentroom"});
        try (Cursor cursor = context.getContentResolver().query(IMAGES, new String[]{"_id"}, args, null)) {
            return cursor == null ? "unavailable" : Integer.toString(cursor.getCount());
        } catch (RuntimeException deniedOrUnavailable) {
            return "unavailable";
        }
    }

    private int[] inspectOutput(Uri output) throws Exception {
        Bitmap bmp;
        try (InputStream in = context.getContentResolver().openInputStream(output)) {
            check(in != null, "Published row returned no stream");
            BufferedInputStream encoded = new BufferedInputStream(in);
            encoded.mark(3);
            check(encoded.read() == 0xff && encoded.read() == 0xd8 && encoded.read() == 0xff,
                    "Published bytes did not have a JPEG signature");
            encoded.reset();
            bmp = BitmapFactory.decodeStream(encoded);
        }
        check(bmp != null, "Published row did not decode");
        try {
            GalleryFrameProof.dimensions(bmp.getWidth(), bmp.getHeight());
            int[] means = new int[4];
            for (int i=0; i<4; i++) {
                int cx = bmp.getWidth() * ((i % 2)*2 + 1) / 4;
                int cy = bmp.getHeight() * ((i / 2)*2 + 1) / 4;
                long sum = 0;
                for (int y=cy-4; y<=cy+4; y++) for (int x=cx-4; x<=cx+4; x++) {
                    int argb = bmp.getPixel(x,y);
                    sum += (54*((argb >> 16)&255) + 183*((argb >> 8)&255) + 19*(argb&255)) >> 8;
                }
                means[i] = (int)(sum/81);
            }
            // Source TL,TR,BL,BR = 32,89,157,223. Clockwise rotation must not
            // merely swap the dimensions or rotate counter-clockwise. Local means
            // tolerate grain, tone mapping and JPEG noise rather than comparing bytes.
            GalleryFrameProof.quadrants(means);
            return means;
        } finally { bmp.recycle(); }
    }

    private String label(String key) {
        int r = context.getResources().getIdentifier(key, "string", APP);
        check(r != 0, "Missing release label " + key);
        return context.getString(r);
    }
    private static String string(CharSequence s) { return s == null ? "" : s.toString(); }
    private static String text(AccessibilityNodeInfo n) { return string(n.getText()); }
    private static String desc(AccessibilityNodeInfo n) { return string(n.getContentDescription()); }
    private static String id(AccessibilityNodeInfo n) { return string(n.getViewIdResourceName()); }
    private static long now() { return SystemClock.elapsedRealtime(); }
    private static void check(boolean b, String msg) { if (!b) throw new AssertionError(msg); }

    private static boolean appId(AccessibilityNodeInfo n, String expected) {
        String raw = id(n);
        return raw.equals(expected) || raw.equals(APP + ":id/" + expected);
    }

    private static boolean inPackage(AccessibilityNodeInfo node, String pkg) {
        return node != null && pkg.contentEquals(string(node.getPackageName()));
    }

    private AccessibilityNodeInfo root(String pkg) {
        // Do not route through an actual focused system window. When focus
        // belongs to the app or picker, the active snapshot can lag between
        // the Activity and a Compose Dialog on the same app.
        List<AccessibilityWindowInfo> windows = ui.getWindows();
        noteFocusedSystemWindow(windows);
        for (AccessibilityWindowInfo window : windows) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_SYSTEM || !window.isFocused()) continue;
            AccessibilityNodeInfo node = window.getRoot();
            return inPackage(node, pkg) ? node : null;
        }
        for (AccessibilityWindowInfo window : windows) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isFocused()) continue;
            AccessibilityNodeInfo node = window.getRoot();
            if (node != null) return inPackage(node, pkg) ? node : null;
        }
        AccessibilityNodeInfo node = ui.getRootInActiveWindow();
        return inPackage(node, pkg) ? node : null;
    }

    private void acknowledgeImmersiveHelpIfPresent() {
        if (acknowledgedImmersiveHelp) return;
        // The editor enters immersive mode on a clean guest. Treat the OS's
        // first-run "Viewing full screen" lesson like a user, not by changing
        // settings or clicking the background app. Never dismiss unknown
        // system UI, ANR, security or permission dialogs here.
        List<AccessibilityNodeInfo> confirmations = new ArrayList<>();
        String evidence = "";
        for (AccessibilityWindowInfo window : ui.getWindows()) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_SYSTEM
                    || !window.isFocused() || !window.isActive()) continue;
            AccessibilityNodeInfo node = window.getRoot();
            String pkg = node == null ? "" : string(node.getPackageName());
            String title = string(window.getTitle());
            if (!GalleryImmersiveHelp.matchesWindow(title, pkg,
                    window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM,
                    window.isFocused(), window.isActive())) continue;
            List<AccessibilityNodeInfo> controls = new ArrayList<>();
            walk(node, n -> inPackage(n, pkg) && !GalleryImmersiveHelp.controlTag(pkg, id(n)).isEmpty(),
                    controls, 0, true);
            int lessonTitle = 0, lessonDescription = 0;
            List<AccessibilityNodeInfo> buttons = new ArrayList<>();
            for (AccessibilityNodeInfo control : controls) {
                switch (GalleryImmersiveHelp.controlTag(pkg, id(control))) {
                    case "lesson-title": ++lessonTitle; break;
                    case "lesson-description": ++lessonDescription; break;
                    case "lesson-ok":
                        if (control.isClickable()) buttons.add(control);
                        break;
                }
            }
            if (!GalleryImmersiveHelp.matchesControls(lessonTitle, lessonDescription, buttons.size())) continue;
            confirmations.add(buttons.get(0));
            evidence = pkg + (title.isEmpty() ? "/lesson IDs" : "/window title + lesson IDs");
        }
        check(confirmations.size() <= 1, "Ambiguous Android full-screen help confirmation");
        if (confirmations.isEmpty()) return;
        check(confirmations.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK),
                "Visible Android full-screen help refused; not retrying the tap");
        acknowledgedImmersiveHelp = true;
        immersiveHelpWindow = confirmations.get(0).getWindowId();
        steps.add("Android full-screen help acknowledged (" + evidence + ")");
    }

    private void prepareEditorAfterImmersiveHelp() {
        acknowledgeImmersiveHelpIfPresent();
        if (immersiveHelpWindow < 0 || settledImmersiveHelp) return;
        final String previousAction = nextAction;
        nextAction = "settled editor after Android full-screen help";
        final GalleryImmersiveHelp.Settle gate = new GalleryImmersiveHelp.Settle();
        final long deadline = now() + 8_000L;
        do {
            final List<AccessibilityWindowInfo> windows = ui.getWindows();
            noteFocusedSystemWindow(windows);
            int foreground = -1;
            boolean lessonStillPresent = false;
            int focusedCount = 0;
            for (AccessibilityWindowInfo w : windows) {
                if (w.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                lessonStillPresent |= w.getId() == immersiveHelpWindow;
                if (!w.isFocused()) continue;
                ++focusedCount;
                if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && w.isActive()
                        && inPackage(w.getRoot(), APP)) foreground = w.getId();
            }
            if (gate.observe(now(), focusedCount == 1 ? foreground : -1, lessonStillPresent)) {
                settledImmersiveHelp = true;
                steps.add("editor focus stabilized after Android full-screen help");
                nextAction = previousAction;
                return;
            }
            SystemClock.sleep(75);
        } while (now() < deadline);
        throw new AssertionError("Android full-screen lesson or another window still interrupted editor focus");
    }

    private String failureSnapshot(Activity activity, long launchWallMs, long activitySyncMs) {
        // Any failed stage, while the obstruction can still be present. Nothing
        // here accepts or dismisses a system surface.
        try { noteFocusedSystemWindow(ui.getWindows()); } catch (RuntimeException ignored) { }
        return "; failureEvidence={pid=" + Process.myPid() + " sdk=" + Build.VERSION.SDK_INT
                + " targetSdk=" + context.getApplicationInfo().targetSdkVersion
                + " activitySyncMs=" + activitySyncMs + " systemIncidents=" + systemIncidents.values()
                + " " + focusedSystemSignals() + " " + activityFlags(activity)
                + " " + targetExitSignals(launchWallMs) + "}";
    }

    private void noteFocusedSystemWindow(List<AccessibilityWindowInfo> windows) {
        if (activityLaunchTick == 0 || systemIncidents.size() >= 8) return;
        try {
            for (AccessibilityWindowInfo window : windows) {
                if (!window.isFocused() || window.getType() != AccessibilityWindowInfo.TYPE_SYSTEM
                        || window.getDisplayId() != Display.DEFAULT_DISPLAY
                        || systemIncidents.containsKey(window.getId())) continue;
                Rect bounds = new Rect();
                window.getBoundsInScreen(bounds);
                final String attribution = systemWindowSignal(window);
                systemIncidents.put(window.getId(), "step=" + nextAction + " atMs=" + (now() - activityLaunchTick)
                        + " rect=" + bounds.toShortString() + " " + attribution);
                if (captureSyntheticModal && !sentModalCapture
                        && !attribution.contains("immersive-lesson-window")
                        && !attribution.contains("lesson-title")
                        && GalleryImmersiveHelp.trustedOwner(packageSummary(window.getRoot()))) {
                    captureSyntheticDialog(window, bounds);
                }
            }
        } catch (RuntimeException ignored) { /* Evidence cannot change an action or give it authority. */ }
    }

    private void captureSyntheticDialog(AccessibilityWindowInfo window, Rect bounds) {
        // This is an opt-in rehearsal on a blank emulator with one synthetic image.
        // Never retain a screenshot of the whole screen, status bar, or other windows.
        if (!window.isActive() || bounds.width() < 120 || bounds.height() < 100
                || bounds.width() > 1120 || bounds.height() > 850) return;
        sentModalCapture = true; // only one attempt, no repeated screenshots
        Bitmap screen = ui.takeScreenshot();
        if (screen == null) return;
        try {
            if (bounds.left < 16 || bounds.top < screen.getHeight() / 6
                    || bounds.right > screen.getWidth() - 16 || bounds.bottom > 5 * screen.getHeight() / 6
                    || !stillFocusedSystemWindow(window.getId(), bounds)) return;
            Bitmap crop = Bitmap.createBitmap(screen, bounds.left, bounds.top, bounds.width(), bounds.height());
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (crop.compress(Bitmap.CompressFormat.PNG, 100, out) && out.size() <= 96 * 1024) {
                    Bundle evidence = new Bundle();
                    evidence.putString("gallery_failure_modal_png", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP));
                    instrument.sendStatus(0, evidence);
                }
            } finally { if (crop != screen) crop.recycle(); }
        } finally { screen.recycle(); }
    }

    private boolean stillFocusedSystemWindow(int id, Rect expected) {
        for (AccessibilityWindowInfo window : ui.getWindows()) {
            if (window.getId() != id || !window.isFocused() || !window.isActive()
                    || window.getType() != AccessibilityWindowInfo.TYPE_SYSTEM
                    || window.getDisplayId() != Display.DEFAULT_DISPLAY
                    || !GalleryImmersiveHelp.trustedOwner(packageSummary(window.getRoot()))) continue;
            Rect now = new Rect();
            window.getBoundsInScreen(now);
            return expected.equals(now);
        }
        return false;
    }

    private String focusedSystemSignals() {
        try {
            final List<String> signals = new ArrayList<>();
            for (AccessibilityWindowInfo window : ui.getWindows()) {
                if (!window.isFocused() || window.getType() != AccessibilityWindowInfo.TYPE_SYSTEM
                        || window.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                signals.add(systemWindowSignal(window));
                if (signals.size() >= 4) break;
            }
            return "focusedSystem=" + signals;
        } catch (RuntimeException unavailable) {
            return "focusedSystem=unavailable";
        }
    }

    private String systemWindowSignal(AccessibilityWindowInfo window) {
        AccessibilityNodeInfo system = window.getRoot();
        final String owner = packageSummary(system);
        if (!GalleryImmersiveHelp.trustedOwner(owner)) return "unattributed-system-window";
        final Set<String> recognized = new LinkedHashSet<>();
        final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        walk(system, n -> inPackage(n, owner) && n.isVisibleToUser()
                && n.getWindowId() == window.getId()
                && (!GalleryStartupDiagnostics.resource(id(n)).isEmpty()
                    || !GalleryStartupDiagnostics.textSignal(text(n)).isEmpty()
                    || !GalleryStartupDiagnostics.textSignal(desc(n)).isEmpty()), nodes, 0, false);
        for (AccessibilityNodeInfo node : nodes) {
            if (recognized.size() >= 16) break;
            String role = GalleryStartupDiagnostics.resource(id(node));
            String label = GalleryStartupDiagnostics.textSignal(text(node));
            if (label.isEmpty()) label = GalleryStartupDiagnostics.textSignal(desc(node));
            recognized.add((role.isEmpty() ? "text-only" : role) + ":"
                    + GalleryStartupDiagnostics.viewClass(string(node.getClassName()))
                    + (label.isEmpty() ? "" : ":" + label));
        }
        return owner + "@" + window.getId() + "/"
                + GalleryStartupDiagnostics.title(string(window.getTitle())) + "/"
                + GalleryStartupDiagnostics.viewClass(string(system.getClassName())) + recognized;
    }

    private static String activityFlags(Activity activity) {
        // A wedged UI thread must not make the diagnostic call wait forever.
        FutureTask<String> query = new FutureTask<>(() -> "activity=responsive"
                + "/activeFocus=" + activity.hasWindowFocus() + "/finishing=" + activity.isFinishing()
                + "/destroyed=" + activity.isDestroyed()
                + "/decorShown=" + activity.getWindow().getDecorView().isShown());
        try {
            if (new Handler(Looper.getMainLooper()).post(query)) return query.get(650, TimeUnit.MILLISECONDS);
        } catch (Exception unavailable) {
            query.cancel(false);
        }
        return "activity=flags-unavailable";
    }

    private String targetExitSignals(long launchWallMs) {
        try {
            ActivityManager am = context.getSystemService(ActivityManager.class);
            if (am == null) return "targetExits=unavailable";
            List<String> exits = new ArrayList<>();
            for (ApplicationExitInfo entry : am.getHistoricalProcessExitReasons(APP, 0, 5)) {
                // Numeric public OS fields only. Never attach a description, process
                // name/subprocess suffix, trace, tombstone, or user state.
                exits.add("pid=" + entry.getPid() + "/reason=" + entry.getReason() + "/status=" + entry.getStatus()
                        + "/importance=" + entry.getImportance() + "/exitVsLaunchMs="
                        + (entry.getTimestamp() - launchWallMs));
            }
            return "targetExits=" + exits;
        } catch (RuntimeException unavailable) {
            return "targetExits=unavailable";
        }
    }

    private String windowSnapshot() {
        try {
            List<String> results = new ArrayList<>();
            AccessibilityNodeInfo active = ui.getRootInActiveWindow();
            results.add("activePkg=" + packageSummary(active));
            for (AccessibilityWindowInfo window : ui.getWindows()) {
                if (results.size() >= 12) break;
                AccessibilityNodeInfo n = window.getRoot();
                Rect bounds = new Rect();
                window.getBoundsInScreen(bounds);
                String type = windowType(window.getType()) + "@" + window.getLayer()
                        + (window.isFocused() ? "/focused" : "")
                        + (window.isActive() ? "/active" : "")
                        + "/" + GalleryImmersiveHelp.titleTag(string(window.getTitle()))
                        + " " + bounds.toShortString();
                List<AccessibilityNodeInfo> controls = new ArrayList<>();
                if (inPackage(n, APP)) {
                    walk(n, node -> id(node).matches("(?:" + APP.replace(".", "\\.") + ":id/)?ar_[a-z0-9_]{1,48}")
                            || knownSelectors.contains(text(node)) || knownSelectors.contains(desc(node)), controls, 0, false);
                } else if (window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) {
                    String pkg = packageSummary(n);
                    if (GalleryImmersiveHelp.trustedOwner(pkg)) {
                        walk(n, node -> inPackage(node, pkg)
                                && !GalleryImmersiveHelp.controlTag(pkg, id(node)).isEmpty(), controls, 0, false);
                    }
                }
                List<String> details = new ArrayList<>();
                for (AccessibilityNodeInfo node : controls) {
                    if (details.size() >= 12) break;
                    Rect rect = new Rect();
                    node.getBoundsInScreen(rect);
                    String safeLabel = knownSelectors.contains(text(node)) ? text(node)
                            : knownSelectors.contains(desc(node)) ? desc(node) : "";
                    String key = id(node).matches("(?:(?:" + APP.replace(".", "\\.") + "):id/)?ar_[a-z0-9_]{1,48}")
                            || (window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM &&
                                !GalleryImmersiveHelp.controlTag(packageSummary(n), id(node)).isEmpty())
                            ? id(node) : "";
                    if (!safeLabel.isEmpty()) {
                        key = key.isEmpty() ? safeLabel : key + "(" + safeLabel + ")";
                    }
                    details.add(key + (node.isClickable() ? "/click" : "/node")
                            + (node.isVisibleToUser() ? "/visible" : "/hidden")
                            + (node.isEnabled() ? "" : "/disabled") + " " + rect.toShortString());
                }
                results.add(type + "=" + packageSummary(n) + details);
            }
            return "windows=" + results;
        } catch (RuntimeException unavailable) {
            return "window diagnostics unavailable: " + unavailable.getClass().getSimpleName();
        }
    }

    private static String windowType(int type) {
        switch (type) {
            case AccessibilityWindowInfo.TYPE_APPLICATION: return "app";
            case AccessibilityWindowInfo.TYPE_SYSTEM: return "system";
            case AccessibilityWindowInfo.TYPE_INPUT_METHOD: return "ime";
            case AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY: return "accessibility";
            case AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY: return "magnification";
            default: return "type" + type;
        }
    }

    private static String packageSummary(AccessibilityNodeInfo node) {
        if (node == null) return "none";
        String pkg = string(node.getPackageName());
        return pkg.matches("[A-Za-z0-9_.]{1,100}") ? pkg : "unknown";
    }
    private void walk(AccessibilityNodeInfo n, Predicate<AccessibilityNodeInfo> predicate,
                      List<AccessibilityNodeInfo> result, int depth, boolean visibleOnly) {
        if (n == null || depth > 65 || result.size() >= 128) return;
        if ((!visibleOnly || (n.isEnabled() && n.isVisibleToUser())) && predicate.test(n)) result.add(n);
        for (int i=0; i<n.getChildCount(); i++) walk(n.getChild(i), predicate, result, depth+1, visibleOnly);
    }
    private List<AccessibilityNodeInfo> find(String pkg, Predicate<AccessibilityNodeInfo> predicate) {
        ArrayList<AccessibilityNodeInfo> out = new ArrayList<>();
        walk(root(pkg), predicate, out, 0, true);
        return out;
    }
    private boolean present(String pkg, Predicate<AccessibilityNodeInfo> predicate) {
        return !find(pkg,predicate).isEmpty();
    }
    private void awaitPresent(String pkg, Predicate<AccessibilityNodeInfo> p, String name, long timeout,
                              boolean editorJustOpened) {
        nextAction = name;
        long end = now()+timeout;
        do {
            if (editorJustOpened) acknowledgeImmersiveHelpIfPresent();
            if (present(pkg,p)) return;
            SystemClock.sleep(65);
        } while (now() < end);
        throw new AssertionError("Did not see " + name);
    }
    private boolean clickIfPresent(String pkg, Predicate<AccessibilityNodeInfo> p) {
        return clickIfPresent(pkg, p, root(pkg));
    }
    private boolean clickIfPresent(String pkg, Predicate<AccessibilityNodeInfo> p,
                                   AccessibilityNodeInfo scope) {
        // Compose merges text into a clickable button; API 35's legacy Picker
        // leaves the thumbnail on a child. Deduplicate by its clickable owner.
        Set<AccessibilityNodeInfo> buttons = new LinkedHashSet<>();
        for (AccessibilityNodeInfo hit : inVisibleTree(scope, p)) {
            for (AccessibilityNodeInfo a=hit; a != null; a=a.getParent()) {
                if (!pkg.contentEquals(string(a.getPackageName()))) break;
                if (a.isEnabled() && a.isVisibleToUser() && a.isClickable()) {
                    buttons.add(a); break;
                }
            }
        }
        check(buttons.size() <= 1, "Selector matched " + buttons.size() + " distinct actions in " + pkg);
        if (buttons.isEmpty()) return false;
        check(buttons.iterator().next().performAction(AccessibilityNodeInfo.ACTION_CLICK),
                "Visible user action refused; not retrying the tap");
        return true;
    }
    private boolean scrollNamedPanel(String pkg, String scrollId) {
        return scrollNamedPanel(pkg, scrollId, true);
    }

    private boolean scrollNamedPanel(String pkg, String scrollId, boolean forward) {
        // This is the real user-visible, focused scroller (including its
        // Compose accessibility range). Never split a swipe by coordinates or
        // click a hidden crop button. A nested horizontal ratio rail is not it.
        List<AccessibilityNodeInfo> lanes = find(pkg, n -> appId(n, scrollId) && n.isScrollable());
        check(lanes.size() <= 1, "More than one visible scroller with " + scrollId);
        if (lanes.isEmpty()) return false;
        AccessibilityNodeInfo lane = lanes.get(0);
        for (AccessibilityNodeInfo.AccessibilityAction action : forward ? Arrays.asList(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD) : Arrays.asList(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)) {
            if (lane.getActionList().contains(action)) return lane.performAction(action.getId());
        }
        return false;
    }
}
