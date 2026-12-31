# SPDX-License-Identifier: GPL-3.0-or-later
"""Host checks for collection reporting, not simulations of a real phone or complete suite."""
import os
import sys
import tempfile
import unittest
from pathlib import Path

root = Path(os.environ["ARGENTROOM_PRODUCT_ROOT"])
sys.path.insert(0, str(root / "tools/qa"))
from android_results import required_classes, required_journeys, verify_results


class ActualTestReporting(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.dir = Path(temp.name)
        self.case = self.dir / "TEST-CameraTest.xml"
        self.gate = {"photo.CameraTest#takesOneShot"}
        self.classes = {"photo.CameraTest", "photo.OptInTest"}

    def report(self, cases):
        self.case.write_text("<testsuite>" + cases + "</testsuite>")
        verify_results(self.dir, self.classes, self.gate)

    def test_ordinary_compliance_alone_cannot_make_a_full_suite_pass(self):
        with self.assertRaisesRegex(ValueError, "Missing JUnit discovery"):
            self.report('<testcase classname="product.LegalTest" name="notice"/>')

    def test_optional_device_fixture_can_skip_but_critical_shutter_must_execute(self):
        self.report('<testcase classname="photo.CameraTest" name="takesOneShot[35]"/>'
                    '<testcase classname="photo.OptInTest" name="actualDevice"><skipped/></testcase>')
        with self.assertRaisesRegex(ValueError, "Missing successful outcomes"):
            self.report('<testcase classname="photo.CameraTest" name="takesOneShot"><skipped/></testcase>'
                        '<testcase classname="photo.OptInTest" name="unrelated"/>')

    def test_nonzero_exit_for_failure_and_empty(self):
        for cases in ('<testcase classname="photo.CameraTest" name="takesOneShot"><failure/></testcase>', ''):
            with self.assertRaisesRegex(ValueError, "passing test evidence"):
                self.report(cases)

    def test_source_filename_is_not_a_test_class_name(self):
        file = self.dir / "Shared.kt"
        file.write_text("package photo\nprivate class Fixture {}\nclass One {\n @Test fun run() {}\n}\n"
                        "class Two {\n @org.junit.Test fun run() {}\n}\n")
        self.assertEqual(required_classes([file]), {"photo.One", "photo.Two"})
        required = self.dir / "required.txt"
        required.write_text("# explanatory heading\nphoto.One#run\n")
        self.assertEqual(required_journeys(required, {"photo.One"}), {"photo.One#run"})
        with self.assertRaisesRegex(ValueError, "outside the suite"):
            required_journeys(required, {"photo.Two"})
