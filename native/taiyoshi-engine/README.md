# taiyoshi-engine

Rust native engine for Taiyoshi.

## Scope

Deliberately narrow (project policy: no native code where Kotlin is
equally good):

| Function | Implementation | Why native |
| --- | --- | --- |
| Streaming SHA-256 of large APKs | `hash::sha256_file` | Hot path on multi-hundred-MB files; benchmarked benefit expected |
| Zip/APK structural inspection | `archive::inspect` | Central-directory walk without allocating per-entry Kotlin objects |
| JSON index parsing, validation, UI, install flow | **Kotlin** | No measurable benefit from Rust — kept in Kotlin |

All entry points are exposed to Kotlin through
`app.taiyoshi.core.security.NativeEngine` and degrade to `null` when the
library is absent; the pure-Kotlin implementations remain the reference
behavior, and unit tests run entirely on the JVM without this crate.

## Building

Cross-compilation for the four Android ABIs is handled by
`scripts/compile-native.sh` (requires the Android NDK and Rust with the
corresponding targets installed):

```bash
export ANDROID_NDK_HOME=/path/to/ndk
rustup target add \
  armv7-linux-androideabi \
  aarch64-linux-android \
  i686-linux-android \
  x86_64-linux-android
scripts/compile-native.sh
```

Outputs land in `build/native-libs/<abi>/libtaiyoshi-engine.so`, which
the `taiyoshi.native-engine` Gradle plugin wires into
`sourceSets.main.jniLibs`.

## Tests

```bash
cd native/taiyoshi-engine && cargo test
```

Host tests cover hashing (NIST vectors) and archive inspection against
synthetic zips; JNI glue is exercised end-to-end by the Android build
(see docs/milestone-1.md).
