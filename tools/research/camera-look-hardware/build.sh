#!/usr/bin/env bash
# Exact current AGSL + native-engine fixture; ephemeral independent test signer.
set -euo pipefail
proof="$1"
out="$2"
buildtools="$ANDROID_HOME/build-tools/36.0.0"
platform="$ANDROID_HOME/platforms/android-36/android.jar"
test -f "$platform"
mkdir -p "$out"/{classes,dex,assets}
cp "$proof"/*.argb "$out/assets/"
python3 - "$out/assets" <<'PY'
import re,struct,textwrap,sys,hashlib
from pathlib import Path
out=Path(sys.argv[1])
source=Path('app/src/main/java/com/argentroom/app/camera/CameraLiveLook.kt').read_text()
shader=re.search(r'private val source="""(.*?)"""\.trimIndent\(\)',source,re.S)
assert shader
code=textwrap.dedent(shader[1]).strip().encode('utf-8')
(out/'production.agsl').write_bytes(code)
image=Path('app/src/main/java/com/argentroom/app/render/ImagePipeline.kt').read_text()
matrix=re.search(r'private val SRGB_TO_PROPHOTO = floatArrayOf\((.*?)\)',image,re.S)
assert matrix
floats=[float(x) for x in re.findall(r'(-?[0-9.]+)f',matrix[1])]
assert len(floats)==9
(out/'matrix.f32').write_bytes(struct.pack('>9f',*floats))
print('actual production AGSL SHA256',hashlib.sha256(code).hexdigest())
PY
javac -source 17 -target 17 -classpath "$platform" -d "$out/classes" tools/research/camera-look-hardware/ProofInstrumentation.java
"$buildtools/d8" --lib "$platform" --min-api 34 --output "$out/dex" $(find "$out/classes" -name '*.class' | sort)
"$buildtools/aapt2" link -I "$platform" -A "$out/assets" --manifest tools/research/camera-look-hardware/AndroidManifest.xml -o "$out/unsigned.apk"
zip -q -j "$out/unsigned.apk" "$out/dex/classes.dex"
"$buildtools/zipalign" -f -p 4 "$out/unsigned.apk" "$out/aligned.apk"
keytool -genkeypair -keystore "$out/only-a-test.jks" -storepass android -keypass android -alias test-key -keyalg RSA -dname "CN=Disposable test probe" -validity 1
"$buildtools/apksigner" sign --ks "$out/only-a-test.jks" --ks-pass pass:android --key-pass pass:android --out "$out/look-proof.apk" "$out/aligned.apk"
"$buildtools/apksigner" verify "$out/look-proof.apk"
sha256sum "$out/look-proof.apk"
