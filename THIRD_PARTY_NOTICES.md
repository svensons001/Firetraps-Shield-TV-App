# Third-party notices

The MIT license at the repository root applies only to original Firetraps source code. It does not replace the licenses of bundled runtime assets or generated dependencies.

- **Alpine Linux guest assets:** The Alpine minirootfs and packages are obtained from Alpine Linux repositories. Their individual licenses and notices remain applicable.
- **Linux guest kernel:** `app/src/main/assets/alpine/vmlinuz-virt` is derived from Alpine's `linux-virt` package and remains under the Linux kernel license (GPL-2.0-only or GPL-2.0-or-later as indicated by the upstream source/package).
- **Docker Mobile QEMU packaging utilities:** `tools/bundle_qemu.py` and `tools/select_qemu_libs.py` are adapted from Docker Mobile contributors' MIT-licensed work. The applicable notice is included in `tools/LICENSE.docker-mobile`.
- **Gradle wrapper:** The wrapper launcher is distributed under the Gradle project's Apache License 2.0.
- **QEMU libraries:** Not checked in. The build workflow downloads ARM64 packages from the Termux package repository; upstream QEMU and dependency licenses apply to generated APK contents.

Consult the upstream package metadata and license texts for the exact terms of each redistributed package. No third-party component is relicensed as MIT by this repository.
