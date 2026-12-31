"""Channel gates are per artifact, with no blanket loosening of the offline distribution."""
from product_checkout import PRODUCT_ROOT
from pathlib import Path
import re
import unittest
from tools.release import check_candidate as c

ROOT=PRODUCT_ROOT
BASE="package: name='com.argentroom.app' versionCode='34' versionName='1.3.10'\nminSdkVersion:'24'\ntargetSdkVersion:'36'\n"
V=c.Version("v1.3.10",34)
def perm(name):
    short=name.rsplit(".",1)[-1]
    maxsdk={"READ_EXTERNAL_STORAGE":32,"WRITE_EXTERNAL_STORAGE":28}.get(short)
    return "uses-permission: name='"+name+"'" + (f" maxSdkVersion='{maxsdk}'" if maxsdk else "")+"\n"
GITHUB=BASE+"".join(perm(n) for n in sorted(c.BASE_PERMISSIONS | c.UPDATE_PERMISSIONS))
TOP='N: android=http://schemas.android.com/apk/res/android (line=1)\n  E: manifest (line=2)\n      E: application (line=3)\n'
def mark(indent=10,value="true",resource=False):
    return (" "*indent+"E: meta-data (line=4)\n"+" "*(indent+2)+
            'A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.argentroom.app.GITHUB_UPDATES" (Raw: "com.argentroom.app.GITHUB_UPDATES")\n'+
            " "*(indent+2)+"A: http://schemas.android.com/apk/res/android:"+("resource(0x01010025)" if resource else "value(0x01010024)")+"="+value+"\n")

class DirectChannel(unittest.TestCase):
    def test_compiled_app_metadata_not_an_activity_or_a_string(self):
        c.check_channel_marker(TOP+mark(),"github")
        c.check_channel_marker(TOP,"offline")
        for wrong in (TOP,TOP+mark()+mark(),TOP+"          E: service (line=5)\n"+mark(14),
                      TOP+mark(value='"true"'),TOP+mark(value="false"),TOP+mark(resource=True,value="@0x7f060000"),
                      TOP+mark(value="true")+'            A: http://schemas.android.com/apk/res/android:resource(0x01010025)=@0x7f001100\n',
                      "invalid dump",TOP+"      E: application (line=3)\n"+mark()):
            with self.subTest(wrong=wrong), self.assertRaises(ValueError):
                c.check_channel_marker(wrong,"github")
        for wrong in (TOP+mark(),TOP+mark(value="false"),TOP+"          E: service (line=5)\n"+mark(14)):
            with self.subTest(wrong=wrong), self.assertRaises(ValueError):
                c.check_channel_marker(wrong,"offline")

    def test_every_grant_must_exist_uncapped_unique_with_no_wider_access(self):
        c.check_badging(GITHUB,V,"github")
        c.check_shipping_permission_inventory(GITHUB)
        for n in c.UPDATE_PERMISSIONS:
            line=perm(n)
            for bad in ("",line+line,line.replace("uses-permission:","uses-permission-sdk-23:"),
                        line.replace("\n"," maxSdkVersion='27'\n")):
                with self.subTest(n=n,bad=bad),self.assertRaises(ValueError):
                    c.check_badging(GITHUB.replace(line,bad),V,"github")
        for n in ("INSTALL_PACKAGES","MANAGE_EXTERNAL_STORAGE","READ_LOGS","READ_MEDIA_VIDEO","CAMERA_PRIVACY_ALLOWLIST"):
            with self.subTest(n=n),self.assertRaises(ValueError):
                c.check_badging(GITHUB+perm("android.permission."+n),V,"github")
        with self.assertRaises(ValueError): c.check_badging(GITHUB.replace("maxSdkVersion='28'", "maxSdkVersion='34'"),V,"github")
        with self.assertRaises(ValueError): c.check_shipping_permission_inventory(GITHUB.replace(perm("android.permission.CAMERA"),""))
        with self.assertRaises(ValueError): c.check_badging(GITHUB,V)
        with self.assertRaises(ValueError): c.check_badging(GITHUB,V,"unexpected")

    def test_legacy_libraries_cannot_add_phone_state_permission(self):
        from xml.etree import ElementTree as ET
        android = "{http://schemas.android.com/apk/res/android}"
        tools = "{http://schemas.android.com/tools}"
        name = "android.permission.READ_PHONE_STATE"
        base = ET.parse(ROOT / "app/src/main/AndroidManifest.xml")
        phone = [node for node in base.findall("uses-permission") if node.get(android + "name") == name]
        self.assertEqual(1, len(phone))
        self.assertEqual("remove", phone[0].get(tools + "node"))
        release = ET.parse(ROOT / "app/src/githubRelease/AndroidManifest.xml")
        self.assertFalse(any(node.get(android + "name") == name for node in release.findall("uses-permission")))
        with self.assertRaises(ValueError):
            c.check_badging(GITHUB + perm(name), V, "github")

    def test_every_release_gradle_and_apk_transfer_step_uses_same_literal_channel(self):
        release=(ROOT/".github/workflows/release.yml").read_text()
        lines=release.splitlines()
        gradle=[line for line in lines if re.search(r"^\s+(?:cmd=\()?\./gradlew ",line)]
        self.assertEqual(6,len(gradle))
        self.assertTrue(all("-Pspk.updateChannel=github" in x for x in gradle))
        scripts=[line for line in lines if "tools/release/check_candidate.py --tag" in line]
        self.assertEqual(5,len(scripts))
        self.assertTrue(all("--update-channel github" in x for x in scripts))
        for stage in ("create","verify"):
            self.assertIn("tools/release/gate_attestation.py "+stage+" --update-channel github",release)
        self.assertEqual(3,release.count("printf 'update_channel=github\\n'"))
        # Pure local/optimized builds should never be opted in by a global default.
        for name in ("gradle.properties",".github/workflows/ci.yml",".github/workflows/build.yml"):
            self.assertNotIn("spk.updateChannel=github",(ROOT/name).read_text(),name)

if __name__=="__main__": unittest.main()
