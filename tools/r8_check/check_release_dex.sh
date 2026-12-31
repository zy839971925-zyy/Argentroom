#!/usr/bin/env bash
# JVM descriptors below must contain literal $ for nested classes and synthetic bridges.
# shellcheck disable=SC2016
# Argentroom for Android — assert the R8-minified dex still contains every
# member required across JNI and the separately packaged AndroidTest boundary.
# Port of spektrafilm (GPLv3) by Andrea Volpato — film modeling powered by spektrafilm.
#
# WHY THIS EXISTS
#
# R8 removed kotlin.Triple.getFirst/getSecond/getThird (and the kotlin.Pair pair)
# from every release APK this project has shipped. proguard-rules.pro keeps
# com.argentroom.engine.**, so GrainParams.getAgxParticleScale() survived and
# returned a real Triple — but nothing in BYTECODE ever calls Triple.getFirst.
# The only caller is spektra_jni.cpp, by literal string, which R8 cannot see. So
# it shrank them as unreachable.
#
# `-dontobfuscate` did not save us: it prevents RENAMING, not REMOVAL.
#
# Consequence: 19 engine params (grain particle scale, density min, uniformity,
# halation scatter/strength, four coupler gammas, camera UV/IR, scanner unsharp,
# crop centre/size) marshalled as 0.0 on every release render, with no crash and
# no log. Zero grain particle scale is degenerate — that is why the slide route
# rendered a flat constant.
#
# NOTHING THAT COMPILES OR LINKS CAN CATCH THIS. The native side builds and links
# fine; the Kotlin side builds fine; the host parity suite never runs R8 or JNI.
# The defect only exists in the shrunk dex. So this check reads the dex.
#
# USAGE
#   tools/r8_check/check_release_dex.sh <path-to-minified.apk> [build-tools-dir] [matching-androidTest.apk]
# In CI, run it after :app:assembleRelease (see .github/workflows/release.yml).
set -euo pipefail
shopt -s nullglob

APK="${1:-}"
BT="${2:-${ANDROID_HOME:-/opt/android-sdk}/build-tools/36.0.0}"
TEST_APK="${3:-}"

# With no APK argument, look where :app:assembleRelease puts one. A tool that
# prints a usage line when the obvious artifact is sitting right there invites
# being run once, ignored, and forgotten -- and this check exists precisely
# because a silent absence shipped.
if [ -z "$APK" ]; then
    GUESS="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)/app/build/outputs/apk/release"
    candidates=("$GUESS"/*.apk)
    if [ "${#candidates[@]}" -gt 1 ]; then
        echo "FAIL: multiple release APKs; pass the intended candidate explicitly"
        exit 2
    elif [ "${#candidates[@]}" -eq 1 ]; then
        APK="${candidates[0]}"
        echo "no APK given; using $APK"
    fi
fi
[ -n "$APK" ] || { echo "usage: $0 <apk> [build-tools-dir]"; echo "  (and no APK found under app/build/outputs/apk/release/ to fall back on)"; exit 2; }
[ -f "$APK" ] || { echo "FAIL: no such APK: $APK"; exit 2; }

DEXDUMP="$BT/dexdump"
# Android build-tools use an .exe suffix on Windows. Git Bash often resolves it
# transparently, but CI shells are not required to; make the host choice explicit.
if [ ! -x "$DEXDUMP" ] && [ -x "$BT/dexdump.exe" ]; then
    DEXDUMP="$BT/dexdump.exe"
fi
# A MISSING TOOL MUST FAIL, NOT PASS. The whole point of this script is to catch
# a silent absence; a silently skipped check would be the same class of bug.
[ -x "$DEXDUMP" ] || { echo "FAIL: dexdump not found at $DEXDUMP — cannot verify the dex. Install build-tools or pass its path as \$2."; exit 2; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
unzip -oq "$APK" 'classes*.dex' -d "$WORK"
DEXES=("$WORK"/classes*.dex)
[ "${#DEXES[@]}" -gt 0 ] || { echo "FAIL: no classes*.dex inside $APK"; exit 2; }

# This string belongs to the 170+ field comparison compiled ONLY into JVM/device tests.
# Search the final DEX, not a possibly R8-renamed class descriptor.
if LC_ALL=C grep -aFq 'rich Params typed sentinel mismatch:' "${DEXES[@]}"; then
    echo "FAIL: editor fixture expectation table leaked into the production APK"; exit 1
fi

DUMP="$WORK/dump.txt"
for d in "${DEXES[@]}"; do "$DEXDUMP" "$d" >> "$DUMP"; done
[ -s "$DUMP" ] || { echo "FAIL: dexdump produced no output — the parse below would be vacuous"; exit 2; }

# Guard against source drift: if spektra_jni.cpp starts crossing a kotlin type
# this script does not know about, say so rather than silently checking less.
# The original bug was a list (the keep rules) drifting from reality.
JNI="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../engine/spektra-core/src/main/cpp" && pwd)/spektra_jni.cpp"
if [ -f "$JNI" ]; then
    FOUND=$(grep -o 'Lkotlin/[A-Za-z]*;' "$JNI" | sort -u | tr '\n' ' ')
    EXPECTED="Lkotlin/Pair; Lkotlin/Triple; "
    if [ "$FOUND" != "$EXPECTED" ]; then
        echo "FAIL: spektra_jni.cpp crosses kotlin types this check does not cover."
        echo "      found in source: $FOUND"
        echo "      covered here   : $EXPECTED"
        echo "      Extend this script (and proguard-rules.pro) before shipping."
        exit 1
    fi
fi

# Record requirements first. Searching the entire dump once per getter, overload
# and superclass made this gate scale with the product of app size and ABI size.
# The verifier pairs names with their own type and section in one pass. The
# Kotlin multifile facades below need superclass edges, not declared methods.
BOUNDARIES="$WORK/boundaries.tsv"
check_class() {
    printf '%s\tclass\n' "$1" >> "$BOUNDARIES"
}
check_member() {
    printf '%s\t%s\t%s\t%s\n' "$1" "$2" "$3" "${4:-}" >> "$BOUNDARIES"
}
check_superclass_ancestor() {
    printf '%s\tancestor\t%s\n' "$1" "$2" >> "$BOUNDARIES"
}
check_direct_interface() {
    printf '%s\tinterface\t%s\n' "$1" "$2" >> "$BOUNDARIES"
}

echo "checking $(basename "$APK") for the members spektra_jni.cpp resolves by string"
for m in getFirst getSecond getThird; do check_member "Lkotlin/Triple;" method "$m" "()Ljava/lang/Object;"; done
for m in getFirst getSecond; do check_member "Lkotlin/Pair;" method "$m" "()Ljava/lang/Object;"; done

# The release instrumentation APK is compiled separately and calls these public
# APIs on the already-minified target APK. R8 cannot see that call edge and may
# otherwise inline/remove cancel(), producing a device-only NoSuchMethodError.
for token in \
    "Lcom/argentroom/pngwriter/PngCancellationToken;" \
    "Lcom/argentroom/tiffwriter/TiffCancellationToken;"
do
    check_member "$token" method "<init>" "()V"
    check_member "$token" method "cancel" "()V"
done

# App-owned ABI invoked from the separate release AndroidTest APK. A source keep
# rule is not evidence: assert the exact field types and method prototypes that
# the test dex resolves after the target APK has been minified.
check_member 'Lcom/argentroom/app/export/PendingExportBackend$DefaultImpls;' method 'pendingTokens' '(Lcom/argentroom/app/export/PendingExportBackend;)Ljava/util/Set;'
check_member 'Lcom/argentroom/app/render/EngineHolder;' field 'INSTANCE' 'Lcom/argentroom/app/render/EngineHolder;'
check_member 'Lcom/argentroom/app/render/EngineHolder;' method 'get' '(Landroid/content/Context;)Lcom/argentroom/engine/SpektraEngine;'
check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' field 'INSTANCE' 'Lcom/argentroom/app/export/ExportWorkRuntime;'
check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method 'getState' '()Lkotlinx/coroutines/flow/StateFlow;'
check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method 'launch' '(Landroid/content/Context;Lcom/argentroom/app/export/ExportFormat;JLkotlin/jvm/functions/Function1;)Ljava/lang/Long;'
check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method 'cancel' '(J)Z'
check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method 'claimFinished' '(J)Lcom/argentroom/app/export/ExportTerminalOutcome;'
check_member 'Lcom/argentroom/app/export/ExportRuntimeState$Finished;' method 'getRunId' '()J'
check_member 'Lcom/argentroom/app/export/ExportRuntimeState$Finished;' method 'getOutcome' '()Lcom/argentroom/app/export/ExportTerminalOutcome;'
check_member 'Lcom/argentroom/app/export/ExportRuntimeState$Running;' method 'getRunId' '()J'
check_member 'Lcom/argentroom/app/export/ExportTerminalOutcome$Success;' method '<init>' '(Lcom/argentroom/app/export/ExportFormat;JLandroid/graphics/Bitmap;JLcom/argentroom/app/export/ExportPhaseSnapshot;Ljava/lang/String;Ljava/lang/String;)V'
check_member 'Lcom/argentroom/app/export/ExportPhaseSnapshot;' method '<init>' '(JJJJJJ)V'
check_member 'Lcom/argentroom/app/export/ExportFormat;' field 'PNG16' 'Lcom/argentroom/app/export/ExportFormat;'
check_class 'Lcom/argentroom/app/export/ExportRuntimeState$Idle;'
check_class 'Lcom/argentroom/app/export/ExportTerminalOutcome$Cancelled;'

# Ticket #139's separate test APK has exactly one target-app bridge. Assert every descriptor the
# instrumentation resolves so a passing source keep rule can never hide a broken final APK.
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' field 'INSTANCE' 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'arm' '(Ljava/util/function/BiConsumer;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'reset' '()V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'requestDestination' '(Ljava/lang/String;)J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'currentDestination' '()Ljava/lang/String;'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'hostGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'checkpointGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'requestSourceProbe' '(Ljava/lang/String;)J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'currentProbeSource' '()Ljava/lang/String;'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'sourceRetirementGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'liveEditorReadyGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'livePreviewGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'currentLivePreviewSource' '()Ljava/lang/String;'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'previewCompletionEnteredGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'previewCompletionCleanupGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'overlayDraftGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'currentOverlayDraftTool' '()Ljava/lang/String;'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'requestExportProbe' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'exportProbeHandledGeneration' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyRevokedExportProbe' '(J)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'prepareActivityProbe' '(Landroid/content/Context;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'prepareAuthorizedMaskActivityProbe' '(Landroid/content/Context;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyActivityCursor' '(Landroid/content/Context;Ljava/lang/String;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'expectActivityExportRun' '(J)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyOverlayDraft' '(JLjava/lang/String;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'prepareProcessDeathProbe' '(Landroid/content/Context;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'beginProcessDeathExportProbe' '(Landroid/content/Context;)J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyProcessDeathSeedAfterLaunch' '(Landroid/content/Context;J)Ljava/lang/String;'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'abortProcessDeathExportProbe' '(J)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyProcessRecoveryBeforeLaunch' '(Landroid/content/Context;)Ljava/lang/String;'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyProcessRecoveryAfterLaunch' '(Landroid/content/Context;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifySourceProbeAfterSwitch' '(Landroid/content/Context;Ljava/lang/String;J)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyLiveEditorCursor' '(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'armCompletedPreviewProbe' '()J'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'releaseCompletedPreviewProbe' '(J)V'
check_member 'Lcom/argentroom/app/diagnostics/Ticket139EditorTestBridge;' method 'verifyCompletedPreviewProbe' '(J)V'

# Ticket #181's accessibility scan (same test APK) walks the editor categories by tab label.
check_member 'Lcom/argentroom/app/editor/Category;' method 'values' '()[Lcom/argentroom/app/editor/Category;'
check_member 'Lcom/argentroom/app/editor/Category;' method 'getLabelRes' '()I'
check_member 'Lcom/argentroom/app/editor/Category;' field 'GRAIN' 'Lcom/argentroom/app/editor/Category;'

# Ticket #177's benchmark phase drives the production export path across the APK boundary.
check_member 'Lcom/argentroom/app/render/ImagePipelineKt;' method 'decodeToLinearProPhoto' '(Landroid/content/Context;Landroid/net/Uri;ILkotlin/jvm/functions/Function0;Lcom/argentroom/app/render/DecodeTimings;ZLjava/lang/Long;ZLjava/lang/Double;Lcom/argentroom/app/editor/ExifOrientation;Lcom/argentroom/app/editor/SourceRotation;)Lcom/argentroom/engine/LinearImage;'
check_member 'Lcom/argentroom/app/render/ImagePipelineKt;' method 'decodeToLinearProPhoto$default' '(Landroid/content/Context;Landroid/net/Uri;ILkotlin/jvm/functions/Function0;Lcom/argentroom/app/render/DecodeTimings;ZLjava/lang/Long;ZLjava/lang/Double;Lcom/argentroom/app/editor/ExifOrientation;Lcom/argentroom/app/editor/SourceRotation;ILjava/lang/Object;)Lcom/argentroom/engine/LinearImage;'
check_member 'Lcom/argentroom/app/render/ImagePipelineKt;' method 'bitmapToLinearProPhoto' '(Landroid/graphics/Bitmap;ZLkotlin/jvm/functions/Function0;Lcom/argentroom/app/render/DecodeTimings;ZZ)Lcom/argentroom/engine/LinearImage;'
check_member 'Lcom/argentroom/app/render/ImagePipelineKt;' method 'bitmapToLinearProPhoto$default' '(Landroid/graphics/Bitmap;ZLkotlin/jvm/functions/Function0;Lcom/argentroom/app/render/DecodeTimings;ZZILjava/lang/Object;)Lcom/argentroom/engine/LinearImage;'
# #174 observes the original/compare transfer through the public image API.
check_member 'Lcom/argentroom/engine/LinearImage;' method '<init>' '(Ljava/nio/ByteBuffer;IILjava/lang/String;)V'
check_member 'Lcom/argentroom/app/render/ImagePipelineKt;' method 'linearToDisplayArgb' '(Lcom/argentroom/engine/LinearImage;)[I'
# #198: the bench's decode breakdown sink; app code never constructs or reads it.
check_member 'Lcom/argentroom/app/render/DecodeTimings;' method '<init>' '()V'
check_member 'Lcom/argentroom/app/render/DecodeTimings;' method 'getBitmapDecodeMs' '()J'
check_member 'Lcom/argentroom/app/render/DecodeTimings;' method 'getGetPixelsMs' '()J'
check_member 'Lcom/argentroom/app/render/DecodeTimings;' method 'getConvertMs' '()J'
check_member 'Lcom/argentroom/app/render/DecodeTimings;' method 'getUsedNativeIngress' '()Z'
check_member 'Lcom/argentroom/app/export/GalleryExportKt;' method 'saveSimResultAsTiff' '(Landroid/content/Context;Lcom/argentroom/engine/SimResult;Lcom/argentroom/app/export/OutputDescriptor;Ljava/lang/String;Lkotlin/jvm/functions/Function1;Lkotlin/jvm/functions/Function3;Lkotlin/jvm/functions/Function2;Lkotlin/jvm/functions/Function1;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lcom/argentroom/app/export/GalleryExportKt;' method 'saveSimResultAsTiff$default' '(Landroid/content/Context;Lcom/argentroom/engine/SimResult;Lcom/argentroom/app/export/OutputDescriptor;Ljava/lang/String;Lkotlin/jvm/functions/Function1;Lkotlin/jvm/functions/Function3;Lkotlin/jvm/functions/Function2;Lkotlin/jvm/functions/Function1;Lkotlin/coroutines/Continuation;ILjava/lang/Object;)Ljava/lang/Object;'
check_member 'Lcom/argentroom/app/export/GalleryExportKt;' method 'saveSimResultAsPng16' '(Landroid/content/Context;Lcom/argentroom/engine/SimResult;Lcom/argentroom/app/export/OutputDescriptor;Ljava/lang/String;Lkotlin/jvm/functions/Function1;Lkotlin/jvm/functions/Function3;Lkotlin/jvm/functions/Function2;Lkotlin/jvm/functions/Function1;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lcom/argentroom/app/export/GalleryExportKt;' method 'saveSimResultAsPng16$default' '(Landroid/content/Context;Lcom/argentroom/engine/SimResult;Lcom/argentroom/app/export/OutputDescriptor;Ljava/lang/String;Lkotlin/jvm/functions/Function1;Lkotlin/jvm/functions/Function3;Lkotlin/jvm/functions/Function2;Lkotlin/jvm/functions/Function1;Lkotlin/coroutines/Continuation;ILjava/lang/Object;)Ljava/lang/Object;'
# #174's output-contract check packs a reference row and calls the 3-argument helper.
check_member 'Lcom/argentroom/app/render/DisplayBitmapsKt;' method 'packToArgb' '([F[II)V'
check_member 'Lcom/argentroom/app/render/DisplayBitmapsKt;' method 'simResultToBitmap$default' '(Ljava/nio/ByteBuffer;IILcom/argentroom/engine/ColorSpace;ILjava/lang/Object;)Landroid/graphics/Bitmap;'
check_member 'Lcom/argentroom/app/render/DisplayBitmapsKt;' method 'simResultToBitmapGraded' '(Lcom/argentroom/engine/SimResult;ZFFFLjava/util/List;Lcom/argentroom/engine/RenderCancellation;)Landroid/graphics/Bitmap;'
# The instrumentation calls these with default arguments, so the call it actually makes is the
# synthetic $default bridge; both it and the full method are pinned to today's prototypes
# (the old 3-arg toParams / 3-arg attachRenderedGainmap entries had drifted after new params).
check_member 'Lcom/argentroom/app/look/ParamsState;' method 'toParams' '(Ljava/lang/Integer;Ljava/lang/Float;ZLjava/lang/String;Ljava/lang/String;)Lcom/argentroom/engine/SpektraParams;'
check_member 'Lcom/argentroom/app/look/ParamsState;' method 'toParams$default' '(Lcom/argentroom/app/look/ParamsState;Ljava/lang/Integer;Ljava/lang/Float;ZLjava/lang/String;Ljava/lang/String;ILjava/lang/Object;)Lcom/argentroom/engine/SpektraParams;'
check_member 'Lcom/argentroom/app/settings/AppSettingsKt;' method 'forAppExport' '(Lcom/argentroom/engine/SpektraParams;ZZ)Lcom/argentroom/engine/SpektraParams;'
check_member 'Lcom/argentroom/app/look/BuiltInPresets;' method 'load' '(Landroid/content/Context;)Ljava/util/List;'
check_member 'Lcom/argentroom/app/export/ExportClock;' method 'exifDateTime' '()Ljava/lang/String;'
# #179/#140: the benchmark also drives the export cache and the render-derived gain map.
check_member 'Lcom/argentroom/app/export/ExportCaches;' method 'of' '(Landroid/content/Context;)Lcom/argentroom/app/export/ExportCache;'
check_member 'Lcom/argentroom/app/export/ExportCaches;' method 'contractVersionOf' '(Landroid/content/Context;)Ljava/lang/String;'
check_member 'Lcom/argentroom/app/export/ExportCache;' method 'get' '(Ljava/lang/String;Lkotlin/jvm/functions/Function0;)Lcom/argentroom/app/export/ExportCacheEntry;'
check_member 'Lcom/argentroom/app/export/ExportCache;' method 'get$default' '(Lcom/argentroom/app/export/ExportCache;Ljava/lang/String;Lkotlin/jvm/functions/Function0;ILjava/lang/Object;)Lcom/argentroom/app/export/ExportCacheEntry;'
check_member 'Lcom/argentroom/app/export/ExportCache;' method 'adopt' '(Ljava/lang/String;Ljava/io/File;JLjava/lang/String;)Z'
check_member 'Lcom/argentroom/app/export/ExportCacheKey;' method 'digestSource' '(Lkotlin/jvm/functions/Function0;)Lkotlin/Pair;'
check_member 'Lcom/argentroom/app/export/GalleryExportKt;' method 'attachRenderedGainmap' '(Lcom/argentroom/engine/SimResult;Landroid/graphics/Bitmap;Lcom/argentroom/app/export/OutputDescriptor;Lcom/argentroom/app/look/BorderLayout;Lcom/argentroom/app/render/SceneLuma;)Lcom/argentroom/app/export/HdrGainMap$Result;'
check_member 'Lcom/argentroom/app/export/GalleryExportKt;' method 'attachRenderedGainmap$default' '(Lcom/argentroom/engine/SimResult;Landroid/graphics/Bitmap;Lcom/argentroom/app/export/OutputDescriptor;Lcom/argentroom/app/look/BorderLayout;Lcom/argentroom/app/render/SceneLuma;ILjava/lang/Object;)Lcom/argentroom/app/export/HdrGainMap$Result;'
# The opt-in JPEG/R probe crosses the same app/test APK boundary. Check the
# actual member descriptors, not just a successful in-memory host encode.
check_member 'Lcom/argentroom/app/export/ExportExifKt;' method 'readSourceExif' '(Landroid/content/Context;Landroid/net/Uri;Z)Lcom/argentroom/app/export/SourceExif;'
check_member 'Lcom/argentroom/app/export/ExportExifKt;' method 'writeExifToPath' '(Ljava/lang/String;Lcom/argentroom/app/export/SourceExif;IILcom/argentroom/app/export/OutputExifColorSpace;)V'
check_member 'Lcom/argentroom/app/export/ExportFormat;' field 'ULTRA_HDR' 'Lcom/argentroom/app/export/ExportFormat;'
check_member 'Lcom/argentroom/app/export/HdrGainMap$Result;' method 'getExposureMatch' '()F'
check_member 'Lcom/argentroom/app/export/HdrGainMap$Result;' method 'getRatioMax' '()F'
check_member 'Lcom/argentroom/app/export/OutputBitDepth;' field 'UINT8' 'Lcom/argentroom/app/export/OutputBitDepth;'
check_member 'Lcom/argentroom/app/export/OutputDescriptor$Companion;' method 'rendered' '(Lcom/argentroom/app/export/ExportFormat;Lcom/argentroom/engine/ColorSpace;ZLcom/argentroom/app/export/OutputBitDepth;)Lcom/argentroom/app/export/OutputDescriptor;'
check_member 'Lcom/argentroom/app/export/OutputDescriptor;' field 'Companion' 'Lcom/argentroom/app/export/OutputDescriptor$Companion;'
check_member 'Lcom/argentroom/app/export/OutputDescriptor;' method 'getMetadata' '()Lcom/argentroom/app/export/OutputMetadataPolicy;'
check_member 'Lcom/argentroom/app/export/OutputMetadataPolicy;' method 'getExifColorSpace' '()Lcom/argentroom/app/export/OutputExifColorSpace;'
check_member 'Lcom/argentroom/app/render/DisplayBitmapsKt;' method 'simResultToBitmap' '(Ljava/nio/ByteBuffer;IILcom/argentroom/engine/ColorSpace;)Landroid/graphics/Bitmap;'
check_member 'Lcom/argentroom/app/render/SceneLuma;' method '<init>' '(II[F)V'
check_member 'Lcom/argentroom/engine/ColorSpace;' field 'SRGB' 'Lcom/argentroom/engine/ColorSpace;'
check_member 'Lcom/argentroom/engine/SimResult$Companion;' method 'fromExternalBuffer' '(Ljava/nio/ByteBuffer;IILcom/argentroom/engine/ColorSpace;Lkotlin/jvm/functions/Function1;)Lcom/argentroom/engine/SimResult;'
check_member 'Lcom/argentroom/engine/SimResult;' field 'Companion' 'Lcom/argentroom/engine/SimResult$Companion;'
check_member 'Lcom/argentroom/engine/SimResult;' method 'close' '()V'
check_member 'Lkotlin/io/CloseableKt;' method 'closeFinally' '(Ljava/io/Closeable;Ljava/lang/Throwable;)V'
check_member 'Lkotlin/jvm/internal/Ref$ObjectRef;' method '<init>' '()V'

# Kotlin's inline runCatching/Result calls in the separately packaged release
# AndroidTest APK resolve this JVM ABI from the already-minified target APK.
# Those call edges are invisible to target-app R8. Checking the exact emitted
# members keeps this a physical-dex contract instead of a keep-rule assumption.
check_member 'Lkotlin/Result;' field 'Companion' 'Lkotlin/Result$Companion;'
check_member 'Lkotlin/Result;' method 'constructor-impl' '(Ljava/lang/Object;)Ljava/lang/Object;'
check_member 'Lkotlin/Result;' method 'exceptionOrNull-impl' '(Ljava/lang/Object;)Ljava/lang/Throwable;'
check_class 'Lkotlin/Result$Companion;'
check_class 'Lkotlin/Result$Failure;'
check_member 'Lkotlin/ResultKt;' method 'createFailure' '(Ljava/lang/Throwable;)Ljava/lang/Object;'
check_member 'Lkotlin/ResultKt;' method 'throwOnFailure' '(Ljava/lang/Object;)V'

# Complete non-platform runtime ABI referenced by the one release AndroidTest
# dex: 41 executable/prototype Kotlin/coroutines types, two fields and 35 methods when
# combined with Result above. The test APK defines none of these fallback types.
check_member 'Lkotlin/KotlinNothingValueException;' method '<init>' '()V'
check_superclass_ancestor 'Lkotlin/collections/CollectionsKt;' 'Lkotlin/collections/CollectionsKt__IterablesKt;'
check_superclass_ancestor 'Lkotlin/collections/CollectionsKt;' 'Lkotlin/collections/CollectionsKt__CollectionsKt;'
check_member 'Lkotlin/collections/CollectionsKt__IterablesKt;' method 'collectionSizeOrDefault' '(Ljava/lang/Iterable;I)I'
check_member 'Lkotlin/collections/CollectionsKt__CollectionsKt;' method 'throwCountOverflow' '()V'
check_member 'Lkotlin/collections/IntIterator;' method 'nextInt' '()I'
check_superclass_ancestor 'Lkotlin/coroutines/intrinsics/IntrinsicsKt;' 'Lkotlin/coroutines/intrinsics/IntrinsicsKt__IntrinsicsKt;'
check_member 'Lkotlin/coroutines/intrinsics/IntrinsicsKt__IntrinsicsKt;' method 'getCOROUTINE_SUSPENDED' '()Ljava/lang/Object;'
check_member 'Lkotlin/coroutines/jvm/internal/Boxing;' method 'boxLong' '(J)Ljava/lang/Long;'
# Kotlin 2.2 stdlib: every suspend function nulls out spilled locals through this helper.
check_member 'Lkotlin/coroutines/jvm/internal/SpillingKt;' method 'nullOutSpilledVariable' '(Ljava/lang/Object;)Ljava/lang/Object;'
check_member 'Lkotlin/jdk7/AutoCloseableKt;' method 'closeFinally' '(Ljava/lang/AutoCloseable;Ljava/lang/Throwable;)V'
check_superclass_ancestor 'Lkotlin/ranges/RangesKt;' 'Lkotlin/ranges/RangesKt___RangesKt;'
check_member 'Lkotlin/ranges/RangesKt___RangesKt;' method 'until' '(II)Lkotlin/ranges/IntRange;'
check_member 'Lkotlin/ranges/RangesKt___RangesKt;' method 'coerceAtLeast' '(JJ)J'
check_member 'Lkotlin/ranges/IntProgression;' method 'iterator' '()Ljava/util/Iterator;'
check_member 'Lkotlin/ranges/IntProgressionIterator;' method 'hasNext' '()Z'
check_member 'Lkotlin/ranges/IntProgressionIterator;' method 'nextInt' '()I'
check_member 'Lkotlinx/coroutines/AwaitKt;' method 'awaitAll' '(Ljava/util/Collection;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/BuildersKt;' method 'async$default' '(Lkotlinx/coroutines/CoroutineScope;Lkotlin/coroutines/CoroutineContext;Lkotlinx/coroutines/CoroutineStart;Lkotlin/jvm/functions/Function2;ILjava/lang/Object;)Lkotlinx/coroutines/Deferred;'
check_member 'Lkotlinx/coroutines/BuildersKt;' method 'launch$default' '(Lkotlinx/coroutines/CoroutineScope;Lkotlin/coroutines/CoroutineContext;Lkotlinx/coroutines/CoroutineStart;Lkotlin/jvm/functions/Function2;ILjava/lang/Object;)Lkotlinx/coroutines/Job;'
check_member 'Lkotlinx/coroutines/BuildersKt;' method 'runBlocking$default' '(Lkotlin/coroutines/CoroutineContext;Lkotlin/jvm/functions/Function2;ILjava/lang/Object;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/BuildersKt__BuildersKt;' method 'runBlocking$default' '(Lkotlin/coroutines/CoroutineContext;Lkotlin/jvm/functions/Function2;ILjava/lang/Object;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/BuildersKt__Builders_commonKt;' method 'async$default' '(Lkotlinx/coroutines/CoroutineScope;Lkotlin/coroutines/CoroutineContext;Lkotlinx/coroutines/CoroutineStart;Lkotlin/jvm/functions/Function2;ILjava/lang/Object;)Lkotlinx/coroutines/Deferred;'
check_member 'Lkotlinx/coroutines/BuildersKt__Builders_commonKt;' method 'launch$default' '(Lkotlinx/coroutines/CoroutineScope;Lkotlin/coroutines/CoroutineContext;Lkotlinx/coroutines/CoroutineStart;Lkotlin/jvm/functions/Function2;ILjava/lang/Object;)Lkotlinx/coroutines/Job;'
check_class 'Lkotlinx/coroutines/CompletableDeferred;'
check_direct_interface 'Lkotlinx/coroutines/CompletableDeferred;' 'Lkotlinx/coroutines/Deferred;'
check_member 'Lkotlinx/coroutines/Deferred;' method 'await' '(Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/CompletableDeferred;' method 'complete' '(Ljava/lang/Object;)Z'
check_member 'Lkotlinx/coroutines/CompletableDeferredKt;' method 'CompletableDeferred$default' '(Lkotlinx/coroutines/Job;ILjava/lang/Object;)Lkotlinx/coroutines/CompletableDeferred;'
check_member 'Lkotlinx/coroutines/CoroutineScopeKt;' method 'coroutineScope' '(Lkotlin/jvm/functions/Function2;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/DelayKt;' method 'awaitCancellation' '(Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/Dispatchers;' method 'getDefault' '()Lkotlinx/coroutines/CoroutineDispatcher;'
check_member 'Lkotlinx/coroutines/JobKt;' method 'cancelAndJoin' '(Lkotlinx/coroutines/Job;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/JobKt__JobKt;' method 'cancelAndJoin' '(Lkotlinx/coroutines/Job;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/TimeoutKt;' method 'withTimeout' '(JLkotlin/jvm/functions/Function2;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/flow/FlowKt;' method 'first' '(Lkotlinx/coroutines/flow/Flow;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/flow/FlowKt__ReduceKt;' method 'first' '(Lkotlinx/coroutines/flow/Flow;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlin/Unit;' field 'INSTANCE' 'Lkotlin/Unit;'
check_member 'Lkotlin/coroutines/jvm/internal/ContinuationImpl;' method '<init>' '(Lkotlin/coroutines/Continuation;)V'
check_member 'Lkotlin/coroutines/jvm/internal/SuspendLambda;' method '<init>' '(ILkotlin/coroutines/Continuation;)V'
check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'areEqual' '(Ljava/lang/Object;Ljava/lang/Object;)Z'
check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'checkNotNull' '(Ljava/lang/Object;)V'
check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'checkNotNull' '(Ljava/lang/Object;Ljava/lang/String;)V'
check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'checkNotNullExpressionValue' '(Ljava/lang/Object;Ljava/lang/String;)V'
check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'checkNotNullParameter' '(Ljava/lang/Object;Ljava/lang/String;)V'
check_member 'Lkotlinx/coroutines/flow/Flow;' method 'collect' '(Lkotlinx/coroutines/flow/FlowCollector;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/flow/FlowCollector;' method 'emit' '(Ljava/lang/Object;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'
check_member 'Lkotlinx/coroutines/flow/StateFlow;' method 'getValue' '()Ljava/lang/Object;'
for d in \
    'Lkotlin/coroutines/Continuation;' \
    'Lkotlin/coroutines/CoroutineContext;' \
    'Lkotlin/jvm/functions/Function0;' \
    'Lkotlin/jvm/functions/Function1;' \
    'Lkotlin/jvm/functions/Function2;' \
    'Lkotlin/jvm/internal/DefaultConstructorMarker;' \
    'Lkotlin/ranges/IntRange;' \
    'Lkotlinx/coroutines/CoroutineDispatcher;' \
    'Lkotlinx/coroutines/CoroutineScope;' \
    'Lkotlinx/coroutines/CoroutineStart;' \
    'Lkotlinx/coroutines/Deferred;' \
    'Lkotlinx/coroutines/Job;'
do
    check_class "$d"
done

# #463: every app-owned class/member the four native libraries resolve BY NAME
# (FindClass, Get*MethodID/Get*FieldID, the engine's getter-by-name param readers,
# and every JNI-exported native method), generated from the C++ sources by
# jni_inventory.py so the list cannot drift. The hand-written Pair/Triple lines
# above stay as the documented origin of this check. Today these all survive only
# because proguard-rules.pro keeps com.argentroom.** wholesale; this is what
# makes narrowing that rule safe.
PY=""
for cand in python3 python; do
    if command -v "$cand" >/dev/null 2>&1 && "$cand" -c 'import sys; sys.exit(sys.version_info < (3, 9))' 2>/dev/null; then
        PY="$cand"; break
    fi
done
# A missing interpreter must fail, not skip: a skipped inventory is a silent pass.
[ -n "$PY" ] || { echo "FAIL: python 3.9+ not found — cannot generate the JNI inventory"; exit 2; }
# In the release workflow, compare the separately compiled witness's actual
# invoke instructions as well. This supplements (never replaces) static ABI
# requirements and does not rebuild or change either artifact.
if [[ -n "$TEST_APK" ]]; then
    test -s "$TEST_APK" || { echo "FAIL: instrumentation APK missing"; exit 2; }
    mkdir "$WORK/witness"
    unzip -oq "$TEST_APK" 'classes*.dex' -d "$WORK/witness"
    witness=("$WORK/witness"/classes*.dex)
    (("${#witness[@]}" > 0)) || { echo "FAIL: instrumentation APK contains no DEX"; exit 2; }
    for d in "${witness[@]}"; do "$DEXDUMP" -d "$d"; done |
        "$PY" "$(dirname "${BASH_SOURCE[0]}")/instrumentation_calls.py" >> "$BOUNDARIES"
fi
INVENTORY="$WORK/jni_inventory.tsv"
"$PY" "$(dirname "${BASH_SOURCE[0]}")/jni_inventory.py" > "$INVENTORY" \
    || { echo "FAIL: jni_inventory.py could not attribute every JNI literal (see above)"; exit 1; }
[ -s "$INVENTORY" ] || { echo "FAIL: jni_inventory.py produced no requirements — the check would be vacuous"; exit 2; }
if ! "$PY" "$(dirname "${BASH_SOURCE[0]}")/dex_boundary.py" "$DUMP" "$BOUNDARIES" "$INVENTORY"; then
    echo
    echo "release-dex: FAILED — the minified APK is missing a required JNI/test boundary member."
    echo "Fix the matching keep rule in app/proguard-rules.pro before shipping."
    echo "spektra_jni.cpp also falls back to Pair/Triple backing fields, but do not rely on that alone."
    exit 1
fi
echo "release-dex: OK"
