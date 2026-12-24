# Taiyoshi

Taiyoshi is a standalone Android application for managing the
Tachiyomi/fork extension ecosystem: discovering extensions, tracking
updates, validating and installing them through the platform's authorized
flow, managing repositories, and building your own extensions.

> Status: **Milestone "Foundation" implemented.** See
> [docs/milestone-1.md](docs/milestone-1.md) for the honest build/test
> report, APK locations, and known limitations.

## Responsibilities

| Area | What Taiyoshi does |
| --- | --- |
| **Extension Updater** | Detects installed extensions, compares versions against repositories, downloads and validates APKs, then hands them to Android's package installer (never a silent/sideloaded install) |
| **Extension Provider** | Discovers and searches extensions from repositories (name, language, NSFW, sources) |
| **Source Manager** | Repository CRUD with URL/index validation, trust decisions, last-known-good preservation on sync failure |
| **Extension Creator** | Visual (no-code) builder plus a developer studio that scaffolds real Gradle extension projects on disk |
| **Compatibility Engine** | Per-extension adapter targets for Tachiyomi, Mihon, Komikku, SY, J2K, AZ, and generic adapters |
| **Security Engine** | APK identity (package/version/cert fingerprint/hash) validation before install, certificate pinning per repository, trust decisions surfaced to the user |

## Architecture

Suggested-by-design modular layout (split along real boundaries):

```
app/                     Application entry, DI container, navigation, WorkManager
core/common              Result/failure taxonomy, JSON, logging, small utils
core/designsystem        Compose theme + shared components
core/database            Room entities/DAO/database + persistence helpers
core/network             HTTP transport + repository metadata
core/security            Hashing, APK validation, certificate pinning, NativeEngine facade
core/preferences         User preferences DataStore
domain/extensions        Pure extension models + APK identity + update planning
domain/repositories      Repository models, ports, refresh manager
domain/compatibility     Adapter profiles (Tachiyomi/Mihon/Komikku/SY/J2K/AZ/generic)
domain/updates           Update candidates/plan/installer port
domain/creator           Creator models, validation, scaffolder, storage port
data/                    Kotlin implementations of the domain ports (Room, OkHttp, FileProvider)
feature/*                Compose screens + ViewModels (home, explore, installed, repositories, creator, settings)
native/taiyoshi-engine   Rust engine: streaming SHA-256 + zip inspection via JNI
build-engine             Gradle convention plugin (taiyoshi.native-engine)
```

Features depend only on domain ports; `app` wires concrete
implementations through a small manual DI container (`di/AppContainer`).

### Rust native engine (selective)

Rust is used **only** where it measurably wins: streaming SHA-256 of large
APKs and binary zip/APK structure inspection. Everything else — JSON
parsing, validation rules, UI, package management — stays in Kotlin.
`core/security/NativeEngine` degrades to the Kotlin implementations when
the library is absent. See [native/taiyoshi-engine/README.md](native/taiyoshi-engine/README.md).

## Release artifacts (mandatory set)

Every release contains exactly these five APKs:

```
Taiyoshi-armv7.apk      # armeabi-v7a only
Taiyoshi-arm64.apk      # arm64-v8a only
Taiyoshi-x86.apk        # x86 only
Taiyoshi-x86_64.apk     # x86_64 only
Taiyoshi-universal.apk  # ALL FOUR ABIs
```

They are produced by ABI splits (`abiFilters` + `universalApk`) in
`app/build.gradle.kts`, signed with the same key, carrying the same
version, and **verified** by `scripts/verify-apk-abis.py` before upload —
the universal APK is checked to genuinely contain all four `lib/`
directories, and every APK must contain `libtaiyoshi-engine.so` for its
ABI(s).

## Building

### Full Android build (CI / local with Android SDK + NDK)

```bash
# prerequisites: JDK 17, Android SDK (platform 35), NDK 26.x,
# Rust with the four Android targets (see native/taiyoshi-engine/README.md)
export ANDROID_NDK_HOME=...
scripts/compile-native.sh          # -> build/native-libs/<abi>/
./gradlew assembleRelease          # -> app/build/outputs/apk/release/
python3 scripts/verify-apk-abis.py app/build/outputs/apk/release/
```

Signing is strict: **debug** uses the temporary platform debug keystore;
**release** requires the persistent identity from `TAIYOSHI_STORE_*`
environment variables — release builds and the release workflow **fail**
when it is missing (no ephemeral key can ever be published). See
[docs/signing.md](docs/signing.md).

- CI (tests + debug build): `.github/workflows/ci.yml`
- Release (native + 5 APKs + verification + GitHub release): `.github/workflows/release.yml`

### JVM-only verification (no Android SDK required)

The pure-JVM modules (common, security, domain, and their tests) run
without Gradle:

```bash
scripts/jvm-verify.sh
# -> OK (91 tests)
```

## Documentation

- [docs/architecture.md](docs/architecture.md) — module map and data flow
- [docs/compatibility.md](docs/compatibility.md) — fork/adapter matrix
- [docs/security.md](docs/security.md) — threat model and hard rules
- [docs/milestone-1.md](docs/milestone-1.md) — Foundation milestone report

## License

Apache-2.0. Taiyoshi is an independent ecosystem manager and is not
affiliated with Tachiyomi, Mihon, or any fork project.
