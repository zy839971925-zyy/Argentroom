# Argentroom v1.4.9 对应 LibRaw 源码更正 / corresponding-source correction

正式 APK、签名、版本、tag 和成像代码**完全不变**。原对应源码 ZIP 漏列已位于正式源码且被 raw_decoder.cpp 直接引用的 dng_illuminant_profile.h、raw_exact_area_rows.h 两个文件。更正包补入这两个原文件，更新 SPDX、清单和接收方 CMake/说明。原始公开文件保留，供历史校验。请使用本目录的更正 ZIP 进行重新链接。

The published APK, signing identity, version, tag and all shipping source are unchanged. The original companion omitted two existing headers needed by the shipped decoder. This corrected LGPL-2.1-only companion adds the exact headers and updates the manifest, SPDX inventory and recipient build instructions. It preserves the original public companion as historical evidence; use the corrected ZIP for relinking.

[更正 ZIP / corrected source ZIP](./Argentroom-v1.4.9-libraw-source-relink-corrected.zip) · [SPDX](./Argentroom-v1.4.9-libraw-corrected.spdx.json) · [SHA-256](./CORRECTED-SHA256SUMS.txt) · [源码清单修正 / reproducibility patch](./v149-relink-completion.patch)

- Exact original Android release source: 89edfddeeca7ec0d8362cb693882141b8ecf4e09.
- Unchanged APK SHA-256: 9f344bbbf561394e07abd4100e83bffd465cf2d71d3e276caa1d2a6ec1be11b8.
- Original companion SHA-256: e02b6dcc919d1089ed8e4fd6446b0365bbd9148b982f739d03a6f1e8a2508425.
- Exact original upstream LibRaw 0.22.2 archive SHA-256: de86b035655accff8d4010f1a221fdf50d353cb7b1422ba26f14a0db92612cfa.
- Actual independent NDK r28c, arm64-v8a/API26 recipient link from the corrected extracted ZIP: 95/95 tasks succeeded, expected JNI symbols and 16 KiB ELF LOAD alignment verified. This locally re-linked library is not an official APK.

## 复现 / reproducibility
From a clean local checkout of the exact release commit, apply the small manifest/build-test patch above. Verify the official LibRaw tar.gz SHA-256, then run:

```sh
python3 -m unittest discover -s tools/compliance/tests -v
python3 tools/compliance/libraw_bundle.py audit-route --repo-root . --require-resolved
python3 tools/compliance/libraw_bundle.py build --repo-root . --archive LibRaw-0.22.2.tar.gz --output Argentroom-v1.4.9-libraw-source-relink-corrected.zip --sbom-output Argentroom-v1.4.9-libraw-corrected.spdx.json
python3 tools/compliance/libraw_bundle.py verify --repo-root . --bundle Argentroom-v1.4.9-libraw-source-relink-corrected.zip --require-resolved
```

Follow RELINKING.md in the corrected ZIP for the recipient-controlled Android build; no official signing material is needed or distributed.
