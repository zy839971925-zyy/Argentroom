# SPDX-License-Identifier: GPL-3.0-only
"""Synthetic shell fixtures only. No test opens a real connection, emulator or app."""
from dataclasses import replace
import subprocess
import unittest
from unittest.mock import patch

from tools.ci import gallery_guest_readiness as g

TIME = 1797586200
PID = "1817"
SETUP = g.Focus("2a9b0c1", g.SETUP_ANR, g.HOME)
HOME = g.Focus("b4a100", "com.google.android.apps.nexuslauncher/.NexusLauncherActivity", g.HOME)
OLD = g.Focus("a5d200", "com.argentroom.app/.MainActivity", g.PREVIOUS)
UNKNOWN = replace(SETUP, title="Application Not Responding: com.android.systemui")
EVIDENCE = {"systemOwnsFocusedWindow": True, "sdkSetupIsSystemPackage": True,
            "matchingRecentLivePidEventAgeMs": 12000}


def event(timestamp, pid=PID, package=g.SETUP, user=0):
    return f'{timestamp:.3f} 570 4505 I am_anr : [{user},{pid},{package},952,"raw reason not retained"]'


class FakeDevice:
    def __init__(self, focus, *, phase="boot", diagnosis=None, pid=PID, initial_boot=True):
        self.time = 0.0
        self.deadline = 9.0
        self.phase = phase
        self.foci = list(focus)
        self.diagnosis = EVIDENCE.copy() if diagnosis is None else diagnosis
        self.live_pid = pid
        self.commands = []
        self.ready = initial_boot

    def monotonic(self):
        return self.time

    def pause(self, seconds):
        self.time += seconds

    def checked_platform(self, phase):
        if self.phase != phase:
            raise ValueError("fake guest phase mismatch")

    def provisioned(self):
        return self.ready

    def inspect_focus(self):
        if len(self.foci) > 1:
            return self.foci.pop(0)
        return self.foci[0] if self.foci else None

    def setup_diagnosis(self, current):
        return self.diagnosis.copy(), PID

    def target_packages(self):
        return {"package:" + g.APP} if self.phase == "previous" else set()

    def shell(self, *args, **_kwargs):
        if args == ("am", "get-current-user"):
            return "0"
        if args == ("pidof", g.SETUP):
            return self.live_pid
        if args == ("am", "force-stop", "--user", "0", g.SETUP):
            self.commands.append(args)
            return ""
        raise AssertionError(f"unexpected shell command {args}")


class GuestReadinessTests(unittest.TestCase):
    def test_focus_and_app_agree_in_display_dump_not_just_any_window_title(self):
        raw = "\n".join((" mTopFocusedDisplayId=0",
                         f" mCurrentFocus=Window{{{HOME.token} u0 {HOME.title}}}",
                         f" mFocusedApp=ActivityRecord{{02871 u0 {g.HOME} t2}}"))
        self.assertEqual(g.parse_focus(raw), HOME)
        self.assertTrue(g.parse_focus(raw).has_activity(g.HOME))
        self.assertIsNone(g.parse_focus(raw.replace("mTopFocusedDisplayId=0", "mTopFocusedDisplayId=2")))
        self.assertIsNone(g.parse_focus(raw + "\n mCurrentFocus=Window{28ab u0 Secret}"))
        self.assertIsNone(g.parse_focus(raw.replace("u0", "u10")))
        self.assertIsNone(g.parse_focus(raw.replace("mCurrentFocus=", "Window #1 ")))
        self.assertEqual(g.parse_focus(raw.replace(f"mCurrentFocus=Window{{{HOME.token} u0 {HOME.title}}}",
                                                 f"mCurrentFocus=Window{{2a9b0c1 u0 {g.SETUP_ANR}}}")), SETUP)
        self.assertFalse(SETUP.has_activity(g.HOME))  # underlying resumed Launcher is not foreground

    def test_exact_live_wms_token_and_android_system_owner_are_required(self):
        rows = "\n".join((f"  Window #3 Window{{{SETUP.token} u0 {SETUP.title}}}:",
                          "    mDisplayId=0 rootTaskId=8",
                          "    mOwnerUid=1000 showForAllUsers=true package=android appop=NONE",
                          f"  Window #4 Window{{b4a100 u0 {HOME.title}}}:",
                          "    mOwnerUid=10111 showForAllUsers=false package=com.google.android.apps.nexuslauncher appop=NONE"))
        self.assertTrue(g.system_owns_setup_dialog(SETUP, rows))
        self.assertFalse(g.system_owns_setup_dialog(SETUP, rows.replace("mOwnerUid=1000", "mOwnerUid=10111")))
        self.assertFalse(g.system_owns_setup_dialog(SETUP, rows.replace("package=android ", "package=other ")))
        self.assertFalse(g.system_owns_setup_dialog(SETUP, rows.replace(SETUP.token, "fe12")))
        self.assertFalse(g.system_owns_setup_dialog(SETUP, rows.replace(SETUP.title, UNKNOWN.title)))
        self.assertFalse(g.system_owns_setup_dialog(SETUP, rows + "\n" + rows))
        wrong_user_record = rows.replace("mOwnerUid=1000", "mOwnerUid=10111") + (
            "\n  Window #8 Window{aa0 u10 unrelated}:\n    mOwnerUid=1000 package=android")
        self.assertFalse(g.system_owns_setup_dialog(SETUP, wrong_user_record))

    def test_package_user_event_pid_and_guest_clock_all_correspond(self):
        self.assertEqual(g.matching_setup_anr(event(TIME-12), str(TIME), PID), 12000)
        self.assertEqual(g.matching_setup_anr(event(TIME+.5), str(TIME), PID), 0) # whole-second guest clock
        for raw in (event(TIME-61), event(TIME+5), event(TIME-3, pid="2817"),
                    event(TIME-1, user=10), event(TIME-1, package=g.APP),
                    event(TIME-1, package=g.SETUP+":child"), event(TIME-1).replace("am_anr", "am_crash")):
            with self.subTest(raw=raw):
                self.assertIsNone(g.matching_setup_anr(raw, str(TIME), PID))
        self.assertIsNone(g.matching_setup_anr(event(TIME-1), str(TIME), PID+" 2000"))

    def test_any_missing_permission_or_attribution_blocks_the_setup_action(self):
        baseline = dict(phase="boot", opted_in=True, attempted=False, ready_guest=True, focus=SETUP,
                        refreshed_focus=SETUP, presence=set(), probe_pid=PID,
                        refreshed_pid=PID, diagnosis=EVIDENCE.copy())
        self.assertTrue(g.may_stop_sdk_setup(**baseline))
        negatives = ({"phase":"previous"}, {"opted_in":False}, {"attempted":True}, {"ready_guest":False},
                     {"focus":UNKNOWN}, {"refreshed_focus":UNKNOWN},
                     {"refreshed_focus":replace(SETUP, token="000abcd")}, {"presence":{"package:"+g.APP}},
                     {"refreshed_pid":"8888"}, {"probe_pid":""},
                     {"diagnosis":dict(EVIDENCE, systemOwnsFocusedWindow=False)},
                     {"diagnosis":dict(EVIDENCE, sdkSetupIsSystemPackage=False)},
                     {"diagnosis":dict(EVIDENCE, matchingRecentLivePidEventAgeMs=None)})
        for change in negatives:
            with self.subTest(change=change):
                self.assertFalse(g.may_stop_sdk_setup(**(baseline | change)))

    def test_repair_once_then_recheck_front_no_repair_in_healthiest_route(self):
        guest = FakeDevice([SETUP, SETUP, HOME])
        report = {}
        receipts = []
        def record():
            self.assertEqual(guest.commands, [])
            receipts.append(report.copy())
        g.await_foreground(guest, "boot", True, report, pause=guest.pause, record_attempt=record)
        self.assertEqual(guest.commands, [("am","force-stop","--user","0",g.SETUP)])
        self.assertEqual(len(receipts), 1)
        self.assertTrue(receipts[0]["setupStopAttempted"])
        self.assertEqual(report["result"], "READY")
        self.assertGreaterEqual(guest.time, g.HOLD)
        for phase, focus in (("boot", HOME), ("previous", OLD)):
            guest = FakeDevice([focus], phase=phase)
            g.await_foreground(guest, phase, False, {}, pause=guest.pause)
            self.assertEqual(guest.commands, [])
            self.assertGreaterEqual(guest.time, g.HOLD)

    def test_original_anr_unknown_modal_and_failed_repair_do_not_become_green(self):
        for foci, opted_in, desired_stops, extra in (
            ([SETUP], False, 0, {}),
            ([SETUP], True, 0, {"pid": "3999"}),
            ([SETUP], True, 0, {"initial_boot": False}),
            ([SETUP, UNKNOWN], True, 0, {}),
            ([UNKNOWN], True, 0, {}),
            ([SETUP], True, 1, {}),
        ):
            with self.subTest(foci=foci,opted_in=opted_in,expected=desired_stops,extra=extra):
                guest=FakeDevice(foci, **extra)
                report={}
                with self.assertRaises(TimeoutError):
                    g.await_foreground(guest, "boot", opted_in, report, pause=guest.pause)
                self.assertEqual(len(guest.commands), desired_stops)
                self.assertNotIn("result",report)

    def test_hold_resets_when_the_dialog_returns_or_token_changes(self):
        hold=g.Hold()
        self.assertFalse(hold.observe(5, HOME, g.HOME))
        self.assertFalse(hold.observe(7.1, SETUP, g.HOME))
        self.assertFalse(hold.observe(7.2, HOME, g.HOME))
        self.assertFalse(hold.observe(7.5, HOME, g.HOME))
        self.assertFalse(hold.observe(9.0, replace(HOME, token="bead"), g.HOME))
        self.assertFalse(hold.observe(10, replace(HOME, token="bead"), g.HOME))
        self.assertTrue(hold.observe(11.1, replace(HOME, token="bead"), g.HOME))

    def test_device_adapter_does_not_select_a_personal_serial(self):
        with patch.object(g.subprocess, "run") as calls, patch.object(
                g.argparse.ArgumentParser, "parse_args") as args:
            args.return_value = g.argparse.Namespace(phase="boot", serial="personal-serial",
                evidence=g.Path("/unused"), repair_known_setup_anr=True)
            with self.assertRaises(SystemExit), patch("sys.stderr"):
                g.main()
            calls.assert_not_called()

    def test_missing_or_flaky_transport_does_not_expose_raw_shell_error(self):
        device = g.Device("emulator-5554", 7, monotonic=lambda:0)
        reply = subprocess.CompletedProcess([], 1, "", "personal device info: not retained")
        with patch.object(g.subprocess, "run", return_value=reply):
            with self.assertRaisesRegex(ValueError, "^Guest readiness shell command failed$"):
                device.shell("pidof", g.SETUP, allow_absent=True)


if __name__ == "__main__":
    unittest.main()
