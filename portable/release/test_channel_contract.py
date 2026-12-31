from product_checkout import PRODUCT_ROOT
import hashlib
import sys
import tempfile
import unittest
from copy import deepcopy
from pathlib import Path

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'release')))
import channel_contract as c


def release(tag, beta, data):
    name = "Argentroom-" + tag + ".apk"
    return {"id": 10 if beta else 9, "tag_name": tag, "draft": False,
            "prerelease": beta, "html_url": f"{c.WEB}/tag/{tag}",
            "assets": [{"id": 12 if beta else 11, "name": name, "state": "uploaded",
                        "browser_download_url": f"{c.WEB}/download/{tag}/{name}",
                        "size": len(data), "digest": "sha256:" + hashlib.sha256(data).hexdigest()}]}


class TestChannels(unittest.TestCase):
    def test_global_monotonicity(self):
        c.upgrade("v1.4.10", 49, "v1.4.9", 48)
        for tag, code in [("v1.4.8",50),("v1.4.9",50),("v1.4.10",48),
                          ("v1.4.10-beta",49),("v2147483648.1.1",49)]:
            with self.assertRaises(ValueError):
                c.upgrade(tag,code,"v1.4.9",48)

    def test_metadata_only_promotion_requires_same_bytes_ids_and_latest(self):
        stable = release("v1.4.6",False,b"stable")
        beta = release("v1.4.7",True,b"beta")
        with tempfile.TemporaryDirectory() as d:
            apk = Path(d)/"beta.apk"; apk.write_bytes(b"beta")
            prev = Path(d)/"stable.apk"; prev.write_bytes(b"stable")
            sha = hashlib.sha256(b"beta").hexdigest()
            manifest = sha + "  Argentroom-v1.4.7.apk\n"
            before = c.promotion(beta, stable, 46,45,apk,prev,sha,manifest)
            after = deepcopy(beta); after["prerelease"] = False
            c.check_promoted(before, after, deepcopy(after))
            wrong = deepcopy(after); wrong["assets"][0]["id"] += 1
            with self.assertRaises(ValueError): c.check_promoted(before, wrong, after)
            with self.assertRaises(ValueError): c.check_promoted(before, after, stable)
            with self.assertRaises(ValueError): c.promotion(beta, stable, 46,45,apk,prev,sha,"")
            with self.assertRaises(ValueError): c.promotion(beta, stable, 46,45,apk,prev,"0"*64,manifest)
            apk.write_bytes(b"fake")
            with self.assertRaises(ValueError): c.promotion(beta, stable, 46,45,apk,prev,sha,manifest)

    def test_rejects_drafts_foreign_and_any_uncanonical_asset(self):
        beta = release("v1.4.7",True,b"beta")
        for edit in (lambda r: r.update(draft=True),
                     lambda r: r.update(html_url="https://evil.example/tag/v1.4.7"),
                     lambda r: r["assets"].append(deepcopy(r["assets"][0])),
                     lambda r: r["assets"][0].update(digest=None),
                     lambda r: r["assets"][0].update(browser_download_url="https://evil.example/a.apk")):
            bad=deepcopy(beta);edit(bad)
            with self.assertRaises(ValueError): c.identity(bad,True)


if __name__ == "__main__":
    unittest.main()
