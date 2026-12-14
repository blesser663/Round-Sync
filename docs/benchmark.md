# Performance harness

The `:benchmark` module is a standalone Macrobenchmark test APK targeting
`de.felixnuesse.extract` (both `oss` and `rs` flavors). The app ships a baseline profile
from `app/src/main/baseline-prof.txt` and the `benchmark` build type is signed with the
debug key so it can be installed on test devices without release signing material.

Build the harness and both flavors of the benchmark target:

```shell
./gradlew :app:assembleOssBenchmark :app:assembleRsBenchmark \
  :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark -x :rclone:buildAll
```

Run the startup and scrolling benchmarks on a connected device or emulator (requires
hardware virtualization and the real rclone native binaries built by `:rclone:buildAll`):

```shell
./gradlew :benchmark:connectedOssBenchmarkAndroidTest
```

The JVM CI job only compiles the harness and packages the OSS benchmark target because
the hosted runner has no KVM. Measurement results must be recorded from a KVM-enabled
runner or physical device; never treat unexecuted instrumentation as measured data.
