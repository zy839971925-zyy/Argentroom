#!/usr/bin/env python3
"""Print the ARM64 Spektra flags actually listed for an Android release build.

Read only the two named files. Never execute a compilation command or print
host paths in a report. This inspects a build recipe, not effective machine instructions,
an APK signature, or a phone measurement. GPL-3.0.
"""
import argparse
from collections import defaultdict
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import shlex


def require(condition, message):
    if not condition:
        raise ValueError(message)


def report(database, build_log):
    rows = json.loads(database)
    require(isinstance(rows, list) and rows, "expected a non-empty compilation database")
    log = build_log.decode("utf-8").splitlines()
    require(sum(s.startswith("BUILD SUCCESSFUL") for s in log) == 1
            and not any(s.startswith("BUILD FAILED") for s in log), "need one successful plain Gradle log")
    tasks = {s.split()[2] for s in log if s.startswith("> Task :")}
    require(":app:assembleRelease" in tasks, "expected :app:assembleRelease")
    require(not any(s.startswith("> Task :app:assembleRelease ") and s.split()[-1] in ("SKIPPED", "NO-SOURCE")
                    for s in log), "inactive assemble task")
    groups = defaultdict(list)
    sources = set()
    directories = set()
    targets = set()
    for row in rows:
        directory = PurePosixPath(row["directory"])
        directories.add(directory)
        require(directory.name == "arm64-v8a" and directory.parents[2].name == ".cxx"
                and directory.parents[3].parts[-2:] == ("engine", "spektra-core"),
                "use the Linux Android ARM64 engine compilation database")
        file = PurePosixPath(row["file"])
        engine = directory.parents[3] / "src/main/cpp"
        require(engine in file.parents, "expected a Spektra source under src/main/cpp")
        source = file.relative_to(engine).as_posix()
        require(".." not in file.parts and re.fullmatch(r"[\w./+-]+\.cpp", source)
                and source not in sources, "duplicate or unexpected Spektra source")
        sources.add(source)
        # CMake on Linux uses command; accept the compilation database's argv form too.
        args = row["arguments"] if "arguments" in row else shlex.split(row["command"])
        require(isinstance(args, list) and all(isinstance(arg, str) for arg in args)
                and "-c" in args and str(file) in args, "inconsistent compilation arguments")
        require(not any(arg.startswith(("@", "--config", "-Xclang")) for arg in args),
                "indirect compiler arguments need manual review")
        target = [s for s in args if s.startswith("--target=")]
        require(len(target) == 1 and re.fullmatch(r"--target=aarch64-(?:none-)?linux-android\d+", target[0]),
                "expected one AArch64 Android target per source")
        targets.add(target[0].split("=")[1])
        flags = tuple(arg for arg in args if re.fullmatch(
            r"-O(?:\d+|g|s|z|fast)?|-[DU]NDEBUG(?:=\d+)?|-g\d*|-f(?:no-)?"
            r"(?:fast-math|finite-math-only|unsafe-math-optimizations|associative-math|"
            r"fp-contract=(?:off|on|fast)|fp-model=(?:precise|strict|fast|aggressive))", arg))
        require(any(flag.startswith("-O") for flag in flags), "no explicit optimization argument")
        groups[flags].append(source)

    require(len(directories) == len(targets) == 1, "mixed NDK databases")
    require({"spektra.cpp", "spektra_jni.cpp", "kernels/fast_blur.cpp",
             "kernels/unpack_srgb.cpp"} <= sources, "missing engine or numerical control source")
    config = next(iter(directories)).parents[1].name
    require(config in ("RelWithDebInfo", "Release", "MinSizeRel"), "not a release CMake configuration")
    for phase in ("configure", "build"):
        task = f":engine:spektra-core:{phase}CMake{config}[arm64-v8a]"
        require(task in tasks, f"log does not include {task}")
        require(not any(s.startswith(f"> Task {task} ") and s.split()[-1] in ("SKIPPED", "NO-SOURCE")
                        for s in log), "inactive CMake task")

    return {
        "gradle": "assembleRelease",
        "cmake": config,
        "target": next(iter(targets)),
        "units": len(sources),
        "selected_arguments_in_order": [
            {"arguments": flags, "units": len(files), "sources": sorted(files)}
            for flags, files in sorted(groups.items())
        ],
        "database_sha256": hashlib.sha256(database).hexdigest(),
        "build_log_sha256": hashlib.sha256(build_log).hexdigest(),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("database", type=Path)
    parser.add_argument("build_log", type=Path)
    args = parser.parse_args()
    try:
        result = report(args.database.read_bytes(), args.build_log.read_bytes())
    except (ValueError, OSError) as exc:
        parser.error(str(exc))
    except (TypeError, IndexError, KeyError):
        parser.error("invalid compilation database record")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
