#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Opt-in Linux JVM + host JNI camera round trip. No SDK downloads, device or signing.

Supply trusted, prebuilt inputs. See docs/CAMERA_DRIVE.md. The sources and private
fixture stay separate from the APK, instrumentation and ordinary unit tests.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "engine/spektra-core/src/main/assets/spektra"
TESTS = ROOT / "qa/android/java/com/argentroom/app"
PROBE = Path(__file__).with_name("CameraReopenProbe.kt")
SHAPE = ((288, 288), (288, 384), (384, 288), (384, 288))


def check(condition: bool, reason: str) -> None:
    if not condition:
        raise ValueError(reason)


def sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def git(*args: str) -> str:
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def folder(path: Path) -> Path:
    path.mkdir()
    return path


def classpath(path: Path) -> str:
    # Must be explicit file/directory names, no expansion of hidden classpath entries.
    entries = path.read_text(encoding="utf-8").strip().split(os.pathsep)
    for value in entries:
        check(Path(value).is_absolute() and Path(value).exists(), "Missing or relative classpath entry")
    return os.pathsep.join(entries)


def java(mib: int) -> list[str]:
    return [
        "java", "-Djava.awt.headless=true", "-XX:ActiveProcessorCount=1", "-XX:+UseSerialGC",
        "-Xms64m", f"-Xmx{mib}m", "-Dfile.encoding=UTF-8", "-Duser.language=en", "-Duser.country=US",
    ]


def execute(command: list, cwd: Path, log: Path) -> str:
    env = dict(os.environ, TZ="UTC", SPK_NUM_THREADS="1", OMP_NUM_THREADS="1", OPENBLAS_NUM_THREADS="1")
    with log.open("xb") as out:
        status = subprocess.run(command, cwd=cwd, env=env, stdout=out, stderr=subprocess.STDOUT, timeout=480)
    check(status.returncode == 0, f"Host command failed: inspect {log.name}")
    return log.read_text(encoding="utf-8", errors="replace")


def measure(mode: str, report: str, artifacts: Path) -> list:
    check("OK (1 test)" in report and "FAILURES!!!" not in report, "JUnit did not finish")
    exact = mode == "exact"
    check(f"PROBE exact={str(exact).lower()} fastNoise={str(not exact).lower()} " in report, "Wrong mode")
    renders = re.findall(r"^EDITOR run=(\d+) renderId=(\d+)$", report, flags=re.MULTILINE)
    check([int(n) for n, _ in renders] == list(range(1, 13)), "Missing or duplicate editor run")
    render_ids = [int(identifier) for _, identifier in renders]
    check(min(render_ids) > 0 and len(set(render_ids)) == 12, "Invalid or repeated editor render ID")
    output = []
    for i, shape in enumerate(SHAPE):
        root = artifacts / str(i)
        images = {part: root / f"{part}.jpg" for part in ("negative", "first", "same", "plus", "undo", "twice")}
        signatures = {key: sha(path) for key, path in images.items()}
        first = images["first"].read_bytes()
        check(first.startswith(b"\xff\xd8") and first.endswith(b"\xff\xd9"), "Incomplete JPEG")
        check(first == images["same"].read_bytes() == images["undo"].read_bytes(), "Reopen or undo changed JPEG")
        check(f"VERIFIED case={i} source={signatures['negative']}" in report, "Original not verified")
        changed = {}
        for label in ("first", "same", "plus", "undo", "twice"):
            pattern = rf"^RESULT case={i} [^\n]*? role={label} sha256={signatures[label]} changed=(\d+)$"
            values = re.findall(pattern, report, flags=re.MULTILINE)
            check(len(values) == 1, "Missing or duplicated output")
            count = int(values[0])
            check(count <= shape[0] * shape[1] and (count > 0) == (label in ("plus", "twice")), "Bad control")
            changed[label] = count
        output.append(dict(index=i, shape=shape, jpeg_bytes=len(first), sha256=signatures, changed=changed))
    check(output[2]["sha256"]["negative"] == output[3]["sha256"]["negative"], "LC input drift")
    check(output[2]["sha256"]["first"] != output[3]["sha256"]["first"], "LC missing")
    return output


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--inputs", type=Path, required=True, help="Directory with main/ and absolute classpath files")
    p.add_argument("--compiled-at", required=True, help="Full Git commit used for the app, engine and resources")
    p.add_argument("--compose-plugin", type=Path, required=True)
    p.add_argument("--android-jars", type=Path, required=True, help="Offline Robolectric SDK directory")
    p.add_argument("--library", type=Path, required=True, help="Your own trusted Linux libspektra.so")
    p.add_argument("--sha256", required=True, help="Expected local library SHA-256")
    p.add_argument("--out", type=Path, required=True, help="A NEW scratch directory")
    args = p.parse_args()
    check(sys.platform.startswith("linux"), "This probe targets Linux")
    check(re.fullmatch(r"[0-9a-f]{40}", args.compiled_at) is not None, "Use a full local commit ID")
    subprocess.run([sys.executable, str(ROOT / "tools/qa/android_suite.py"), "check"], check=True)
    check(git("rev-parse", args.compiled_at + "^{commit}") == args.compiled_at, "Invalid source reference")
    roots = ["app", "engine", "lib", "gradle", "build.gradle.kts", "settings.gradle.kts"]
    check(not git("status", "--porcelain", "--", *roots), "Dirty source or build configuration")
    check(not git("diff", "--name-only", args.compiled_at, "HEAD", "--", *roots), "Rebuild changed inputs")
    lib = args.library.resolve(strict=True)
    check(lib.name == "libspektra.so" and sha(lib) == args.sha256, "Wrong JNI binary")
    plugin = args.compose_plugin.resolve(strict=True)
    offline = args.android_jars.resolve(strict=True)
    source = args.inputs.resolve(strict=True)
    before = git("rev-parse", "HEAD")
    fixture = sha(PROBE)
    check(not git("status", "--porcelain", "--", "tools/quality/CameraReopenProbe.kt",
                  "tools/quality/camera_reopen.py"), "Uncommitted probe or runner")
    main_classes = source / "main"
    check((main_classes / "com/argentroom/app/camera/SpCameraDevelop.class").is_file(), "Missing app classes")
    compiler = classpath(source / "tools-path")
    compile_cp = classpath(source / "compile-tests-path")
    test_cp = classpath(source / "test-path")
    out = folder(args.out.resolve())
    classes = folder(out / "classes")
    execute(
        java(2450) + [
            "-cp", compiler, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
            "-jvm-target", "17", "-no-stdlib", "-no-reflect",
            "-classpath", os.pathsep.join((str(main_classes), compile_cp)),
            "-module-name", "camera_probe", "-d", classes, f"-Xfriend-paths={main_classes}",
            f"-Xplugin={plugin}", TESTS / "camera/CameraTestProviders.kt", TESTS / "ComposeHostActivityRule.kt", PROBE,
        ],
        ROOT, out / "compile.log",
    )
    cp = os.pathsep.join((str(classes), str(main_classes), test_cp))
    data = dict(
        scope="synthetic JPEG, Linux CPU JNI, Robolectric API 35, no sensor, no timing evidence",
        source=before, supplied_build=args.compiled_at,
        engine=git("rev-parse", "HEAD:engine"), library=args.sha256, fixture=fixture,
    )
    for mode in ("fast", "exact"):
        dest = folder(out / mode)
        result = execute(
            java(1800) + [
                "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={offline}",
                "--add-opens=java.base/java.io=ALL-UNNAMED", f"-Djava.io.tmpdir={folder(out / (mode + '-tmp'))}",
                f"-Djava.library.path={lib.parent}", f"-Dargentroom.assets={ASSETS}",
                f"-Dargentroom.artifacts={dest}", f"-Dargentroom.exact={str(mode == 'exact').lower()}",
                f"-XX:ErrorFile={out}/hs_err_pid%p.log", "-cp", cp,
                "org.junit.runner.JUnitCore", "com.argentroom.app.camera.CameraReopenProbe",
            ],
            ROOT / "app", out / (mode + ".log"),
        )
        data[mode] = measure(mode, result, dest)
        print(mode, "4 cases; re-export and undo match, both controls differ", flush=True)
    for a, b in zip(data["fast"], data["exact"]):
        check(a["sha256"]["negative"] == b["sha256"]["negative"], "Different source across modes")
    check(args.sha256 == sha(lib), "Library changed during the run")
    check(git("rev-parse", "HEAD") == before and sha(PROBE) == fixture, "Source changed during the run")
    check(not git("status", "--porcelain", "--", *roots), "Source or build changed during the run")
    with (out / "proof.json").open("x", encoding="utf-8") as f:
        json.dump(data, f, indent=2, allow_nan=False)
        f.write("\n")


if __name__ == "__main__":
    main()
