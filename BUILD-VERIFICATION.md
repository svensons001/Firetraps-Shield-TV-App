# Local build verification

- Source commit built: `8abfeaa` (`Pin Android build tools for SDK 35`)
- Result: `BUILD SUCCESSFUL`
- Command: `./gradlew assembleDebug --no-daemon --offline`
- Toolchain: Android SDK 35 container, Gradle 8.11.1, JDK 21, SDK Platform 35, Build Tools 35.0.0
- APK: `de.firetraps.toolapp`, version `0.1.10` (versionCode 11), debug build
- APK size: 137,588,271 bytes
- APK SHA-256: `7c6d1186f624e32d1e6114936882bda2ffcbeb2959f31080bb0d4b7523fc529f`

The APK is a local verification artifact and is not included in this repository. It is debug-signed and not a release artifact.

The 70 ARM64 QEMU shared libraries used for this local build were already available as ignored local build inputs and were not committed. Fetching/regenerating them through `tools/bundle_qemu.py` was attempted, but the package-index request was blocked by the current network proxy with HTTP 403. Therefore this confirms Java compilation and APK packaging for the source commit above, but not dependency regeneration from a clean checkout in this network environment. The documented build scripts perform that step when the package index is reachable.

No unit or device tests were run. The APK was not installed on a device.
