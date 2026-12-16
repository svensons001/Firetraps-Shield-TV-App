# Android ARM64 QEMU packaging

This pipeline obtains the Bionic/ARM64 QEMU package and its dependencies from
the Termux package repository, checks each downloaded `.deb` against the
SHA-256 value in the repository package index, computes the ELF dependency
closure, and emits Android-extractable `lib*.so` files.

Run from the repository root on Linux with Python 3 and network access:

```bash
python3 tools/bundle_qemu.py --stage-only
python3 tools/select_qemu_libs.py app/src/main/jniLibs/arm64-v8a
./gradlew assembleDebug --no-daemon
```

The first command stages downloaded package archives and extraction under
`tools/work/`; generated files are ignored and must not be committed. The final
APK should contain only ARM64 native payload. This is a packaging/build step,
not proof that QEMU executes from an Android app: linker namespace behavior,
QEMU option ROM discovery, API-30 process launch, guest boot and Shield TCG
performance remain separate acceptance gates.

The upstream MIT package lists are moving targets. For a reproducible release,
record the selected package versions, package-index digest, archive hashes,
QEMU version and resulting APK digest alongside the build.
