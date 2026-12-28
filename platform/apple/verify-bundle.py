#!/usr/bin/env python3
"""Fail on actual built bundle identity, legacy viewport or broken Files exposure."""
import plistlib, pathlib, sys
app=pathlib.Path(sys.argv[1])
with (app/'Info.plist').open('rb') as f: p=plistlib.load(f)
assert p['CFBundleIdentifier']=='com.argentroom.app',p.get('CFBundleIdentifier')
assert p['CFBundleShortVersionString']=='2.0.0'
assert p['CFBundleVersion']=='49'
assert sorted(p['UIDeviceFamily'])==[1,2],p.get('UIDeviceFamily')
assert p.get('UIFileSharingEnabled') is True,'Actual built app has no local Files documents'
assert p.get('LSSupportsOpeningDocumentsInPlace') is True
assert p.get('UILaunchScreen',{}).get('UIColorName')=='LaunchBackground','Missing modern launch screen'
assert len(p.get('UISupportedInterfaceOrientations',[]))>=3
assert len(p.get('UISupportedInterfaceOrientations~ipad',[]))==4
print('Verified actual bundle identity, Files sharing, launch screen and both device families')
