# Security Policy

## Supported versions

Only builds published on the [Releases](https://github.com/zy839971925-zyy/Argentroom/releases)
page are supported. Workflow artifacts, preflight candidates and local builds are not public releases.

## Reporting a vulnerability

Use GitHub's private reporting: **Security → Advisories → Report a vulnerability** on this
repository. That keeps the report private until a fix ships.

Please do not open a public issue for a vulnerability.

Include what you have: affected version and `versionCode`, device and Android version, the steps
that reproduce it, and what an attacker gains. A crash is not automatically a vulnerability — say
what the security impact is.

Expect an acknowledgement within a week. This is a single-maintainer project, so please allow
reasonable time before disclosing publicly.

## Scope

This is an offline photo editor. It requests no network permission, so there is no server side and
no account to compromise. Realistic reports concern:

- **Malformed input files.** RAW, DNG, JPEG, PNG, TIFF and preset JSON all cross a trust boundary
  into native code. Memory-safety bugs in the decoders are in scope; LibRaw is vendored and patched,
  and the patches are listed in [`docs/dependencies/LIBRAW.md`](docs/dependencies/LIBRAW.md).
- **Storage and URI handling.** The app takes persistable URI permissions and writes sidecars. Path
  traversal, writing outside granted trees, or leaking another app's data is in scope. The contract
  is in [the storage contract](docs/MAINTAINERS.md#storage-and-publication).
- **The JNI boundary.** Buffer lifetime, cancellation, and use-after-free across the native seam are
  in scope. The contract is in [the native boundary contract](docs/MAINTAINERS.md#native-boundary-and-lifetime).
- **Release integrity.** Signing and [official update identity](docs/MAINTAINERS.md#privacy-and-updates).
  Only the manual release path may publish an official build.

Out of scope: rendering that you disagree with aesthetically, performance, and reports produced by
scanners without a demonstrated impact on this app.

## What the project already does

The [manual workflow](.github/workflows/release.yml) separates unsigned checks, protected
signing and publication. A production signer must match the previous public certificate.
Before publication the workflow checks the installed APK against the signed candidate on an
emulator. See [the release checklist](docs/RELEASE_CHECKLIST.md) for owner approvals,
device checks and the exact public assets.
