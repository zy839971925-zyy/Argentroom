"""Offline structural regression tests for the fail-closed release contract."""

from __future__ import annotations

import json
import os
import pathlib
import subprocess
import sys
import tempfile
import textwrap
import re
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[3]
CI = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
RELEASE = (ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")
WORKFLOW_README = (ROOT / ".github/workflows/README.md").read_text(encoding="utf-8")
APP_BUILD = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
PROGUARD_RULES = (ROOT / "app/proguard-rules.pro").read_text(encoding="utf-8")
RUNNER = (
    ROOT
    / "app/src/androidTest/java/com/argentroom/app/ReleaseCandidateSmokeInstrumentation.java"
).read_text(encoding="utf-8")
PUBLISHER = (ROOT / "tools/release/github_release.py").read_text(encoding="utf-8")
NATIVE_SAFETY_RUNNER = ROOT / "tools/release/run_native_safety.sh"
R8_DEX_CHECK = (ROOT / "tools/r8_check/check_release_dex.sh").read_text(
    encoding="utf-8"
)
ENGINE_BOUNDARY_RUNNER = (
    ROOT
    / "engine/spektra-core/src/androidTest/kotlin/com/argentroom/engine/EngineBoundaryInstrumentationTest.kt"
).read_text(encoding="utf-8")
RELEASE_DEVICE_GATE = ROOT / "tools/android/run_release_device_gate.ps1"
# The emulator action runs each `script:` line in its own `sh -c`, so the
# smoke bodies live in files; the contract below inspects job + script.
EMULATOR_SMOKE = (ROOT / "tools/ci/emulator_smoke.sh").read_text(encoding="utf-8")
RELEASE_DEVICE_SMOKE = (ROOT / "tools/ci/release_device_smoke.sh").read_text(
    encoding="utf-8"
)
SPEKTRA_CPP = (ROOT / "engine/spektra-core/src/main/cpp/spektra.cpp").read_text(
    encoding="utf-8"
)


def workflow_job_block(workflow: str, name: str) -> str:
    marker = f"  {name}:\n"
    # Match a job, not an identically named workflow_dispatch input.
    start = workflow.index("\n" + marker, workflow.index("\njobs:\n")) + 1
    match = re.search(r"(?m)^  [a-z0-9][a-z0-9-]*:\n", workflow[start + len(marker) :])
    end = len(workflow) if match is None else start + len(marker) + match.start()
    return workflow[start:end]


def job_block(name: str) -> str:
    return workflow_job_block(RELEASE, name)


def step_block(job: str, name: str) -> str:
    marker = f"      - name: {name}\n"
    start = job.index(marker)
    match = re.search(r"(?m)^      - (?:name:|uses:)", job[start + len(marker) :])
    end = len(job) if match is None else start + len(marker) + match.start()
    return job[start:end]


class ReleaseWorkflowContractTest(unittest.TestCase):
    def test_local_release_device_gate_has_explicit_artifact_or_build_interface(self) -> None:
        self.assertTrue(
            RELEASE_DEVICE_GATE.is_file(),
            "the reusable Windows release-device gate must exist",
        )
        gate = RELEASE_DEVICE_GATE.read_text(encoding="utf-8")
        for contract in (
            "#Requires -Version 5.1",
            "[CmdletBinding(DefaultParameterSetName = 'Artifacts')]",
            "[Parameter(Mandatory = $true, ParameterSetName = 'Artifacts')]",
            "[string]$AppApk",
            "[string]$TestApk",
            "[Parameter(Mandatory = $true, ParameterSetName = 'Build')]",
            "[switch]$Build",
            ":app:assembleRelease",
            ":app:assembleReleaseAndroidTest",
            "--offline",
            "--no-daemon",
        ):
            self.assertIn(contract, gate)

        self.assertIn("function Invoke-Native", gate)
        self.assertIn("$nativeOutput = @()", gate)
        self.assertIn("$exitCode = $null", gate)
        self.assertIn(
            "Remove-Variable LASTEXITCODE -Scope Local -ErrorAction SilentlyContinue",
            gate,
        )
        self.assertIn("$global:LASTEXITCODE = $null", gate)
        self.assertIn("$previousErrorActionPreference = $ErrorActionPreference", gate)
        self.assertIn("$ErrorActionPreference = 'Continue'", gate)
        self.assertIn("$ErrorActionPreference = $previousErrorActionPreference", gate)
        self.assertIn("$exitCode = $global:LASTEXITCODE", gate)
        self.assertIn("if ($null -eq $exitCode)", gate)
        self.assertIn("if ($exitCode -ne 0)", gate)
        self.assertEqual(1, gate.count("& $FilePath @Arguments 2>&1"))
        self.assertNotIn("Start-Process", gate)

    def test_local_release_device_gate_preserves_installed_data_and_signer_identity(self) -> None:
        self.assertTrue(RELEASE_DEVICE_GATE.is_file())
        gate = RELEASE_DEVICE_GATE.read_text(encoding="utf-8")
        for contract in (
            "function Get-SingleSignerSha256",
            "if ($matches.Count -ne 1)",
            "candidate app and test APK signers differ",
            "function Assert-InstalledSignerCompatible",
            "preinstall-target-base.apk",
            "preinstall-test-base.apk",
            "@('install', '--no-streaming', '-r', $AppApk)",
            "@('install', '--no-streaming', '-r', $TestApk)",
            "pm', 'list', 'instrumentation",
            "com.argentroom.app.test/com.argentroom.app.ReleaseCandidateSmokeInstrumentation",
        ):
            self.assertIn(contract, gate)

        target_precheck = gate.index(
            "Assert-InstalledSignerCompatible $TargetPackage $candidateAppSigner"
        )
        test_precheck = gate.index(
            "Assert-InstalledSignerCompatible $TestPackage $candidateTestSigner"
        )
        first_install = gate.index("@('install', '--no-streaming', '-r', $AppApk)")
        self.assertLess(target_precheck, first_install)
        self.assertLess(test_precheck, first_install)
        self.assertIn("function Remove-ExistingOutput", gate)
        self.assertIn("Remove-ExistingOutput $Destination", gate)
        self.assertNotIn("uninstall", gate.lower())
        self.assertNotIn("pm', 'clear", gate.lower())

    def test_local_release_device_gate_replays_and_proves_installed_bytes(self) -> None:
        self.assertTrue(RELEASE_DEVICE_GATE.is_file())
        gate = RELEASE_DEVICE_GATE.read_text(encoding="utf-8")
        for contract in (
            "@('shell', 'am', 'instrument', '-w', '-r')",
            "foreach ($pass in 1..2)",
            "TICKET174_OUTPUT_DESCRIPTOR: PASS",
            "TICKET170_INJECTED_FAILURES: PASS",
            "TICKET172_ACTIVITY_RECREATION: PASS",
            "RELEASE_CANDIDATE_INSTRUMENTATION: PASS",
            "INSTRUMENTATION_CODE: -1",
            "function Assert-OutputLine",
            "Assert-OutputLine $instrumentOutput 'INSTRUMENTATION_CODE: -1' $Label",
            "instrumentation output contains FAIL",
            "ticket170_phase', 'seed'",
            "TICKET170_PROCESS_DEATH_SEED: PASS token=",
            "am', 'force-stop', $TargetPackage",
            "ticket170_phase', 'recover'",
            "TICKET170_PROCESS_DEATH_RECOVER: PASS token=",
            "process-death recovery token changed",
            "ticket181_phase', 'a11y'",
            "TICKET181_ACCESSIBILITY: PASS",
            "files/ticket181",
            "installed-target-base.apk",
            "installed-test-base.apk",
            "installed target APK hash differs from candidate",
            "installed test APK hash differs from candidate",
            "installed target APK signer differs from candidate",
            "installed test APK signer differs from candidate",
        ):
            self.assertIn(contract, gate)


    def test_release_instrumentation_writer_tokens_survive_r8(self) -> None:
        for token, descriptor in (
            (
                "com.argentroom.pngwriter.PngCancellationToken",
                "Lcom/argentroom/pngwriter/PngCancellationToken;",
            ),
            (
                "com.argentroom.tiffwriter.TiffCancellationToken",
                "Lcom/argentroom/tiffwriter/TiffCancellationToken;",
            ),
        ):
            self.assertIn(f"-keep class {token} {{ *; }}", PROGUARD_RULES)
            self.assertIn(descriptor, R8_DEX_CHECK)
        self.assertIn('check_member "$token" method "<init>" "()V"', R8_DEX_CHECK)
        self.assertIn('check_member "$token" method "cancel" "()V"', R8_DEX_CHECK)

    def test_release_instrumentation_kotlin_result_abi_survives_r8(self) -> None:
        for result_type in (
            "kotlin.Result",
            "kotlin.Result$Companion",
            "kotlin.Result$Failure",
            "kotlin.ResultKt",
        ):
            self.assertIn(f"-keep class {result_type} {{ *; }}", PROGUARD_RULES)

        for exact_check in (
            "check_member 'Lkotlin/Result;' field 'Companion' "
            "'Lkotlin/Result$Companion;'",
            "check_member 'Lkotlin/Result;' method 'constructor-impl' "
            "'(Ljava/lang/Object;)Ljava/lang/Object;'",
            "check_member 'Lkotlin/Result;' method 'exceptionOrNull-impl' "
            "'(Ljava/lang/Object;)Ljava/lang/Throwable;'",
            "check_class 'Lkotlin/Result$Companion;'",
            "check_class 'Lkotlin/Result$Failure;'",
            "check_member 'Lkotlin/ResultKt;' method 'createFailure' "
            "'(Ljava/lang/Throwable;)Ljava/lang/Object;'",
            "check_member 'Lkotlin/ResultKt;' method 'throwOnFailure' "
            "'(Ljava/lang/Object;)V'",
        ):
            self.assertIn(exact_check, R8_DEX_CHECK)

    def test_release_compare_probe_uses_the_retained_image_api(self) -> None:
        probe = (ROOT / "app/src/androidTest/java/com/argentroom/app/OutputContractInstrumentationChecks.kt").read_text(encoding="utf-8")
        self.assertIn("        compareReferenceMatchesLocalTransfer()", probe)
        self.assertIn("linearToDisplayArgb(image)", probe)
        self.assertIn("LinearImage(source, count, 1, space)", probe)
        self.assertIn("'Lcom/argentroom/app/render/ImagePipelineKt;' method 'linearToDisplayArgb' "
                      "'(Lcom/argentroom/engine/LinearImage;)[I'", R8_DEX_CHECK)
        self.assertIn("'Lcom/argentroom/engine/LinearImage;' method '<init>' "
                      "'(Ljava/nio/ByteBuffer;IILjava/lang/String;)V'", R8_DEX_CHECK)

    def test_release_dex_gate_checks_exact_native_tuple_prototypes(self) -> None:
        self.assertIn(
            'check_member "Lkotlin/Triple;" method "$m" "()Ljava/lang/Object;"',
            R8_DEX_CHECK,
        )
        self.assertIn(
            'check_member "Lkotlin/Pair;" method "$m" "()Ljava/lang/Object;"',
            R8_DEX_CHECK,
        )

    def test_release_instrumentation_app_owned_abi_survives_r8(self) -> None:
        for boundary_type in (
            "com.argentroom.app.render.EngineHolder",
            "com.argentroom.app.export.ExportWorkRuntime",
            "com.argentroom.app.export.ExportRuntimeState",
            "com.argentroom.app.export.ExportRuntimeState$*",
            "com.argentroom.app.export.ExportTerminalOutcome",
            "com.argentroom.app.export.ExportTerminalOutcome$*",
            "com.argentroom.app.export.ExportPhaseSnapshot",
            "com.argentroom.app.export.ExportFormat",
            "com.argentroom.app.export.PendingExportBackend$DefaultImpls",
        ):
            self.assertIn(f"-keep class {boundary_type} {{ *; }}", PROGUARD_RULES)

        for exact_check in (
            "check_member 'Lcom/argentroom/app/export/PendingExportBackend$DefaultImpls;' "
            "method 'pendingTokens' "
            "'(Lcom/argentroom/app/export/PendingExportBackend;)Ljava/util/Set;'",
            "check_member 'Lcom/argentroom/app/render/EngineHolder;' field 'INSTANCE' "
            "'Lcom/argentroom/app/render/EngineHolder;'",
            "check_member 'Lcom/argentroom/app/render/EngineHolder;' method 'get' "
            "'(Landroid/content/Context;)Lcom/argentroom/engine/SpektraEngine;'",
            "check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' field 'INSTANCE' "
            "'Lcom/argentroom/app/export/ExportWorkRuntime;'",
            "check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method 'getState' "
            "'()Lkotlinx/coroutines/flow/StateFlow;'",
            "check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method 'launch' "
            "'(Landroid/content/Context;Lcom/argentroom/app/export/ExportFormat;J"
            "Lkotlin/jvm/functions/Function1;)Ljava/lang/Long;'",
            "check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method 'cancel' '(J)Z'",
            "check_member 'Lcom/argentroom/app/export/ExportWorkRuntime;' method "
            "'claimFinished' '(J)Lcom/argentroom/app/export/ExportTerminalOutcome;'",
            "check_member 'Lcom/argentroom/app/export/ExportRuntimeState$Finished;' method "
            "'getRunId' '()J'",
            "check_member 'Lcom/argentroom/app/export/ExportRuntimeState$Finished;' method "
            "'getOutcome' '()Lcom/argentroom/app/export/ExportTerminalOutcome;'",
            "check_member 'Lcom/argentroom/app/export/ExportRuntimeState$Running;' method "
            "'getRunId' '()J'",
            # #162 added publishedUri + publishedMimeType, so the constructor the
            # release AndroidTest dex resolves now carries two trailing Strings.
            "check_member 'Lcom/argentroom/app/export/ExportTerminalOutcome$Success;' method "
            "'<init>' '(Lcom/argentroom/app/export/ExportFormat;JLandroid/graphics/Bitmap;J"
            "Lcom/argentroom/app/export/ExportPhaseSnapshot;Ljava/lang/String;Ljava/lang/String;)V'",
            "check_member 'Lcom/argentroom/app/export/ExportPhaseSnapshot;' method '<init>' "
            "'(JJJJJJ)V'",
            "check_member 'Lcom/argentroom/app/export/ExportFormat;' field 'PNG16' "
            "'Lcom/argentroom/app/export/ExportFormat;'",
            "check_class 'Lcom/argentroom/app/export/ExportRuntimeState$Idle;'",
            "check_class 'Lcom/argentroom/app/export/ExportTerminalOutcome$Cancelled;'",
        ):
            self.assertIn(exact_check, R8_DEX_CHECK)

    def test_release_instrumentation_runtime_abi_survives_r8(self) -> None:
        for kind, runtime_type in (
            ("class", "kotlin.KotlinNothingValueException"),
            ("class", "kotlin.collections.IntIterator"),
            ("class", "kotlin.coroutines.jvm.internal.Boxing"),
            ("class", "kotlin.jdk7.AutoCloseableKt"),
            ("class", "kotlin.ranges.IntRange"),
            ("class", "kotlinx.coroutines.AwaitKt"),
            ("interface", "kotlinx.coroutines.CompletableDeferred"),
            ("class", "kotlinx.coroutines.CompletableDeferredKt"),
            ("interface", "kotlinx.coroutines.CoroutineScope"),
            ("class", "kotlinx.coroutines.CoroutineScopeKt"),
            ("interface", "kotlinx.coroutines.Deferred"),
            ("class", "kotlinx.coroutines.DelayKt"),
            ("class", "kotlinx.coroutines.Dispatchers"),
            ("interface", "kotlinx.coroutines.Job"),
            ("class", "kotlinx.coroutines.TimeoutKt"),
            ("class", "kotlinx.coroutines.CoroutineDispatcher"),
            ("class", "kotlinx.coroutines.CoroutineStart"),
            ("interface", "kotlinx.coroutines.flow.Flow"),
            ("interface", "kotlinx.coroutines.flow.FlowCollector"),
            ("interface", "kotlinx.coroutines.flow.StateFlow"),
        ):
            self.assertIn(f"-keep {kind} {runtime_type} {{ *; }}", PROGUARD_RULES)

        for exact_rule in (
            "-keep class kotlin.collections.CollectionsKt",
            "-keep class kotlin.collections.CollectionsKt__IterablesKt {",
            "public static int collectionSizeOrDefault(java.lang.Iterable, int);",
            "-keep class kotlin.collections.CollectionsKt__CollectionsKt {",
            "public static void throwCountOverflow();",
            "-keep class kotlin.coroutines.intrinsics.IntrinsicsKt",
            "-keep class kotlin.coroutines.intrinsics.IntrinsicsKt__IntrinsicsKt {",
            "public static java.lang.Object getCOROUTINE_SUSPENDED();",
            "-keep class kotlin.ranges.RangesKt",
            "-keep class kotlin.ranges.RangesKt___RangesKt {",
            "public static kotlin.ranges.IntRange until(int, int);",
            "-keep class kotlin.ranges.IntProgression {",
            "public java.util.Iterator iterator();",
            "-keep class kotlin.ranges.IntProgressionIterator {",
            "public boolean hasNext();",
            "public int nextInt();",
            "-keep class kotlinx.coroutines.BuildersKt {",
            "-keep class kotlinx.coroutines.BuildersKt__BuildersKt {",
            "-keep class kotlinx.coroutines.BuildersKt__Builders_commonKt {",
            "-keep class kotlinx.coroutines.JobKt {",
            "-keep class kotlinx.coroutines.JobKt__JobKt {",
            "-keep class kotlinx.coroutines.flow.FlowKt {",
            "-keep class kotlinx.coroutines.flow.FlowKt__ReduceKt {",
        ):
            self.assertIn(exact_rule, PROGUARD_RULES)

        for forbidden_broad_rule in (
            "kotlin.collections.CollectionsKt**",
            "kotlin.coroutines.intrinsics.IntrinsicsKt**",
            "kotlin.ranges.RangesKt**",
            "kotlinx.coroutines.BuildersKt**",
            "kotlinx.coroutines.flow.FlowKt**",
        ):
            self.assertNotIn(forbidden_broad_rule, PROGUARD_RULES)

        self.assertNotIn("printf '%s\\n' \"$block\" |", R8_DEX_CHECK)
        self.assertIn('DEXDUMP="$BT/dexdump.exe"', R8_DEX_CHECK)

        for exact_check in (
            "check_member 'Lkotlin/KotlinNothingValueException;' method '<init>' '()V'",
            "check_superclass_ancestor 'Lkotlin/collections/CollectionsKt;' "
            "'Lkotlin/collections/CollectionsKt__IterablesKt;'",
            "check_superclass_ancestor 'Lkotlin/collections/CollectionsKt;' "
            "'Lkotlin/collections/CollectionsKt__CollectionsKt;'",
            "check_member 'Lkotlin/collections/CollectionsKt__IterablesKt;' method "
            "'collectionSizeOrDefault' '(Ljava/lang/Iterable;I)I'",
            "check_member 'Lkotlin/collections/CollectionsKt__CollectionsKt;' method "
            "'throwCountOverflow' '()V'",
            "check_member 'Lkotlin/collections/IntIterator;' method 'nextInt' '()I'",
            "check_superclass_ancestor 'Lkotlin/coroutines/intrinsics/IntrinsicsKt;' "
            "'Lkotlin/coroutines/intrinsics/IntrinsicsKt__IntrinsicsKt;'",
            "check_member 'Lkotlin/coroutines/intrinsics/IntrinsicsKt__IntrinsicsKt;' method "
            "'getCOROUTINE_SUSPENDED' '()Ljava/lang/Object;'",
            "check_member 'Lkotlin/coroutines/jvm/internal/Boxing;' method 'boxLong' "
            "'(J)Ljava/lang/Long;'",
            "check_member 'Lkotlin/jdk7/AutoCloseableKt;' method 'closeFinally' "
            "'(Ljava/lang/AutoCloseable;Ljava/lang/Throwable;)V'",
            "check_superclass_ancestor 'Lkotlin/ranges/RangesKt;' "
            "'Lkotlin/ranges/RangesKt___RangesKt;'",
            "check_member 'Lkotlin/ranges/RangesKt___RangesKt;' method 'until' "
            "'(II)Lkotlin/ranges/IntRange;'",
            "check_member 'Lkotlin/ranges/IntProgression;' method 'iterator' "
            "'()Ljava/util/Iterator;'",
            "check_member 'Lkotlin/ranges/IntProgressionIterator;' method 'hasNext' '()Z'",
            "check_member 'Lkotlin/ranges/IntProgressionIterator;' method 'nextInt' '()I'",
            "check_member 'Lkotlinx/coroutines/AwaitKt;' method 'awaitAll' "
            "'(Ljava/util/Collection;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/BuildersKt;' method 'async$default' "
            "'(Lkotlinx/coroutines/CoroutineScope;Lkotlin/coroutines/CoroutineContext;"
            "Lkotlinx/coroutines/CoroutineStart;Lkotlin/jvm/functions/Function2;I"
            "Ljava/lang/Object;)Lkotlinx/coroutines/Deferred;'",
            "check_member 'Lkotlinx/coroutines/BuildersKt;' method 'launch$default' "
            "'(Lkotlinx/coroutines/CoroutineScope;Lkotlin/coroutines/CoroutineContext;"
            "Lkotlinx/coroutines/CoroutineStart;Lkotlin/jvm/functions/Function2;I"
            "Ljava/lang/Object;)Lkotlinx/coroutines/Job;'",
            "check_member 'Lkotlinx/coroutines/BuildersKt;' method "
            "'runBlocking$default' '(Lkotlin/coroutines/CoroutineContext;"
            "Lkotlin/jvm/functions/Function2;ILjava/lang/Object;)Ljava/lang/Object;'",
            "check_class 'Lkotlinx/coroutines/CompletableDeferred;'",
            "check_direct_interface 'Lkotlinx/coroutines/CompletableDeferred;' "
            "'Lkotlinx/coroutines/Deferred;'",
            "check_member 'Lkotlinx/coroutines/Deferred;' method 'await' "
            "'(Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/CompletableDeferred;' method 'complete' "
            "'(Ljava/lang/Object;)Z'",
            "check_member 'Lkotlinx/coroutines/CompletableDeferredKt;' method "
            "'CompletableDeferred$default' '(Lkotlinx/coroutines/Job;I"
            "Ljava/lang/Object;)Lkotlinx/coroutines/CompletableDeferred;'",
            "check_member 'Lkotlinx/coroutines/CoroutineScopeKt;' method "
            "'coroutineScope' '(Lkotlin/jvm/functions/Function2;"
            "Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/DelayKt;' method 'awaitCancellation' "
            "'(Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/Dispatchers;' method 'getDefault' "
            "'()Lkotlinx/coroutines/CoroutineDispatcher;'",
            "check_member 'Lkotlinx/coroutines/JobKt;' method 'cancelAndJoin' "
            "'(Lkotlinx/coroutines/Job;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/JobKt__JobKt;' method 'cancelAndJoin' "
            "'(Lkotlinx/coroutines/Job;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/TimeoutKt;' method 'withTimeout' "
            "'(JLkotlin/jvm/functions/Function2;Lkotlin/coroutines/Continuation;)"
            "Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/flow/FlowKt;' method 'first' "
            "'(Lkotlinx/coroutines/flow/Flow;Lkotlin/coroutines/Continuation;)"
            "Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/flow/FlowKt__ReduceKt;' method 'first' "
            "'(Lkotlinx/coroutines/flow/Flow;Lkotlin/coroutines/Continuation;)"
            "Ljava/lang/Object;'",
            "check_member 'Lkotlin/Unit;' field 'INSTANCE' 'Lkotlin/Unit;'",
            "check_member 'Lkotlin/coroutines/jvm/internal/ContinuationImpl;' method "
            "'<init>' '(Lkotlin/coroutines/Continuation;)V'",
            "check_member 'Lkotlin/coroutines/jvm/internal/SuspendLambda;' method "
            "'<init>' '(ILkotlin/coroutines/Continuation;)V'",
            "check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'areEqual' "
            "'(Ljava/lang/Object;Ljava/lang/Object;)Z'",
            "check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'checkNotNull' "
            "'(Ljava/lang/Object;)V'",
            "check_member 'Lkotlin/jvm/internal/Intrinsics;' method 'checkNotNull' "
            "'(Ljava/lang/Object;Ljava/lang/String;)V'",
            "check_member 'Lkotlin/jvm/internal/Intrinsics;' method "
            "'checkNotNullExpressionValue' '(Ljava/lang/Object;Ljava/lang/String;)V'",
            "check_member 'Lkotlin/jvm/internal/Intrinsics;' method "
            "'checkNotNullParameter' '(Ljava/lang/Object;Ljava/lang/String;)V'",
            "check_member 'Lkotlinx/coroutines/flow/Flow;' method 'collect' "
            "'(Lkotlinx/coroutines/flow/FlowCollector;Lkotlin/coroutines/Continuation;)"
            "Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/flow/FlowCollector;' method 'emit' "
            "'(Ljava/lang/Object;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;'",
            "check_member 'Lkotlinx/coroutines/flow/StateFlow;' method 'getValue' "
            "'()Ljava/lang/Object;'",
        ):
            self.assertIn(exact_check, R8_DEX_CHECK)

        for descriptor in (
            "Lkotlin/coroutines/Continuation;",
            "Lkotlin/coroutines/CoroutineContext;",
            "Lkotlin/jvm/functions/Function0;",
            "Lkotlin/jvm/functions/Function1;",
            "Lkotlin/jvm/functions/Function2;",
            "Lkotlin/jvm/internal/DefaultConstructorMarker;",
            "Lkotlin/ranges/IntRange;",
            "Lkotlinx/coroutines/CoroutineDispatcher;",
            "Lkotlinx/coroutines/CoroutineScope;",
            "Lkotlinx/coroutines/CoroutineStart;",
            "Lkotlinx/coroutines/Deferred;",
            "Lkotlinx/coroutines/Job;",
        ):
            self.assertIn(f"'{descriptor}'", R8_DEX_CHECK)

    def test_shared_native_safety_runner_has_exact_suite_inventory(self) -> None:
        self.assertTrue(NATIVE_SAFETY_RUNNER.is_file())
        runner = NATIVE_SAFETY_RUNNER.read_text(encoding="utf-8")
        manifest = re.search(
            r"readonly SUITE_SPECS=\(\n(?P<body>.*?)\n\)",
            runner,
            flags=re.DOTALL,
        )
        self.assertIsNotNone(manifest)
        actual = tuple(
            re.findall(r'^\s*"([^"]+)"\s*$', manifest.group("body"), flags=re.MULTILINE)
        )
        self.assertEqual(
            (
                "asan-ubsan|engine-jni-safety-helpers|engine-jni-safety",
                "asan-ubsan|engine-c-cancellation-abi|engine-c-cancellation",
                "asan-ubsan|engine-parallel-exception-containment|engine-parallel-exceptions",
                "asan-ubsan|engine-tc-lut-cache-bounded-lru|engine-tc-lut-cache",
                "asan-ubsan|engine-json-profile-hostile-inputs|engine-json-profile",
                "asan-ubsan|engine-npy-hostile-inputs|engine-npy",
                "asan-ubsan|png-writer-hostile-jni-helpers|png-writer",
                "asan-ubsan|tiff-writer-hostile-jni-helpers|tiff-writer",
                "tsan|engine-c-cancellation-race|engine-c-cancellation",
                "tsan|engine-jni-allocation-registry-race|engine-jni-safety",
                "tsan|engine-parallel-exception-race|engine-parallel-exceptions",
                "tsan|engine-tc-lut-cache-race|engine-tc-lut-cache",
                "tsan|png-writer-cancellation-race|png-writer",
                "tsan|tiff-writer-cancellation-race|tiff-writer",
            ),
            actual,
        )
        self.assertEqual(8, sum(row.startswith("asan-ubsan|") for row in actual))
        self.assertEqual(6, sum(row.startswith("tsan|") for row in actual))
        self.assertIn('"$ENGINE_CPP/tests/test_npy_lut.cpp"', runner)
        self.assertIn('"$ENGINE_CPP/io/npy_lut.cpp"', runner)
        self.assertIn('"$ENGINE_CPP/tests/test_json_profile.cpp"', runner)
        self.assertIn('"$ENGINE_CPP/profiles/profile.cpp"', runner)
        self.assertIn('"$ENGINE_CPP/runtime/print_digest.cpp"', runner)
        self.assertIn('"$ENGINE_CPP/tests/test_tc_lut_cache.cpp"', runner)
        self.assertIn('"$ENGINE_CPP/runtime/tc_lut_cache.cpp"', runner)
        self.assertIn(
            '"$ENGINE_CPP/../assets/spektra/luts/spectral_upsampling/irradiance_xy_tc.npy"',
            runner,
        )
        self.assertIn('for spec in "${SUITE_SPECS[@]}"', runner)
        self.assertIn('run_suite "$spec"', runner)
        self.assertEqual(1, runner.count('"${command[@]}"'))
        self.assertEqual(1, runner.count('\n  "$output" "${run_args[@]}"\n'))
        self.assertIn('"$ENGINE_CPP/../assets/spektra"', runner)
        self.assertIn('"$ENGINE_CPP/tests/scan_portra_input_rgb.f64"', runner)
        for required in (
            "-fsanitize=address,undefined",
            "-fsanitize=thread",
            "tests/test_jni_safety.cpp",
            "tests/test_cancellation_api.cpp",
            "tests/test_parallel_exceptions.cpp",
            "tests/test_tc_lut_cache.cpp",
            "tests/test_png_writer.cpp",
            "tests/test_tiff_writer.cpp",
        ):
            self.assertIn(required, runner)
        self.assertIn("NATIVE_SAFETY_RUNNER: PASS", runner)
        self.assertNotIn("spektra_jni.cpp", runner)
        self.assertNotIn("|| true", runner)
        for documented_count in (
            "exact fourteen-suite host inventory",
            "locked eight\nASan+UBSan plus six TSan inventory",
            "same committed fourteen-suite ASan+UBSan/TSan runner",
        ):
            self.assertIn(" ".join(documented_count.split()), " ".join(WORKFLOW_README.split()))
        self.assertIn("bounded tc_lut-cache lifetime/concurrency", CI)

    def test_engine_rejects_wrong_spectra_lut_shape_before_cache_publication(self) -> None:
        bounded_read = (
            "spk_read_asset(eng, kSpectraLutRel, buf,\n"
            "                            spk::kMaxNpyFileBytes)"
        )
        validation = (
            "eng->spectra_lut.shape != std::vector<int>({192, 192, 81}) ||\n"
            "            eng->spectra_lut.data.size() != 2'985'984u"
        )
        self.assertIn(bounded_read, SPEKTRA_CPP)
        self.assertIn(validation, SPEKTRA_CPP)
        self.assertIn("spektra: spectra LUT shape must be 192x192x81", SPEKTRA_CPP)
        self.assertLess(SPEKTRA_CPP.index(bounded_read), SPEKTRA_CPP.index("spk::parse_npy"))
        self.assertLess(SPEKTRA_CPP.index(validation), SPEKTRA_CPP.index("eng->lut_loaded = true;"))

    def test_ci_and_release_delegate_native_safety_to_the_same_runner(self) -> None:
        ci_qualifier = workflow_job_block(CI, "native-safety-writers")
        release_qualifier = job_block("qualify-native-safety")
        invocation = "bash tools/release/run_native_safety.sh"
        for qualifier in (ci_qualifier, release_qualifier):
            self.assertEqual(1, qualifier.count(invocation))
            self.assertNotRegex(qualifier, r"(?m)^    if:")
            self.assertNotIn("continue-on-error", qualifier)
            self.assertNotIn(f"{invocation} || true", qualifier)
            self.assertNotIn("-fsanitize=", qualifier)
            self.assertNotIn("test_jni_safety.cpp", qualifier)
            self.assertNotIn("test_cancellation_api.cpp", qualifier)
        self.assertIn("JNI safety helpers + engine C cancellation ABI", CI)
        self.assertIn("JNI safety helpers + engine C cancellation ABI", RELEASE)

    def test_shared_json_profile_and_catalog_regressions_are_required(self) -> None:
        # This fork uses the checked-in deterministic native suite plus its
        # catalog tests. The absent upstream experimental CI matrix is not a
        # substitute for either one.
        qualifier = workflow_job_block(CI, "native-safety-writers")
        runner = NATIVE_SAFETY_RUNNER.read_text(encoding="utf-8")
        self.assertIn("set -euo pipefail", qualifier)
        self.assertIn("test_profile_catalog.py", qualifier)
        self.assertNotIn("|| true", qualifier)
        self.assertIn("engine-json-profile-hostile-inputs|engine-json-profile", runner)
        self.assertIn("engine-npy-hostile-inputs|engine-npy", runner)

    def test_sign_only_keeps_signing_and_publication_separate(self) -> None:
        triggers = RELEASE.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
        self.assertIn("workflow_dispatch:", triggers)
        self.assertNotIn("push:", triggers)
        self.assertNotIn("pull_request:", triggers)
        self.assertIn("sign_only:", triggers)
        self.assertIn("default: false", triggers)
        signing = job_block("sign-candidate")
        self.assertIn("if: (inputs.publish || inputs.sign_only) && github.ref == 'refs/heads/main'", signing)
        self.assertIn("environment: release-signing", signing)
        self.assertNotIn("contents: write", signing)
        publishing = job_block("publish")
        self.assertIn("if: inputs.publish && github.ref == 'refs/heads/main'", publishing)
        self.assertIn("environment: release-publication", publishing)
        self.assertNotIn("contents: write", publishing)
        for name in ("resolve-release", "qualify-libraw", "qualify-native-safety", "build-release-candidate"):
            self.assertNotIn("secrets.", job_block(name))
            self.assertNotIn("environment:", job_block(name))
        self.assertIn("needs: [resolve-release, sign-candidate]", publishing)
        self.assertGreaterEqual(RELEASE.count("bash tools/release/check_tag_state.sh"), 5)
        self.assertIn("SPK_GPU_VALIDATE:", job_block("qualify-native-safety"))
        self.assertIn("tools/gpu_gates/run_gpu_gates.sh", job_block("qualify-native-safety"))
        self.assertIn("tools/ci/source_checks.sh", job_block("build-release-candidate"))

    def test_actions_are_pinned_and_publication_requires_app_identity(self) -> None:
        build = (ROOT / ".github/workflows/build.yml").read_text(encoding="utf-8")
        for text in (RELEASE, CI, build):
            refs = re.findall(r"uses: ([^\s]+)", text)
            self.assertTrue(refs)
            for ref in refs:
                self.assertRegex(ref, r"^[A-Za-z0-9/-]+@[0-9a-f]{40}$")
            self.assertNotIn("permissions: write-all", text)
            self.assertEqual(text.count("actions/checkout@"), text.count("persist-credentials: false"))
        signed = job_block("sign-candidate")
        self.assertLess(signed.index("Validate expected published certificate"), signed.index("Sign exact candidate"))
        self.assertIn("check_candidate.py --tag", signed)
        self.assertIn("--public-dir publish", job_block("publish"))
        self.assertIn("digest-mismatch: error", job_block("publish"))
        self.assertIn("needs.sign-candidate.outputs.artifact_digest", job_block("publish"))
        flags = re.findall(r"-Pspk[.]abis=([^\s]+)", job_block("build-release-candidate"))
        self.assertTrue(flags)
        self.assertEqual(set(flags), {"arm64-v8a"})
        upgrade = step_block(signed, "Verify the previous official APK for the in-place upgrade")
        self.assertIn("releases/download/v1.3.10/Argentroom-v1.3.10.apk", upgrade)
        self.assertIn("b567067ecd7e5b510e77f709d8abeffb9dc35a122da46701382da201bdd0b07f", upgrade)
        self.assertIn('check_candidate.py --certificate "$cert"', upgrade)
        self.assertIn("versionCode='34' versionName='1[.]3[.]10'", upgrade)
        self.assertLess(RELEASE_DEVICE_SMOKE.index("install --no-streaming --abi arm64-v8a build/upgrade/previous.apk"),
                        RELEASE_DEVICE_SMOKE.index("verify_installed 34"))
        self.assertLess(RELEASE_DEVICE_SMOKE.index("verify_installed 34"),
                        RELEASE_DEVICE_SMOKE.index("install --no-streaming --abi arm64-v8a -r signed/app-release.apk"))
        self.assertLess(RELEASE_DEVICE_SMOKE.index("install --no-streaming --abi arm64-v8a -r signed/app-release.apk"),
                        RELEASE_DEVICE_SMOKE.index("verify_installed 35"))
        self.assertIn("adb install --no-streaming --abi arm64-v8a -r signed/app-release.apk", RELEASE_DEVICE_SMOKE)
        self.assertIn("cmp build/device-smoke/previous-install-id.txt build/device-smoke/current-install-id.txt", RELEASE_DEVICE_SMOKE)
        self.assertIn("--optimized", build)
        self.assertNotIn("secrets.", build + CI)

    def test_engine_boundary_instrumentation_is_a_recurring_ci_gate(self) -> None:
        android = workflow_job_block(CI, "android")
        assemble = step_block(android, "Assemble debug APK")
        self.assertIn(":engine:spektra-core:assembleDebugAndroidTest", assemble)
        self.assertIn("spektra-core-debug-androidTest.apk", android)

        emulator = workflow_job_block(CI, "android-emulator")
        self.assertNotRegex(emulator, r"(?m)^    if:")
        self.assertIn("script: bash tools/ci/emulator_smoke.sh", emulator)
        self.assertIn("set -euo pipefail", EMULATOR_SMOKE)
        emulator += EMULATOR_SMOKE
        self.assertNotIn("github.event_name == 'workflow_dispatch'", emulator)
        self.assertNotIn("continue-on-error: true", emulator)
        self.assertEqual(
            1,
            emulator.count(
                "reactivecircus/android-emulator-runner@"
                "a421e43855164a8197daf9d8d40fe71c6996bb0d"
            ),
        )
        self.assertNotIn("actions/cache", emulator)
        self.assertNotIn("Create AVD", emulator)
        self.assertIn("api-level: 35", emulator)
        self.assertIn("target: google_apis", emulator)
        self.assertIn("Argentroom-engine-boundary-debug-androidTest", emulator)
        self.assertIn(
            "com.argentroom.engine.test/com.argentroom.engine.EngineBoundaryInstrumentation",
            emulator,
        )
        self.assertIn("grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: PASS'", emulator)
        self.assertIn("grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: FAIL'", emulator)
        self.assertIn("grep -Fx 'INSTRUMENTATION_CODE: -1'", emulator)
        self.assertIn("ENGINE_INSTRUMENT_STATUS=${PIPESTATUS[0]}", emulator)
        self.assertIn("ENGINE_BOUNDARY_INSTRUMENTATION: PASS", ENGINE_BOUNDARY_RUNNER)
        self.assertNotIn("RED:", ENGINE_BOUNDARY_RUNNER)
        self.assertNotIn("not-implemented", ENGINE_BOUNDARY_RUNNER)

    def test_engine_boundary_result_is_hash_and_provenance_bound_in_release(self) -> None:
        candidate = job_block("build-release-candidate")
        assemble = step_block(candidate, "Assemble exact-candidate instrumentation APK")
        self.assertIn(":engine:spektra-core:assembleDebugAndroidTest", assemble)
        self.assertIn("spektra-core-debug-androidTest.apk", assemble)
        self.assertIn("com.argentroom.engine.EngineBoundaryInstrumentation", assemble)
        self.assertIn("engine-boundary-debug-androidTest.apk", candidate)

        create = step_block(candidate, "Stage hash-bound candidate and compliance materials")
        protected = job_block("sign-candidate")
        verify = step_block(protected, "Verify candidate identity, gates, and transport hashes")
        for block in (create, verify):
            self.assertIn("--engine-instrumentation-apk", block)

        device = step_block(
            protected,
            "Run exact signed candidate instrumentation and API smoke",
        )
        self.assertIn("script: bash tools/ci/release_device_smoke.sh", device)
        self.assertIn("set -euo pipefail", RELEASE_DEVICE_SMOKE)
        device += RELEASE_DEVICE_SMOKE
        self.assertIn("adb install --no-streaming -r candidate/engine-boundary-debug-androidTest.apk", device)
        self.assertIn(
            "com.argentroom.engine.test/com.argentroom.engine.EngineBoundaryInstrumentation",
            device,
        )
        self.assertIn("ENGINE_INSTRUMENT_STATUS=${PIPESTATUS[0]}", device)
        self.assertIn("grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: PASS'", device)
        self.assertIn("grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: FAIL'", device)
        self.assertIn("grep -Fx 'INSTRUMENTATION_CODE: -1'", device)
        self.assertIn("engine-boundary-instrumentation-api35.txt", device)

        provenance = step_block(protected, "Stage signed release artifacts and provenance")
        self.assertIn("engine-boundary-instrumentation-api35.txt", provenance)
        self.assertIn("engine_boundary_instrumentation_apk_sha256=%s", provenance)
        self.assertIn("engine_boundary_instrumentation_evidence_sha256=%s", provenance)
        self.assertIn("gate.engine-boundary-instrumentation-api35=PASS", provenance)

    def test_signed_smoke_runs_sampled_jpeg_memory_check_on_the_existing_guest(self) -> None:
        smoke = RELEASE_DEVICE_SMOKE
        self.assertLess(smoke.index("tools/ci/gallery_save_probe.py"), smoke.index("sampled_sdr_fixture.py"))
        self.assertLess(smoke.index("cmp signed/app-release.apk build/device-smoke/installed-base.apk"),
                        smoke.index("sampled_sdr_fixture.py"))
        self.assertIn("\"$(sha256sum signed/app-release.apk | cut -d' ' -f1)\"", smoke)
        self.assertIn("timeout 150 adb shell am instrument -w -r -e ticket177_phase sampled-sdr", smoke)
        self.assertIn("grep -Fq 'SAMPLED_SDR_50MP: PASS' build/device-smoke/sampled-sdr-api35.txt", smoke)
        self.assertIn("grep -Fxq 'INSTRUMENTATION_CODE: -1' build/device-smoke/sampled-sdr-api35.txt", smoke)
        self.assertLess(smoke.index("sampled-sdr-api35.txt"), smoke.index("adb shell am force-stop"))

    def test_ci_and_release_jvm_gates_cover_every_shipping_native_module(self) -> None:
        ci_tests = step_block(workflow_job_block(CI, "android"), "Run JVM unit tests")
        release_tests = step_block(
            job_block("build-release-candidate"),
            "Run release JVM tests and lint",
        )
        for task in (
            ":app:testDebugUnitTest",
            ":lib:libraw:testDebugUnitTest",
            ":engine:spektra-core:testDebugUnitTest",
            ":lib:pngwriter:testDebugUnitTest",
            ":lib:tiffwriter:testDebugUnitTest",
        ):
            self.assertEqual(1, ci_tests.count(task), task)
        for task in (
            ":app:testReleaseUnitTest",
            ":lib:libraw:testReleaseUnitTest",
            ":engine:spektra-core:testReleaseUnitTest",
            ":lib:pngwriter:testReleaseUnitTest",
            ":lib:tiffwriter:testReleaseUnitTest",
        ):
            self.assertEqual(1, release_tests.count(task), task)

    def test_exact_candidate_runs_every_required_gate_before_publication(self) -> None:
        candidate = job_block("build-release-candidate")
        protected = job_block("sign-candidate")
        self.assertIn(
            "needs: [resolve-release, qualify-libraw, qualify-native-safety]",
            candidate,
        )
        self.assertIn(
            "needs: [resolve-release, qualify-libraw, qualify-native-safety, "
            "build-release-candidate]",
            protected,
        )

        candidate_steps = (
            "Reject stale LibRaw qualification from a prior run attempt",
            "Reject stale native safety qualification from a prior run attempt",
            "Run O2 exact engine parity",
            "Run shipping-flags exact engine parity",
            "Run release JVM tests and lint",
            "Assemble unsigned minified release candidate",
            "Assemble exact-candidate instrumentation APK",
            "Verify R8 and 16 KiB candidate invariants",
            "Stage hash-bound candidate and compliance materials",
            "Upload immutable unsigned candidate",
        )
        for left, right in zip(candidate_steps, candidate_steps[1:]):
            self.assertLess(candidate.index(f"- name: {left}"), candidate.index(f"- name: {right}"))

        protected_steps = (
            "Download and verify candidate archive by exact artifact ID and digest",
            "Verify candidate identity, gates, and transport hashes",
            "Sign exact candidate and instrumentation APK",
            "Verify production certificate on both APKs",
            "Verify signed R8, legal, and 16 KiB invariants",
            "Run exact signed candidate instrumentation and API smoke",
            "Stage signed release artifacts and provenance",
            "Upload only the verified publication set",
        )
        for left, right in zip(protected_steps, protected_steps[1:]):
            self.assertLess(protected.index(f"- name: {left}"), protected.index(f"- name: {right}"))
        self.assertIn("script: bash tools/ci/release_device_smoke.sh", protected)
        protected += RELEASE_DEVICE_SMOKE
        for marker in (
            "am instrument -w",
            "INSTRUMENTATION_CODE: -1",
            "RELEASE_CANDIDATE_INSTRUMENTATION: PASS",
            "installed-base.apk",
            "cmp signed/app-release.apk build/device-smoke/installed-base.apk",
        ):
            self.assertIn(marker, protected)

    def test_release_guest_readiness_is_read_only_and_precedes_both_real_installs(self) -> None:
        """A blocked launcher is never hidden or misreported as an app regression."""
        script = RELEASE_DEVICE_SMOKE
        boot = script.index("gallery_guest_readiness.py boot")
        install_old = script.index('adb install --no-streaming --abi arm64-v8a build/upgrade/previous.apk')
        start_old = script.index('adb shell am start -W -n "$package/.MainActivity"')
        previous = script.index('gallery_guest_readiness.py previous')
        install_update = script.index('adb install --no-streaming --abi arm64-v8a -r signed/app-release.apk')
        gallery = script.index('python3 tools/ci/gallery_save_probe.py')
        self.assertEqual(sorted((boot,install_old,start_old,previous,install_update,gallery)),
                         [boot,install_old,start_old,previous,install_update,gallery])
        self.assertLess(script.index("trap retain_failure_evidence EXIT"),boot)
        self.assertNotIn("--repair-known-setup-anr",script)
        self.assertNotIn("adb logcat -c",script)
        self.assertIn("cmp build/device-smoke/previous-install-id.txt build/device-smoke/current-install-id.txt",script)
        self.assertIn("build/device-smoke/*-readiness.json",
                      step_block(job_block("sign-candidate"),"Retain exact-candidate device evidence"))

    def test_libraw_qualification_cannot_be_reused_across_run_attempts(self) -> None:
        qualifier = job_block("qualify-libraw")
        candidate = job_block("build-release-candidate")
        for output in (
            "run_id: ${{ steps.qualification-receipt.outputs.run_id }}",
            "run_attempt: ${{ steps.qualification-receipt.outputs.run_attempt }}",
            "source_sha: ${{ steps.qualification-receipt.outputs.source_sha }}",
        ):
            self.assertIn(output, qualifier)
        receipt = step_block(qualifier, "Emit current-attempt LibRaw qualification receipt")
        self.assertIn('echo "run_id=$GITHUB_RUN_ID"', receipt)
        self.assertIn('echo "run_attempt=$GITHUB_RUN_ATTEMPT"', receipt)
        self.assertIn('echo "source_sha=$RELEASE_SHA"', receipt)
        stale = step_block(
            candidate,
            "Reject stale LibRaw qualification from a prior run attempt",
        )
        for binding in (
            "needs.qualify-libraw.outputs.run_id",
            "needs.qualify-libraw.outputs.run_attempt",
            "needs.qualify-libraw.outputs.source_sha",
            '"$QUALIFIED_RUN_ATTEMPT" != "$GITHUB_RUN_ATTEMPT"',
            '"$QUALIFIED_SOURCE_SHA" != "$RELEASE_SHA"',
        ):
            self.assertIn(binding, stale)

    def test_native_safety_qualification_is_run_attempt_bound_and_attested(self) -> None:
        qualifier = job_block("qualify-native-safety")
        candidate = job_block("build-release-candidate")
        for output in (
            "run_id: ${{ steps.qualification-receipt.outputs.run_id }}",
            "run_attempt: ${{ steps.qualification-receipt.outputs.run_attempt }}",
            "source_sha: ${{ steps.qualification-receipt.outputs.source_sha }}",
        ):
            self.assertIn(output, qualifier)
        receipt = step_block(
            qualifier,
            "Emit current-attempt native safety qualification receipt",
        )
        self.assertIn('echo "run_id=$GITHUB_RUN_ID"', receipt)
        self.assertIn('echo "run_attempt=$GITHUB_RUN_ATTEMPT"', receipt)
        self.assertIn('echo "source_sha=$RELEASE_SHA"', receipt)
        stale = step_block(
            candidate,
            "Reject stale native safety qualification from a prior run attempt",
        )
        for binding in (
            "needs.qualify-native-safety.outputs.run_id",
            "needs.qualify-native-safety.outputs.run_attempt",
            "needs.qualify-native-safety.outputs.source_sha",
            '"$QUALIFIED_RUN_ATTEMPT" != "$GITHUB_RUN_ATTEMPT"',
            '"$QUALIFIED_SOURCE_SHA" != "$RELEASE_SHA"',
        ):
            self.assertIn(binding, stale)
        attestation = step_block(
            candidate,
            "Stage hash-bound candidate and compliance materials",
        )
        self.assertIn(
            "printf 'PASS\\n' > build/release-gates/native-safety-sanitizers",
            attestation,
        )

    def test_candidate_download_is_exact_id_and_rerun_bound(self) -> None:
        candidate = job_block("build-release-candidate")
        protected = job_block("sign-candidate")
        self.assertIn("artifact_id: ${{ steps.candidate-upload.outputs.artifact-id }}", candidate)
        self.assertIn(
            "artifact_digest: ${{ steps.candidate-upload.outputs.artifact-digest }}",
            candidate,
        )
        upload = step_block(candidate, "Upload immutable unsigned candidate")
        self.assertIn("id: candidate-upload", upload)
        self.assertIn("${{ github.run_id }}-${{ github.run_attempt }}", upload)

        download = step_block(
            protected,
            "Download and verify candidate archive by exact artifact ID and digest",
        )
        self.assertIn(
            "actions/artifacts/${CANDIDATE_ARTIFACT_ID}",
            download,
        )
        self.assertIn('"$API/zip" -o build/candidate-artifact.zip', download)
        self.assertIn("sha256sum build/candidate-artifact.zip", download)
        self.assertIn('if [ "$ACTUAL_DIGEST" != "$EXPECTED_DIGEST" ]', download)
        self.assertIn('"digest": f"sha256:{expected_digest}"', download)
        self.assertIn('os.environ["GITHUB_RUN_ID"]', download)
        self.assertIn("EXPECTED_WORKFLOW_SHA: ${{ github.sha }}", download)
        self.assertIn('os.environ["EXPECTED_WORKFLOW_SHA"]', download)
        self.assertNotIn(
            'workflow_run.get("head_sha") != os.environ["RELEASE_SHA"]',
            download,
        )
        self.assertIn("${{ github.run_id }}-${{ needs.build-release-candidate.outputs.producer_attempt }}", download)
        self.assertIn('producer_attempt: ${{ steps.candidate-upload-receipt.outputs.producer_attempt }}', candidate)
        self.assertIn('CANDIDATE_PRODUCER_ATTEMPT: ${{ needs.build-release-candidate.outputs.producer_attempt }}', protected)
        self.assertIn('CANDIDATE_PRODUCER_ATTEMPT > GITHUB_RUN_ATTEMPT', protected)
        self.assertIn('printf \'run_attempt=%s\\n\' "$CANDIDATE_PRODUCER_ATTEMPT"', protected)
        self.assertNotIn("actions/download-artifact", protected)
        identity = step_block(protected, "Validate exact candidate artifact identity")
        self.assertIn("CANDIDATE_ARTIFACT_DIGEST", identity)
        self.assertIn("^[0-9]+$", identity)

        provenance = step_block(protected, "Stage signed release artifacts and provenance")
        for binding in (
            "run_id=%s",
            "run_attempt=%s",
            "candidate_artifact_id=%s",
            "candidate_artifact_digest=%s",
            "unsigned_apk_sha256=%s",
            "signed_apk_sha256=%s",
            "installed_base_apk_sha256=%s",
        ):
            self.assertIn(binding, provenance)

    def test_upload_producer_attempt_survives_failed_job_rerun_not_stale_archive(self) -> None:
        candidate, signer, publisher = (job_block(j) for j in ("build-release-candidate", "sign-candidate", "publish"))
        sign_validate = step_block(signer, "Validate exact candidate artifact identity")
        safe_sign = sign_validate.split("        run: |\n", 1)[1]
        safe_publish = step_block(publisher, "Check publication receipt and run identity")
        # The real pre-curl shell block is runnable without credentials/network.
        safe_publish_shell = safe_publish.split("        run: |\n", 1)[1].split("          curl ", 1)[0]
        safe_publish_shell = safe_publish_shell.replace("          bash tools/release/check_tag_state.sh\n", "")
        main = "18020e6413b00ddf9ea7f66769c9176bcd0d1509"
        version, run, artifact_id, content_hash = "v1.3.10", "50294635007", "17231973753", "b" * 64
        env = dict(os.environ, GITHUB_RUN_ID=run, GITHUB_SHA=main, GITHUB_RUN_ATTEMPT="2",
                   CANDIDATE_ARTIFACT_ID=artifact_id, CANDIDATE_ARTIFACT_DIGEST=content_hash,
                   ARTIFACT_ID=artifact_id, ARTIFACT_DIGEST=content_hash, RELEASE_SHA=main, VERSION=version,
                   CANDIDATE_PRODUCER_ATTEMPT="1", SIGNED_PRODUCER_ATTEMPT="1", EXPECTED_WORKFLOW_SHA=main,
                   EXPECTED_ARTIFACT_NAME=f"release-candidate-{version}-{main}-{run}-1")
        with tempfile.TemporaryDirectory() as t:
            d = pathlib.Path(t)
            digest = "sha256:" + content_hash
            for job, step, upload in (
                (candidate, "Record the successful candidate upload attempt", "candidate-upload"),
                (signer, "Record the successful signed upload attempt", "public-upload"),
            ):
                receipt = step_block(job, step)
                self.assertIn(f"steps.{upload}.outputs.artifact-id", receipt)
                self.assertIn(f"steps.{upload}.outputs.artifact-digest", receipt)
                output = d / "receipt"
                p = subprocess.run(["bash", "-c", textwrap.dedent(receipt.split("        run: |\n",1)[1])],
                                   capture_output=True, env=dict(env, UPLOADED_ID=artifact_id,
                                   UPLOADED_DIGEST=digest, GITHUB_RUN_ATTEMPT="1", GITHUB_OUTPUT=str(output)))
                self.assertEqual(p.returncode, 0, p.stderr)
                self.assertEqual(output.read_text(), "producer_attempt=1\n")
                output.unlink()

            for slug, block in (("CANDIDATE_PRODUCER_ATTEMPT",safe_sign),
                                ("SIGNED_PRODUCER_ATTEMPT",safe_publish_shell)):
                for producer, attempts in (("1","2"), ("2","2"), ("3","2"), ("01","2"),
                                           ("","2"), ("1+1","2"), ("1","0")):
                    with self.subTest(slug=slug, producer=producer, attempts=attempts):
                        cp = subprocess.run(["bash","-c",textwrap.dedent(block)], capture_output=True,
                                            env=dict(env, GITHUB_RUN_ATTEMPT=attempts, **{slug:producer}))
                        self.assertEqual(cp.returncode == 0, (producer,attempts) in (("1","2"),("2","2")))

            build = d / "build"
            build.mkdir()
            download = step_block(signer, "Download and verify candidate archive by exact artifact ID and digest")
            for step, selector, file in (
                (download, "release-candidate", build / "candidate-artifact.json"),
                (safe_publish, "public", d / "publication.json"),
            ):
                snippet = textwrap.dedent(step.split("<<'PY'\n",1)[1].split("          PY",1)[0])
                base = {"id":int(artifact_id), "name":f"{selector}-{version}-{main}-{run}-1",
                        "expired":False, "digest":digest, "workflow_run":{"id":int(run),"head_sha":main}}
                for changes, valid in (({},True), ({"name":base["name"][:-1]+"2"},False),
                                       ({"id":int(artifact_id)+1},False), ({"digest":"sha256:"+"a"*64},False),
                                       ({"expired":True},False),
                                       ({"workflow_run":{"id":int(run)+1,"head_sha":main}},False),
                                       ({"workflow_run":{"id":int(run),"head_sha":"0"*40}},False)):
                    file.write_text(json.dumps(base | changes),encoding="utf-8")
                    args = [sys.executable,"-",str(file)]
                    cp = subprocess.run(args,input=snippet,text=True,capture_output=True,cwd=d,env=env)
                    with self.subTest(selector=selector,changes=changes):
                        self.assertEqual(cp.returncode == 0, valid, cp.stderr)
        self.assertIn("SIGNED_PRODUCER_ATTEMPT: ${{ needs.sign-candidate.outputs.producer_attempt }}", publisher)
        self.assertIn("digest-mismatch: error", publisher)

    def test_candidate_and_release_retain_full_provenance(self) -> None:
        required_candidate_files = (
            "app-release-gate-androidTest.apk",
            "engine-boundary-debug-androidTest.apk",
            "r8-mapping.txt",
            "native-debug-symbols.zip",
            "gradle-locks.zip",
            "release-runtime-classpath.txt",
            "app.spdx.json",
            "libraw.spdx.json",
            "RELEASE_GATE_ATTESTATION.txt",
        )
        for name in required_candidate_files:
            self.assertGreaterEqual(RELEASE.count(name), 2, name)
        for lockfile in (
            "settings-gradle.lockfile",
            "app/gradle.lockfile",
            "engine/spektra-core/gradle.lockfile",
            "lib/libraw/gradle.lockfile",
            "lib/pngwriter/gradle.lockfile",
            "lib/tiffwriter/gradle.lockfile",
            "baselineprofile/gradle.lockfile",
        ):
            self.assertGreaterEqual(RELEASE.count(lockfile), 2, lockfile)
        for released_suffix in (
            "-app.spdx.json",
            "-engine-boundary-androidTest.apk",
            "-engine-boundary-instrumentation.txt",
            "-libraw.spdx.json",
            "-r8-mapping.txt",
            "-native-debug-symbols.zip",
            "-gradle-locks.zip",
            "-release-runtime-classpath.txt",
            "-provenance.txt",
        ):
            self.assertIn(released_suffix, RELEASE)
        self.assertIn('debugSymbolLevel = "FULL"', APP_BUILD)
        self.assertIn("lockMode.set(LockMode.STRICT)", (ROOT / "build.gradle.kts").read_text())
        self.assertIn('tasks.register("writeReleaseRuntimeClasspath")', APP_BUILD)
        self.assertIn(".toSortedSet()", APP_BUILD)
        runtime_step = step_block(
            job_block("build-release-candidate"),
            "Capture locked release runtime classpath",
        )
        self.assertEqual(2, runtime_step.count(":app:writeReleaseRuntimeClasspath"))
        self.assertIn(
            "cmp build/release-runtime-classpath.first.txt "
            "build/release-runtime-classpath.txt",
            runtime_step,
        )
        self.assertNotIn(":app:dependencies", runtime_step)

    def test_attestation_is_created_and_reverified_not_trusted_as_text(self) -> None:
        candidate = job_block("build-release-candidate")
        protected = job_block("sign-candidate")
        create = step_block(candidate, "Stage hash-bound candidate and compliance materials")
        verify = step_block(protected, "Verify candidate identity, gates, and transport hashes")
        self.assertIn("gate_attestation.py create", create)
        self.assertIn("--marker-dir build/release-gates", create)
        self.assertIn("gate_attestation.py verify", verify)
        for block in (create, verify):
            for binding in ('--version "$VERSION"', '--source-sha "$RELEASE_SHA"', '--run-id "$GITHUB_RUN_ID"'):
                self.assertIn(binding, block)
        self.assertIn('--run-attempt "$GITHUB_RUN_ATTEMPT"', create)
        self.assertIn('--run-attempt "$CANDIDATE_PRODUCER_ATTEMPT"', verify)

    def test_secret_scope_cleans_key_and_protected_job_never_builds(self) -> None:
        protected = job_block("sign-candidate")
        sign = step_block(protected, "Sign exact candidate and instrumentation APK")
        cleanup = step_block(protected, "Verify signing material cleanup")
        self.assertNotIn("./gradlew", protected)
        self.assertIn("actions: read", protected)
        self.assertIn("contents: read", protected)
        self.assertNotIn("contents: write", protected)
        self.assertNotIn("secrets.RELEASE_GITHUB_TOKEN", protected)
        self.assertEqual(1, job_block("publish").count("secrets.RELEASE_GITHUB_TOKEN"))
        self.assertNotIn("secrets.SIGNING_", job_block("publish"))
        self.assertNotIn("./gradlew", job_block("publish"))
        self.assertIn("trap cleanup_key EXIT", sign)
        self.assertIn("--out signed/app-release.apk", sign)
        self.assertIn("--out signed/app-release-gate-androidTest.apk", sign)
        self.assertIn("if: always()", cleanup)
        self.assertIn('test ! -e "$KEYSTORE_FILE"', cleanup)
        self.assertIn("git ls-files --others --exclude-standard", cleanup)
        self.assertLess(protected.index("Sign exact candidate"), protected.index("Verify signing material cleanup"))

    def test_release_variant_and_runner_have_no_debug_fallback(self) -> None:
        release_block = re.search(
            r"buildTypes\s*\{.*?release\s*\{(?P<body>.*?)^\s*}\s*^\s*}",
            APP_BUILD,
            flags=re.DOTALL | re.MULTILINE,
        )
        self.assertIsNotNone(release_block)
        self.assertNotIn('getByName("debug")', release_block.group("body"))
        self.assertIn('testBuildType = "release"', APP_BUILD)
        self.assertIn("void onCreate(Bundle arguments)", RUNNER)
        self.assertIn("super.onCreate(arguments);", RUNNER)
        self.assertIn("start();", RUNNER)

    def test_public_release_carries_only_app_license_and_integrity_materials(self) -> None:
        protected = job_block("sign-candidate")
        stage = step_block(protected, "Stage signed release artifacts and provenance")
        self.assertIn('cp "out/$NAME" "out/$BUNDLE_NAME" "out/$LIBRAW_SBOM_NAME" "out/$APP_SBOM_NAME" publish/', stage)
        self.assertIn('sha256sum -c SHA256SUMS.txt', stage)
        self.assertIn('--public-dir publish', stage)
        publish = step_block(job_block("publish"), "Attach verified set to GitHub Release")
        self.assertIn("--assets-dir publish", publish)
        self.assertNotIn("--assets-dir out", publish)
        retained = step_block(protected, "Upload immutable signed artifacts")
        self.assertIn("out/", retained)

    def test_publisher_requires_immutable_releases_and_exact_ids(self) -> None:
        publish = step_block(job_block("publish"), "Attach verified set to GitHub Release")
        self.assertIn("secrets.RELEASE_GITHUB_TOKEN", publish)
        self.assertIn("tools/release/github_release.py", publish)
        self.assertIn("/immutable-releases", PUBLISHER)
        self.assertIn("/releases/{release_id}", PUBLISHER)
        self.assertIn("/releases/assets/{asset_id}", PUBLISHER)
        self.assertIn('release.get("draft") is not True', PUBLISHER)
        self.assertIn('release.get("immutable") is not True', PUBLISHER)
        self.assertNotIn("gh release delete", RELEASE + PUBLISHER)
        self.assertNotIn("gh release upload", RELEASE + PUBLISHER)


if __name__ == "__main__":
    unittest.main()
