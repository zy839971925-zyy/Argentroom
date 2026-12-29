#!/usr/bin/env python3
"""New voluntary assumption only; strict baseline and its full RAW proof
are not repeated. Actual Android camera with actual UNKNOWN metadata,
explicit per-surface consent, same camera generation, one true shutter,
and reset on turning the look off. Not a physical-phone claim.
SPDX-License-Identifier: GPL-3.0-or-later
"""
import argparse
import re
import time
from pathlib import Path
from camera_avd_smoke import PACKAGE
from camera_live_look_avd import LiveProof, OFF, OPTION

ASSUME="Assume sRGB for unknown SDR (experiment)"
UNAVAILABLE="Original finder · look unavailable"
ASSUMED="Approx. film look · assumed sRGB"
ACTIVE_DESC="SDR viewfinder · approximate film look, sRGB assumed"


class UnknownProof(LiveProof):
    def observed(self, want):
        logs=self.shell("logcat","-d","-v","brief")
        rows=re.findall(r"camera live look source surface=(\d+) dataspace=(\d+) admission=(\w+)",logs)
        return rows[-1] if rows and rows[-1][2]==want else None

    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        self.click({"Camera"},90,lower_action=True)
        self.poll("ordinary shutter",lambda:self.node({"Take Photo"}),90)
        generation=self.generation()
        self.poll("off explicitly shown",lambda:self.find("Original · look off"),35)
        before_box,before=self.frame_sequence("strict-off",OFF)
        self.click({OPTION})
        serial,tag,state=self.poll("real UNKNOWN source denied by default",lambda:self.observed("DENIED"),60)
        assert int(tag)==0, f"this actual camera source isn't UNKNOWN: {tag}"
        self.poll("strict fallback before consent",lambda:self.find(UNAVAILABLE),35)
        assert not self.find(ASSUMED)
        self.screenshot("strict-request-no-consent")
        # The consent is a separate real menu action, not a hidden automatic
        # mode through the ordinary look switch.
        self.click({"Original & composition"},35)
        self.poll("explicit experiment row",lambda:self.node({ASSUME}),35)
        self.screenshot("unknown-source-consent-menu")
        self.click({ASSUME},35)
        self.poll("actual assumed effect label",lambda:self.find(ASSUMED),120)
        real=self.poll("actual unknown admitted only after consent",lambda:self.observed("ASSUMED"),35)
        assert real[0]==serial and real[1]==tag
        active_box,active=self.frame_sequence("assumed-on",ACTIVE_DESC)
        assert generation==self.generation()
        logs=self.shell("logcat","-d","-v","brief")
        assert re.search(r"camera live look render-node active=true surface="+serial+r" range=SDR admission=ASSUMED",logs)
        self.results.append({"case":"explicit-real-unknown-SDR-consent","sourceSerial":serial,
            "reportedDataSpace":int(tag),"generation":generation,"status":"ASSUMED_ACTIVE"})
        self.save_results()
        a=self.capture("assumed-look-real-raw","DNG")
        self.poll("ordinary shutter ready again",lambda:self.node({"Take Photo"}),120)
        self.click({OPTION})
        self.poll("off after actual chip tap",lambda:self.find("Original · look off"),35)
        after_box,after=self.frame_sequence("assumed-off",OFF)
        assert generation==self.generation()
        assert before_box==active_box==after_box, "finder geometry changed"
        baseline=self.hist_distance(before,after)
        delta1=self.hist_distance(before,active)
        delta2=self.hist_distance(active,after)
        self.results.append({"case":"actual-ABA-source-assumption","baseline":baseline,
            "offToOn":delta1,"onToOff":delta2,"sameGeneration":True,"actualRaw":a["verifiedBoundOriginal"]})
        self.save_results()
        assert min(delta1,delta2)>max(.015,baseline*1.25),"no actual effect above source motion"
        # Turning off revokes consent: the ordinary request must again be
        # denied, even though a matching cube is cached and the surface is
        # unchanged. No second shutter required.
        self.click({OPTION})
        self.poll("no remembered consent",lambda:self.find(UNAVAILABLE),35)
        assert self.poll("same actual source denied again",lambda:self.observed("DENIED"),35)[0]==serial
        assert not self.find(ASSUMED)
        self.screenshot("renewed-request-needs-new-consent")
        self.click({OPTION})
        self.poll("final off",lambda:self.find("Original · look off"),35)
        assert generation==self.generation()
        self.results.append({"case":"same-surface-off-revokes-consent","sameGeneration":True,"newExplicitConsentRequired":True})
        self.save_results()


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial",default="emulator-5554")
    p.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    proof=UnknownProof(args.serial,args.out)
    try:proof.run()
    finally:
        proof.save_results()
        proof.out.joinpath("logcat.txt").write_bytes(proof.adb("logcat","-d","-v","threadtime",check=False,timeout=30))
        try:proof.screenshot("final-state")
        except Exception:pass


if __name__=="__main__":main()
