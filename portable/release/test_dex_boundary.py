"""Small, offline examples shaped like Android build-tools' default dexdump."""
# SPDX-License-Identifier: GPL-3.0-only
from __future__ import annotations
from product_checkout import PRODUCT_ROOT

import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str((PRODUCT_ROOT / 'tools') / "r8_check"))
try:
    from dex_boundary import DexClass, Requirement, index_dump, main, mismatch, requirements
finally:
    sys.path.pop(0)


OWNER = "Lexample/Target$Nested;"
EXAMPLE = f"""Processing 'classes.dex'...
Class #13            -
  Class descriptor  : '{OWNER}'
  Access flags      : 0x0011 (PUBLIC FINAL)
  Superclass        : 'Lexample/A;'
  Interfaces        -
    #0              : 'Lexample/I;'
  Static fields     -
  Instance fields   -
    #0              : (in {OWNER})
      name          : 'value'
      type          : 'I'
      access        : 0x0011 (PUBLIC FINAL)
  Direct methods    -
    #0              : (in {OWNER})
      name          : '<init>'
      type          : '()V'
  Virtual methods   -
    #0              : (in {OWNER})
      name          : 'get$original'
      type          : '()Ljava/lang/Object;'
    #1              : (in {OWNER})
      name          : 'get$original'
      type          : '(I)Ljava/lang/String;'
    #2              : (in {OWNER})
      name          : 'nativeOther'
      type          : '()Ljava/lang/String;'
  source_file_idx   : 2 (SourceFile)
"""


def superclass(name: str, parent: str) -> str:
    return (f"Class descriptor  : 'Lexample/{name};'\n"
            f"Superclass        : 'Lexample/{parent};'\n")


class DexContracts(unittest.TestCase):
    def setUp(self) -> None:
        self.classes = index_dump(iter(EXAMPLE.splitlines()), {OWNER})

    def test_own_name_signature_and_kind(self) -> None:
        for kind, name, signature in (
            ("method", "<init>", "()V"),
            ("method", "get$original", "()Ljava/lang/Object;"),
            ("method", "get$original", "(I)Ljava/lang/String;"),
            ("method", "nativeOther", ""),  # lookup by exported name
            ("field", "value", "I"),
        ):
            self.assertEqual(mismatch(Requirement(OWNER, kind, name, signature), self.classes), "")
        for kind, name, signature in (
            ("method", "get$original", "()Ljava/lang/String;"),  # neighbouring prototype
            ("method", "get.original", ""),  # not a regex
            ("method", "value", ""),  # field with same name
            ("field", "nativeOther", ""),
            ("field", "value", "Z"),
        ):
            self.assertTrue(mismatch(Requirement(OWNER, kind, name, signature), self.classes))

    def test_cross_dex_facade_chain_and_direct_interface(self) -> None:
        parts = [EXAMPLE, "Processing 'classes2.dex'...\n", superclass("A", "B")]
        classes = index_dump("".join(parts).splitlines(), {OWNER})
        self.assertEqual(mismatch(Requirement(OWNER, "ancestor", "Lexample/B;"), classes), "")
        self.assertTrue(mismatch(Requirement(OWNER, "ancestor", "Lexample/C;"), classes))
        self.assertEqual(mismatch(Requirement(OWNER, "interface", "Lexample/I;"), classes), "")
        self.assertTrue(mismatch(Requirement(OWNER, "interface", "Lexample/A;"), classes))
        self.assertTrue(mismatch(Requirement("Lexample/A;", "interface", "Lexample/I;"), classes))

    def test_cycle_missing_owner_and_depth_limit(self) -> None:
        self.classes["Lexample/A;"] = DexClass(parent=OWNER)
        self.assertTrue(mismatch(Requirement(OWNER, "ancestor", OWNER), self.classes))
        self.assertTrue(mismatch(Requirement("Lexample/Missing;", "class"), self.classes))
        chain = {f"L{i};": DexClass(parent=f"L{i+1};") for i in range(35)}
        self.assertFalse(mismatch(Requirement("L0;", "ancestor", "L32;"), chain))
        self.assertTrue(mismatch(Requirement("L0;", "ancestor", "L33;"), chain))

    def test_only_java_lang_object_can_have_no_parent(self) -> None:
        root = "Ljava/lang/Object;"
        text = EXAMPLE.replace(OWNER, root).replace("  Superclass        : 'Lexample/A;'\n", "")
        classes = index_dump(text.splitlines(), {root})
        self.assertFalse(mismatch(Requirement(root, "class"), classes))
        with self.assertRaises(ValueError):
            index_dump(text.replace(root, OWNER).splitlines(), {OWNER})

    def test_invalid_owner_mismatched_type_and_incomplete_records(self) -> None:
        for text in (
            EXAMPLE + EXAMPLE,
            EXAMPLE.replace("      type          : 'I'", "      type          : 'I'\n      type          : 'I'"),
            EXAMPLE.replace("'(I)Ljava/lang/String;'", "'()Ljava/lang/Object;'"),
            EXAMPLE.replace("'(I)Ljava/lang/String;'", "'(IUntermi'"),
            EXAMPLE.replace("    #0              : 'Lexample/I;'", "    #0              : 'Lexample/I;'\n    #1              : 'Lexample/I;'"),
            EXAMPLE.split("source_file_idx")[0],
            EXAMPLE.replace(f"(in {OWNER})", "(in Lwrong;)", 1),
            EXAMPLE.replace("type          : 'I'", "type          : '()V'"),
            EXAMPLE.replace("name          : 'value'", ""),
            EXAMPLE.replace("type          : '()V'", ""),
            EXAMPLE.split("type          : '()Ljava/lang/String;'")[0],
            EXAMPLE.split("Superclass")[0],
        ):
            with self.assertRaises(ValueError):
                index_dump(text.splitlines(), {OWNER})

    def test_required_inputs_are_not_optional(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "jni.tsv"
            for bad in ("", "\n", "bad\tclass\n", OWNER + "\tfield\tv\t(I)V",
                        OWNER + "\tmethod\t\t()V", OWNER + "\tinterface\tLI;",
                        OWNER + "\tmethod\tfoo", OWNER + "\tclass\textra"):
                path.write_text(bad, encoding="utf-8")
                with self.assertRaises(ValueError):
                    requirements(path, native=True)
            path.write_text(OWNER + "\tmethod\tnativeOther\t\r\n", encoding="utf-8")
            self.assertEqual(requirements(path, native=True), [Requirement(OWNER, "method", "nativeOther")])

    def test_identical_static_and_native_demands_are_both_counted(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            dump, manual, native = (Path(temp) / x for x in ("dump", "manual", "native"))
            dump.write_text(EXAMPLE, encoding="utf-8")
            for path in (manual, native):
                path.write_text(OWNER + "\tmethod\tget$original\t()Ljava/lang/Object;\n", encoding="utf-8")
            log = io.StringIO()
            with contextlib.redirect_stdout(log):
                self.assertEqual(main(dump, manual, native), 0)
            self.assertEqual(log.getvalue().count("  ok "), 2)

    def test_combines_both_manifests_and_reports_either_failure(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            dump, manual, native = (Path(temp) / x for x in ("dump", "manual", "native"))
            manual.write_text(OWNER + "\tclass\n" + OWNER + "\tinterface\tLexample/I;\n", encoding="utf-8")
            native.write_text(OWNER + "\tmethod\tget$original\t()Ljava/lang/Object;\n", encoding="utf-8")
            for content, expected in (
                (EXAMPLE, 0),
                ("", 1),
                (EXAMPLE.replace("Lexample/I;", "Lexample/J;"), 1),
                (EXAMPLE.replace("()Ljava/lang/Object;", "()J"), 1),
            ):
                dump.write_text(content, encoding="utf-8")
                log = io.StringIO()
                with contextlib.redirect_stdout(log):
                    self.assertEqual(main(dump, manual, native), expected)
                self.assertIn("1 native-resolved requirements checked", log.getvalue())
                self.assertEqual("  FAIL " in log.getvalue(), bool(expected))


if __name__ == "__main__":
    unittest.main()
