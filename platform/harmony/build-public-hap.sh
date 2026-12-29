#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Experimental public OpenHarmony compatibility build (API 26 only);
# never declared as an installable HarmonyOS NEXT package.
set -euo pipefail
: "${OHOS_PUBLIC_WORK:?set the verified public toolchain root}"
ROOT="$(cd "$(dirname "$0")" && pwd)"
export OHOS_BASE_SDK_HOME="$OHOS_PUBLIC_WORK/sdk"
export OHOS_SDK_HOME="$OHOS_PUBLIC_WORK/sdk"
export NODE_PATH="$OHOS_PUBLIC_WORK/tools/node_modules"
export PATH="$OHOS_PUBLIC_WORK/tools/node_modules/.bin:$PATH"
export NPM_CONFIG_USERCONFIG="$OHOS_PUBLIC_WORK/tools/.npmrc"
test -d "$OHOS_BASE_SDK_HOME/26.0.0/native"
cd "$ROOT"
PUBLIC_MIN="${ARGENTROOM_PUBLIC_COMPAT_MIN:-26}"
case "$PUBLIC_MIN" in 12|26) ;; *) echo 'Explicit public minimum probe must be 12 or 26' >&2; exit 2;; esac
# Only these three exact source files are transformed to the public SDK's
# documented runtime, then restored even when the compiler fails.
profiles="$(mktemp -d)"
for f in build-profile.json5 entry/build-profile.json5 entry/src/main/module.json5; do
  mkdir -p "$profiles/$(dirname "$f")"; cp "$f" "$profiles/$f"
done
restore_public_profiles() {
  for f in build-profile.json5 entry/build-profile.json5 entry/src/main/module.json5; do
    cp "$profiles/$f" "$ROOT/$f"
  done
  rm -rf "$profiles"
}
trap restore_public_profiles EXIT
python3 configure-public-runtime.py "$PUBLIC_MIN"
# Local N-API declaration package only, not a network dependency.
mkdir -p entry/oh_modules
ln -sfn ../src/main/cpp/types/libentry entry/oh_modules/libentry.so
ln -sfn "$NODE_PATH" node_modules
python3 prepare-assets.py
node --version;java --version
# Discover only a CLI shipped inside the verified installed package.
CLI="$(python3 - "$NODE_PATH/@ohos/hvigor" <<'PY'
import json,pathlib,sys
root=pathlib.Path(sys.argv[1]); d=json.loads((root/"package.json").read_text())
entry=d.get("bin")
if isinstance(entry,dict):
    entry=entry.get("hvigorw") or entry.get("hvigor")
if not entry:
    for p in ["bin/hvigor.js","bin/hvigorw.js","bin/hvigorw"]:
        if (root/p).is_file(): entry=p;break
assert entry,"no vendor Hvigor CLI in package"
p=(root/entry).resolve()
assert p.is_relative_to(root.resolve()) and p.is_file(),p
print(p)
PY
)"
case "$CLI" in
  *.js|*.mjs|*.cjs) cmd=(node "$CLI");;
  *) cmd=(bash "$CLI");;
esac
"${cmd[@]}" --version | tee "$OHOS_PUBLIC_WORK/evidence/hvigor-version.log"
"${cmd[@]}" --mode module -p product=default -p module=entry@default -p buildMode=release assembleHap --no-daemon 2>&1 | tee "$OHOS_PUBLIC_WORK/evidence/hvigor-build.log"
HAP="$(find entry/build/default/outputs -name '*unsigned*.hap' -type f | head -1)"
test -n "$HAP"
# Prove bytecode, ARM64 shared library, real bundled assets, and module name.
python3 - "$HAP" "$PUBLIC_MIN" <<'PY'
import zipfile,pathlib,sys,struct,json,hashlib
p=pathlib.Path(sys.argv[1])
minimum=int(sys.argv[2])
with zipfile.ZipFile(p) as z:
    n=z.namelist()
    assert "ets/modules.abc" in n
    native=[x for x in n if x.endswith(".so")]
    assert native and all("/arm64-v8a/" in x or x.startswith("libs/arm64-v8a/") for x in native),native
    entry=next(x for x in native if x.endswith("/libentry.so"))
    data=z.read(entry);assert data[:5]==b"\x7fELF\x02" and struct.unpack_from("<H",data,18)[0]==183
    assert any(x.endswith("asset-manifest.json") for x in n)
    assert any(x.endswith("catalog.json") for x in n)
    m=json.loads(z.read("module.json"))
    assert m["app"]["bundleName"]=="com.argentroom.app"
    assert m["app"]["versionName"]=="2.0.0" and m["app"]["versionCode"]==49
    assert m["app"]["compileSdkType"]=="OpenHarmony" and m["app"]["apiReleaseType"]=="Beta"
    assert m["app"]["minAPIVersion"]==minimum and m["app"]["targetAPIVersion"]==26, m["app"]
    assert len(m["module"]["deviceTypes"])==2 and set(m["module"]["deviceTypes"])=={"default","tablet"},m["module"]["deviceTypes"]
    print("Actual version 2.0.0/49, public OpenHarmony Beta, minimum",minimum,"target 26, deviceTypes",m["module"]["deviceTypes"])
    print("Module",m.get("app",{}).get("bundleName"),"ARM64 libentry",len(data),"ABC",z.getinfo("ets/modules.abc").file_size)
print("UNSIGNED OpenHarmony compatibility HAP",p.stat().st_size,hashlib.sha256(p.read_bytes()).hexdigest())
PY
if [[ "$PUBLIC_MIN" == 12 ]]; then
  DEST="Argentroom-OpenHarmony-API26-min12-PROBE-UNSIGNED.hap"
else
  DEST="Argentroom-OpenHarmony-API26-UNSIGNED.hap"
fi
cp "$HAP" "$OHOS_PUBLIC_WORK/evidence/$DEST"
