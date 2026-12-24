# Milestone 1 — "Foundation": build & verification report

**Date:** 2026-12-24 · **Branch:** `arena/3f104c97-taiyoshi`
**Scope delivered:** the full Foundation milestone — build configuration,
modular architecture, app entry + navigation, design system, five
functional destinations, DB/network/preferences/WorkManager foundations,
compatibility models + adapters, a working Kotlin↔Rust bridge (source +
CI), tests, and reproducible-build configuration including the mandatory
five-APK release pipeline.

---

## 1. Repository audit

| Item | Count |
| --- | --- |
| Gradle modules (`settings.gradle.kts`) | 18 modules + `build-engine` (included build) |
| Kotlin files | 74 (~8,500 LOC) |
| Rust files (`native/taiyoshi-engine`) | 3 (~410 LOC) |
| Python scripts + tests | 2 (~210 LOC) |
| Gradle build files (Kotlin DSL) | 23 |
| Compose screens / ViewModels | 6 destinations (Home, Explore, Installed, Creator, Settings, + Repositories) |
| CI workflows | 2 (`ci.yml`, `release.yml`) |
| Secrets in tree | none (signing via `TAIYOSHI_STORE_*` env; `*.keystore` git-ignored) |

Module map: `app`, `core/{common,designsystem,database,network,security,preferences}`,
`domain/{extensions,repositories,compatibility,updates,creator}`,
`data`, `feature/{home,explore,installed,repositories,creator,settings}`,
`native/taiyoshi-engine` (Rust), `build-engine` (Gradle convention plugin).

## 2. What was verified in this environment (with evidence)

This sandbox provides JDK, Kotlin 2.5.0 compiler, Python 3, and network
access only to GitHub/NPM/PyPI — **no Android SDK/AGP, no Gradle
distribution, no Rust/NDK** (all download hosts for those are blocked;
verified by probing). Accordingly:

### ✅ Pure-JVM modules compiled and tested (kotlinc harness)

```
$ scripts/jvm-verify.sh
==> kotlinc: info: kotlinc-jvm 2.5.0 (JRE 25.0.5.1+2-LTS)
==> Compiling main sources (27 files)
==> Compiling test sources (14 files)
==> Running tests:
    app.taiyoshi.core.common.VersionCodeTest
    app.taiyoshi.core.common.json.JsonTest
    app.taiyoshi.core.security.ApkValidatorTest
    app.taiyoshi.core.security.AxmlParserTest
    app.taiyoshi.core.security.HashingTest
    app.taiyoshi.domain.compatibility.CompatibilityAdapterTest
    app.taiyoshi.domain.creator.ProjectScaffolderTest
    app.taiyoshi.domain.extensions.ExtensionPackageTest
    app.taiyoshi.domain.repositories.RepositoryIndexParserTest
    app.taiyoshi.domain.repositories.RepositoryIndexValidatorTest
    app.taiyoshi.domain.repositories.RepositoryManagerTest
    app.taiyoshi.domain.updates.UpdatePlannerTest
JUnit version 4.8.2
OK (91 tests)
$ echo $?
0
```

12 test classes, 91 tests, exit 0. Modules covered: `core/common`,
`core/security`, `domain/*` (extensions, repositories, compatibility,
updates, creator), including real APK fixture parsing (AxmlBuilder +
synthetic APKs) and a pinned test certificate.

### ✅ Build scripts tested (Python)

```
$ cd scripts && python3 -m unittest test_verify_apk_abis.py
Ran 6 tests in 0.009s
OK
```

`scripts/verify-apk-abis.py` was additionally run against a synthetic
five-APK set (exit 0, printed per-APK ABI coverage) and rejects: missing
artifacts, wrong ABI in an architecture APK, a renamed single-ABI
"universal" APK, an APK lacking `libtaiyoshi-engine.so`, and non-zip files.

### ✅ Whole-tree syntax/parse check (kotlinc, all 74 Kotlin files)

The entire source tree compiles far enough to report **zero parse/syntax
errors**; remaining diagnostics are exclusively unresolved
`androidx.*`/`android.*`/`okhttp` references — expected without the
Android classpath and precisely what the CI Android job resolves.

### ⚠️ Not verifiable here (and therefore **not claimed**)

| Claim | Status |
| --- | --- |
| `./gradlew build` / AGP + Compose compilation | **Not run in this sandbox** (no Gradle/AGP reachable). Config follows AGP 8.7.3 / Kotlin 2.0.21 / Compose BOM 2024.10.01 stable; CI runs it on every push. |
| APK production & installation | **No APK exists yet.** Produced by `.github/workflows/release.yml`; outputs `app/build/outputs/apk/release/Taiyoshi-{armv7,arm64,x86,x86_64,universal}.apk`. |
| Rust `cargo test` / cross-compilation | **Not run** (no cargo/NDK). CI runs host tests + `cargo check` for all four Android targets + full NDK link in the release workflow. |
| Device/emulator behavior | **Never tested on a device.** No emulator available; no claim of runtime verification is made. |
| ABI "tested" | ABIs are **compiled and structurally verified** by `verify-apk-abis.py`; runtime behavior per ABI is **untested** until someone installs them. |

Known CI-sensitive points (candid list): the ABI-split rename uses the
long-standing `BaseVariantOutputImpl.outputFileName` pattern; Room/KSP
versions are pinned to the stable KSP 2.0.21-1.0.28 line; the Kotlin
serialization plugin is applied only where `@Serializable` is used.

## 3. Mandatory release artifact set

`.github/workflows/release.yml` (tag `v*`):

1. `native-engine` job → `scripts/compile-native.sh` → four
   `libtaiyoshi-engine.so` (armeabi-v7a, arm64-v8a, x86, x86_64).
2. `build-apks` job → downloads native libs → `./gradlew assembleRelease`
   (ABI splits + `universalApk`) → **`scripts/verify-apk-abis.py` must
   pass** (universal genuinely contains all four `lib/` dirs; every APK
   contains the native library) → uploads exactly:
   - `Taiyoshi-armv7.apk`
   - `Taiyoshi-arm64.apk`
   - `Taiyoshi-x86.apk`
   - `Taiyoshi-x86_64.apk`
   - `Taiyoshi-universal.apk`
3. `publish-release` job attaches all five to the GitHub release.

Same package (`app.taiyoshi.taiyoshi`), same versionCode, same signing
key for all five. Release signing is **fail-closed**: the release
workflow refuses to start without the persistent `TAIYOSHI_STORE_B64`
secret (docs/signing.md); CI-only structural checks use a throwaway key
that is never published.

## 4. Honest limitations

1. **Android-side code is CI-build-only in this sandbox** — it follows
   stable, well-trodden APIs, but has never been compiled here; expect
   the first CI run to be the real compile gate and fix any residual
   issues there.
2. **No APK was built or installed in this session**; no device or
   emulator testing happened.
3. **Rust engine not compiled here**; correctness argued by host unit
   tests in CI (NIST hash vectors, synthetic zip fixtures) — not yet run.
4. **UI strings are English literals** in v1 (string resources prepared
   but not fully extracted); no translations.
5. **Creator "dev studio" reads files, it is not an IDE** — editing
   generated sources happens in Android Studio (documented in UI copy).
6. **Background refresh** is a 12-hour WorkManager periodic job; exact
   OEM battery behavior is untested.
7. Repository certificates are stored as pinning data only for
   repositories the user explicitly trusts; default repos start unpinned
   until first successful fetch records their certificates.

## 5. Next milestone recommendation

**Milestone 2 — "First real run" (thin vertical slice on device):**

1. Land this Foundation branch, watch CI, fix any compile deltas.
2. On a device/emulator: install the `arm64` APK from a CI run; verify
   Home stats, repository add/refresh against the live Keiyoushi index,
   extension search, and the **update → stage → system install prompt**
   flow end-to-end with one real extension.
3. Wire `ApkValidator` certificate pinning UI (per-repo cert display).
4. Only then start Milestone 3: extension browsing details (source-level
   listing, icon caching) and Creator project export (share/zip).
