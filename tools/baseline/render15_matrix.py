# SPDX-License-Identifier: GPL-3.0-only
"""Optional, local 40-export evidence matrix. Never install, clear data or publish."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile

import bench_report
import run_render15 as gate

SMALL, LARGE = gate.SIZES
# Fixed, interleaved order. The second half swaps sizes for the same look/format pairs.
ORDER = (
    ("default", "JPEG_Q95", SMALL), ("800t", "PNG8", LARGE),
    ("800t", "JPEG_Q95", SMALL), ("default", "PNG8", LARGE),
    ("800t", "JPEG_Q95", LARGE), ("default", "PNG8", SMALL),
    ("default", "JPEG_Q95", LARGE), ("800t", "PNG8", SMALL),
)
PHASES = ("decode", "simulate", "grade", "encode")
DIGEST = re.compile(r"[0-9a-fA-F]{64}")
SAFE_LABEL = re.compile(r"[\w+(). -]{1,80}")


class Mismatch(Exception):
    """Only fixed reasons, never a device value, filename or raw validation result."""


def require(ok: bool, reason: str) -> None:
    if not ok:
        raise Mismatch(reason)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def target(serial: str) -> str:
    """Pin adb to one physical transport without logging or saving its serial."""
    def adb(*command: str) -> str:
        proc = subprocess.run(["adb", "-s", serial, *command] if serial else ["adb", *command],
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=20)
        if proc.returncode:
            raise gate.CaptureFailure("one authorized adb phone required; specify --serial if needed")
        return proc.stdout.decode("utf-8", errors="replace").strip()

    serial = adb("get-serialno")
    if not serial or serial == "unknown" or any(c.isspace() for c in serial):
        raise gate.CaptureFailure("no single adb target")
    sdk = adb("shell", "getprop", "ro.build.version.sdk")
    abi = adb("shell", "getprop", "ro.product.cpu.abi")
    if (not sdk.isdecimal() or int(sdk) < 29 or abi != "arm64-v8a"
            or any(adb("shell", "getprop", key) == "1" for key in ("ro.kernel.qemu", "ro.boot.qemu"))):
        raise gate.CaptureFailure("physical ARM64 phone with Android 10+ required")
    return serial


def sample_evidence(sample: dict, routes: dict) -> dict:
    """Project onto a numeric allowlist. Do not copy logs, URIs, source names or traces."""
    total, phases = sample["total_ms"], sample["phases_ms"]
    wait = sample["thermal_wait"]
    require(all(type(v) is int and v >= 0 for v in (
        total, sample["run_index"], sample["render_id"], sample["container_bytes"],
        sample["phases_sum_ms"], wait["waited_ms"], *(phases[k] for k in PHASES),
    )), "missing or invalid counters")
    require(total > 0 and sample["container_bytes"] > 0 and sample["render_id"] > 0
            and phases["simulate"] > 0 and phases["decode"] > 0 and phases["encode"] > 0
            and sum(phases[k] for k in PHASES) == sample["phases_sum_ms"],
            "missing work or inconsistent phase totals")
    require(all(type(wait.get(k)) is int and wait[k] == 0
                for k in ("required", "start_status", "timer_start_status"))
            and wait.get("timed_out") is False, "cool start not verified")
    for key in ("engine_sample_sha256", "decoded_sample_sha256",
                "normalized_metadata_sha256", "container_sha256"):
        require(bool(DIGEST.fullmatch(sample[key])), "digest missing or malformed")
    detail = sample["decode_breakdown_ms"]
    breakdown = {k: detail[k] for k in ("bitmap_decode", "get_pixels", "convert")}
    require(type(sample.get("used_native_bitmap_ingress")) is bool
            and all(type(v) is int and v >= 0 for v in breakdown.values()),
            "missing decode evidence")
    end_status = sample["environment"]["thermal_status"]
    require(type(end_status) is int and 0 <= end_status <= 6, "thermal status missing")
    matches = re.findall(r"\bgpu_film=ok([0-9]{1,10})/calls([0-9]{1,10})\b",
                         routes.get(str(sample["render_id"]), ""))
    ok, calls = (int(v) for v in matches[0]) if len(matches) == 1 else (None, None)
    if ok is not None and ok > calls:
        ok = calls = None  # conflicting optional log evidence cannot establish dispatch
    return {
        "index": sample["run_index"], "state": sample["state"], "total_ms": total,
        "phases_ms": {k: phases[k] for k in PHASES},
        "decode_breakdown_ms": breakdown,
        "used_native_bitmap_ingress": sample["used_native_bitmap_ingress"],
        "thermal_wait_ms": wait["waited_ms"], "start_thermal": 0, "end_thermal": end_status,
        "film_gpu_engaged": ok,
        "film_gpu_calls": calls,
    }


def evaluate(group: tuple, corpus: dict, capture: dict, routes: dict, sha: str) -> tuple:
    """Validate provenance and complete work *before* grading the 15-second target."""
    look, fmt, size = group
    device, app = capture["device"], capture["app"]
    proto = capture["protocol"]
    require(app.get("package") == "com.argentroom.app" and
            type(app.get("version_code")) is int and app["version_code"] > 0 and
            bool(SAFE_LABEL.fullmatch(app["version_name"])) and
            bool(SAFE_LABEL.fullmatch(device["model"])) and
            device.get("abis", [None])[0] == "arm64-v8a" and
            type(device.get("sdk_int")) is int and device["sdk_int"] >= 29 and
            bool(device.get("build_fingerprint")), "app or physical phone identity missing")
    require(proto.get("strict_render15") is True and proto.get("gate_runs") == gate.RUNS
            and proto.get("idle_between_runs_ms") == 60_000
            and proto.get("max_thermal_wait_ms") == 300_000
            and all(proto.get(k) is True for k in ("gpu_export", "fast_render", "fast_noise"))
            and (capture["corpus"]["width"], capture["corpus"]["height"]) == size
            and (corpus["source"]["width"], corpus["source"]["height"]) == size
            and bool(DIGEST.fullmatch(corpus["source"]["sha256"]))
            and type(corpus["source"]["bytes"]) is int and corpus["source"]["bytes"] > 0,
            "wrong size or unmatched instrumentation")
    require(not bench_report.check_artifact(capture, corpus, sha),
            "APK or generated input mismatch")
    require(not gate.check(capture, size, fmt, look, enforce_limit=False),
            "cold/warm order, thermal, route, cache or full-size mismatch")
    require(not bench_report.identity_findings(capture, corpus)
            and not bench_report.reconciliation_findings(capture)
            and not bench_report.journey_findings(capture)
            and capture["journeys"]["cancellation"] in (
                "cancelled:CancellationException", "completed_before_cancel"),
            "output, stage reconciliation or lifecycle mismatch")
    samples = [sample_evidence(s, routes) for s in capture["samples"]]
    identity = (device["model"], device["sdk_int"], device["build_fingerprint"],
                app["version_name"], app["version_code"])
    misses = [s["index"] for s in samples if s["total_ms"] > gate.LIMIT_MS]
    return identity, {
        "film": gate.LOOKS[look][1], "paper": gate.LOOKS[look][2],
        "status": "OVER_BUDGET" if misses else "PASS", "samples": samples,
        "cold_ms": samples[0]["total_ms"], "max_warm_ms": max(s["total_ms"] for s in samples[1:]),
        "max_total_ms": max(s["total_ms"] for s in samples),
        "max_simulate_ms": max(s["phases_ms"]["simulate"] for s in samples),
        "over_budget_indices": misses,
        "source_sha256": corpus["source"]["sha256"],
    }


def report_status(groups: list[dict]) -> str:
    if len(groups) != len(ORDER):
        return "INCOMPLETE"
    for group, (look, fmt, (w, h)) in zip(groups, ORDER):
        if (group.get("status") not in ("PASS", "OVER_BUDGET")
                or (group.get("look"), group.get("format"), group.get("size"))
                != (look, fmt, f"{w}x{h}")
                or len(group.get("samples", [])) != gate.RUNS):
            return "INCOMPLETE"
    return "OVER_BUDGET" if any(g["status"] == "OVER_BUDGET" for g in groups) else "PASS"


def write_summary(folder: Path, report: dict) -> None:
    groups = report["groups"]
    report["status"] = report_status(groups)
    n = sum(len(g.get("samples", [])) for g in groups)
    rows = [
        "# Argentroom · Render 15",
        "", f"**{report['status']}** · {n}/{len(ORDER) * gate.RUNS} verified exports · "
        f"{gate.LIMIT_MS:,} ms maximum for every run, including cold.",
        "", f"APK SHA-256: `{report['apk_sha256']}`",
    ]
    if "phone" in report:
        info = report["phone"]
        rows.append(f"Phone: {info['model']} · API {info['sdk']} · ARM64 · "
                    f"app {info['version']} ({info['code']})")
    rows += [
        "", "| Look | Format | Size | Cold ms | Worst warm ms | Worst total ms | Worst simulate ms | Result |",
        "|:--|:--|:--|--:|--:|--:|--:|:--|",
    ]
    for g in groups:
        cols = [g["look"], g["format"], g["size"]]
        cols.extend(str(g.get(k, "·")) for k in ("cold_ms", "max_warm_ms", "max_total_ms", "max_simulate_ms"))
        cols.append(g["status"])
        rows.append("| " + " | ".join(cols) + " |")
        if "reason" in g:
            rows.append(f"| Stop | {g['reason']} | | | | | | |")
    rows += [
        "", "Synthetic full-size inputs. Total covers decode through Gallery publication, not a UI tap.",
        "Simulate is one phase, not end-to-end time. Column peaks need not come from the same run.",
        "Each group uses one cold process render and four warm uncached renders, with 60 s idle between runs.",
        "Per-run timings and thermal waits are in report.json. Null GPU counters mean unverified, not CPU.",
        "This is a local measurement summary, not device attestation or a guarantee for other images.",
    ]
    for filename, text in (("report.json", json.dumps(report, ensure_ascii=False, indent=2)),
                           ("report.md", "\n".join(rows))):
        tmp = folder / ("." + filename + ".tmp")
        tmp.write_text(text + "\n", encoding="utf-8")
        tmp.replace(folder / filename)


def run_matrix(args: argparse.Namespace) -> int:
    folder = args.matrix
    try:
        sha = sha256_file(args.apk)
        folder.mkdir(mode=0o700)
    except OSError:
        print("Cannot read the APK or create a new private report directory.", file=sys.stderr)
        return 2
    report = {
        "schema": "argentroom.render15.v1", "apk_sha256": sha, "limit_ms": gate.LIMIT_MS,
        "protocol": {
            "idle_between_runs_ms": 60000, "max_thermal_wait_ms": 300000, "cache_bypassed": True,
            "fast_render": True, "fast_noise": True, "gpu_requested": True,
            "edr": True, "grain": True, "halation": True, "dir_couplers": True,
        },
        "groups": [dict(look=look, format=fmt, size=f"{size[0]}x{size[1]}",
                        status="NOT_RUN") for look, fmt, size in ORDER],
    }
    write_summary(folder, report)
    print("40 uncached exports · 32 minutes idle alone, plus work and up to 5 minutes "
          "cooling before each sample. Keep the test phone connected.", flush=True)
    fixed = None
    input_hashes = {}
    serial = ""
    for i, group in enumerate(ORDER):
        look, fmt, size = group
        row = report["groups"][i]
        print(f"[{i+1}/{len(ORDER)}] {look} {fmt} {row['size']}", flush=True)
        try:
            if not serial:
                serial = target(args.serial)
            job = argparse.Namespace(apk=args.apk, serial=serial, look=look, format=fmt)
            with tempfile.TemporaryDirectory(prefix="argentroom-render15-") as private:
                evidence = gate.collect(job, Path(private), size, strict=True)
                current, result = evaluate(group, *evidence, sha)
            require(input_hashes.setdefault(size, result["source_sha256"]) == result["source_sha256"],
                    "generated input changed between groups")
            if fixed is None:
                fixed = current
                model, sdk, _, version, code = fixed
                def public_label(value: str) -> str:
                    return "withheld" if serial.casefold() in value.casefold() else value
                report["phone"] = dict(model=public_label(model), sdk=sdk,
                                       version=public_label(version), code=code)
            require(fixed == current, "phone build or app version changed")
            row.update(result)
        except subprocess.TimeoutExpired:
            row.update(status="BLOCKED", reason="target or capture timed out; check test phone")
        except gate.CaptureFailure as error:
            row.update(status="BLOCKED", reason=str(error))
        except (Mismatch, gate.InvalidEvidence) as error:
            row.update(status="INVALID", reason=str(error))
        except (OSError, subprocess.SubprocessError, bench_report.ReportError,
                KeyError, IndexError, ValueError, TypeError, AttributeError):
            row.update(status="INVALID", reason="unreadable or malformed capture")
        except KeyboardInterrupt:
            row.update(status="BLOCKED", reason="interrupted by operator")
        write_summary(folder, report)
        if "reason" in row:
            print(f"{row['status']}: {row['reason']}. No pass for an incomplete matrix.", file=sys.stderr)
            return 2
        print(f"{row['status']}: cold {row['cold_ms']} ms; worst warm {row['max_warm_ms']} ms", flush=True)
    print(f"{report['status']}: full matrix. See report.md and report.json.")
    return {"PASS": 0, "OVER_BUDGET": 1}.get(report["status"], 2)
