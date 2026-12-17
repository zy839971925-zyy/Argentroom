"""Argument audit: no Android device or credentials required. GPL-3.0."""
import json
import shlex
import unittest

from android_compile_profile import report


ROOT = "/private machine/engine/spektra-core"
TARGET = "--target=aarch64-none-linux-android24"
SOURCES = ("spektra.cpp", "spektra_jni.cpp", "kernels/fast_blur.cpp", "kernels/unpack_srgb.cpp")


def fixture(config="RelWithDebInfo", flags="-g -O2 -g -DNDEBUG"):
    log = f"""> Task :engine:spektra-core:configureCMake{config}[arm64-v8a]
> Task :engine:spektra-core:buildCMake{config}[arm64-v8a]
> Task :app:assembleRelease
BUILD SUCCESSFUL in 1m
""".encode()
    rows = []
    for name in SOURCES:
        src = f"{ROOT}/src/main/cpp/{name}"
        args = ["clang++", TARGET, *flags.split()]
        if name.endswith("unpack_srgb.cpp"):
            args += ["-fno-fast-math", "-ffp-contract=off"]
        args += ["-c", src]
        rows.append({"file": src, "directory": f"{ROOT}/.cxx/{config}/hash/arm64-v8a",
                     "command": shlex.join(args)})
    return rows, log


def read(db, log):
    return report(json.dumps(db).encode(), log)


class CompileProfileTest(unittest.TestCase):
    def test_release_label_does_not_assume_fast_math(self):
        db, log = fixture()
        db[0]["arguments"] = shlex.split(db[0].pop("command"))
        result = read(db, log)
        self.assertEqual(result["cmake"], "RelWithDebInfo")
        self.assertEqual(result["units"], 4)
        base, exact = result["selected_arguments_in_order"]
        self.assertEqual(base["arguments"], ("-g", "-O2", "-g", "-DNDEBUG"))
        self.assertEqual(exact["sources"], ["kernels/unpack_srgb.cpp"])
        self.assertEqual(exact["arguments"][-2:], ("-fno-fast-math", "-ffp-contract=off"))
        self.assertNotIn(ROOT, json.dumps(result))

    def test_order_and_per_unit_overrides_are_preserved(self):
        result = read(*fixture("Release", "-O2 -O3 -ffast-math -fno-finite-math-only"))
        exact = result["selected_arguments_in_order"][1]
        self.assertEqual(exact["arguments"], ("-O2", "-O3", "-ffast-math", "-fno-finite-math-only",
                                               "-fno-fast-math", "-ffp-contract=off"))

    def test_missing_controls_or_unrelated_build_fail(self):
        db, log = fixture()
        for bad in (log + log, log.replace(b"RelWithDebInfo", b"Release"),
                    log.replace(b"SUCCESSFUL", b"FAILED"), log.replace(b"assembleRelease", b"assembleDebug"),
                    log.replace(b"assembleRelease", b"assembleRelease SKIPPED")):
            with self.assertRaises(ValueError):
                read(db, bad)
        for rows in ([], db[:3], db + [db[3]], db[:2] + fixture("Release")[0][2:]):
            with self.assertRaises(ValueError):
                read(rows, log)

    def test_reject_hidden_options_and_wrong_target(self):
        db, log = fixture()
        for arg in ("--target=x86_64-none-linux-android24", TARGET + " @options",
                    TARGET + " -Xclang -ffast-math", TARGET + " --config=flags"):
            changed = dict(db[0], command=db[0]["command"].replace(TARGET, arg))
            with self.assertRaises(ValueError):
                read([changed, *db[1:]], log)


if __name__ == "__main__":
    unittest.main()
