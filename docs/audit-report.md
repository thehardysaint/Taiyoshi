# Taiyoshi Foundation Audit Report

Branch: `arena/3f104c97-taiyoshi` (base `dfa5c32`). Date: 2026-12-24.
All claims below cite verifiable evidence: local tool output or a specific GitHub Actions run on
`thehardysaint/Taiyoshi`. No device/emulator exists in this environment; nothing here claims device testing.

---

## 1. Executive summary

| Audit item | Status | Evidence |
|---|---|---|
| (1) JSON parser audit + replacement evaluation | **PASS** | `scripts/jvm-verify.sh` → `OK (107 tests)`; 16 JSON regressions; `docs/json-parser-evaluation.md` |
| (2) Release signing policy (fail-closed) | **PASS** | Release run `51574706941` fails at preflight without secrets; all publish jobs skipped |
| (3) Real Gradle Android build | **PASS** | Run **`51573239975`** — all 6 jobs green incl. `:app:compileDebugKotlin`, unit tests, five debug APKs |
| (4) Rust cross-compilation ×4 ABIs + JNI match | **PASS** | Same run: `cargo check/test` on 4 Android targets, NDK `.so` ×4, `verify-native-symbols.sh`, host round-trip |
| (5) Five-APK generation + inspection | **PASS** | `verify-apk-abis.py` green on debug (android-build) and release (structural) sets in run `51573239975` |
| (6) Architecture corrections (§6) | **PASS** | Grep + compile evidence in §6 below |
| (7) This report | DONE | — |

---

## 2. Bugs found and fixed

### 2.1 JSON parser (`core/common/.../json/Json.kt`) — 7 hardening fixes, each regression-tested
1. **Invalid UTF-8 silently accepted** → strict UTF-8 decoding (`CodingErrorAction.REPORT`), byte-level tests.
2. **Duplicate keys silently last-wins** → rejected (`\u0061` vs `a` same-key test included).
3. **Unpaired surrogates accepted** → rejected (`\uD800` alone, `\uD800\uDBFF`).
4. **String size unbounded** → `MAX_STRING_LENGTH = 1_000_000` (keys too).
5. **Node explosion / OOM** → `MAX_NODES = 1_000_000` + OOM caught → parse failure, not crash.
6. **Depth unbounded** → limit 64 (rejects at 65), non-recursive descent.
7. **Lenient numbers/literals/escapes/controls/BOM/trailing garbage** → all strictly rejected.

Parser replacement evaluated on evidence, not inertia: `docs/json-parser-evaluation.md` records the
kotlinx-serialisation evaluation harness (real kotlinx 1.6.3 runtime + plugin, six cases incl. duplicate
keys, depth, 10 MB string, unpaired surrogate). Decision: keep the hardened parser for the
core→Android-only dependency graph; revisit at the first cross-platform need. **Custom parsing was not
preserved merely for existing.**

### 2.2 CI/build fixes (each found by a real CI failure, chain of 20 runs)
Workflow: `51556026251` → … → **`51573239975` (6/6 green)**. Highlights:

| Run | Failure → fix |
|---|---|
| `51560704477` | `build-engine` KDoc `/*` nested comment → reworded |
| `51561345123`/`51562248653` | kotlin-dsl `Action` factory quirks → receiver-style `Action { … }` bodies |
| `51562973536` | AGP 8 `FilterData.filterIdentifier` removed → derive ABI from default output file names |
| `51563643644` | annotation truncation hid the real error → `ci-run.sh` compact diagnosis + Gradle `-q --console=plain` |
| `51564488586` | **Theme.kt**: wrong M3 params (`surfaceInverse`→`inverseSurface`, `onSurfaceInverse`→`inverseOnSurface`, verified against androidx `ColorScheme.kt`); missing `androidx.core` in designsystem |
| `51567492122` | `CachedSourceEntity` missing `@PrimaryKey` (Room KSP); `domain:repositories` missing coroutines dep |
| `51568324342` | `HttpTransport` used `invokeOnCancellation` on `CoroutineContext` → `Job.invokeOnCompletion` |
| `51569312686` | `ExploreViewModel` broken `launchCombine` + 6-flow `combine` (overloads cap at 5) → rewrite with grouped `Filters` + `stateIn` |
| `51570159613` | `UserPreferences` expression-bodied setters returned datastore `Preferences` → block bodies (Unit) |
| `51570979046` | `app` lacked `room-runtime` (`RoomDatabase.close` supertype); **jniLibs srcDir pointed at `app/build/native-libs` instead of repo-root `build/native-libs`** → APKs had zero native libs → fixed |
| `51572229278` | android-build GREEN; structural flaked on Maven Central HTTP 429 → `needs: android-build` + Gradle cache |
| `51573239975` | **6/6 GREEN** |

Also fixed en route: jni `JString::to_str` `Result` (`9fe61ee`), `run: "$VAR"` YAML parse (`34b58db`),
`.gitignore` swallowing `build-engine` sources (`407230d`).

---

## 3. Test results

### Local (sandbox)
- `scripts/jvm-verify.sh` → **`OK (107 tests)`**, exit 0 (incl. 16 JSON regressions, domain/data unit tests).
- `scripts/test_verify_apk_abis.py` → **`OK`** (6 tests).
- `bash -n` on all `scripts/*.sh` → clean. Both workflows PyYAML-parse clean (and GitHub accepted them on every push).

### CI run `51573239975` (all jobs green)
| Job | Result |
|---|---|
| Build scripts tests | success |
| JVM module tests (kotlinc harness) | success — 107 tests |
| Rust engine (host tests + Android target checks) | success |
| Kotlin↔Rust JNI bridge (host round-trip) | success |
| Android build (native engine + unit tests + debug APKs) | success |
| Release pipeline structure check (NOT published) | success |

---

## 4. Actual Gradle Android results (item 3)

Run **`51573239975`** — `Android build` job steps, all `success`:
`Check preinstalled Android toolchain` → `Build native engine (4 ABIs)` → `Verify JNI symbols in all ABIs`
→ **`Gradle unit tests`** → **`Build debug APKs (ABI splits)`** → **`Verify debug APK set + ABI coverage`**.

This is a real AGP build: `compileDebugKotlin`/`compileReleaseKotlin` for all 18 modules, Room KSP codegen,
resource/manifest merging, dexing, ABI splits, `testDebugUnitTest`, plus `assembleRelease` in the structural
job. Compose, Room, WorkManager, and manifest all compile and package (they are wired into `:app`).
JNI loading is proven callable by the host round-trip test and by packaging `.so` files (below) — **not** by
a device run.

---

## 5. Actual Rust results per ABI (item 4)

In the same green run (and every run since `51558833298`):
- `cargo check` + `cargo test` for `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`,
  `i686-linux-android` — success (rust job).
- `scripts/compile-native.sh` cross-compiled `libtaiyoshi-engine.so` with NDK r27 for
  **armeabi-v7a, arm64-v8a, x86, x86_64** — success (both android jobs).
- `scripts/verify-native-symbols.sh` — exported `Java_app_taiyoshi_core_security_NativeEngine_*` symbols match
  `core/security/NativeEngine.kt` method set for **all four** ABIs — success.
- Host Kotlin↔Rust JNI round-trip (`host-jni-test.sh`) — success (same `.so` source, host triple).

Status honesty: ABIs are **compiled and symbol-verified, and packaged into APKs**; none have run on a device.

## 6. Five-APK generation + inspection (item 5)

Both artifact sets verified by `scripts/verify-apk-abis.py` in run `51573239975`:
- **Debug set** (`android-build`): `Taiyoshi-{armv7,arm64,x86,x86_64,universal}.apk` — each split contains
  exactly its ABI's `libtaiyoshi-engine.so`; **universal contains all four** — `Verify debug APK set + ABI
  coverage` success.
- **Release set** (`structural-release-check`): same five names via `assembleRelease` + rename task; steps
  `Verify the five artifacts + ABI coverage`, `Inspect package identity and ABI metadata` (package
  `app.taiyoshi.taiyoshi`, versionCode/versionName), and `Verify signatures (all five, same certificate)`
  all success. Artifacts uploaded only as `structural-apks-NOT-for-release` (7-day retention, never published).

## 7. Signing configuration (item 2)

- **Release path** (`release.yml`, run `51574706941`, dispatched without secrets):
  preflight job `Require persistent signing secret` → **failure** with annotation
  *“TAIYOSHI_STORE_B64 is not configured. Refusing to build or publish a release without the persistent
  signing identity.”* — jobs `Rust engine`, `Build + verify 5 APKs (signed)`, `Publish GitHub release` were
  **skipped**. Fail-closed demonstrated; no ephemeral-signed APK can be published.
- **Release build** (when secrets exist): `umask 077` key materialization (never echoed), `apksigner`
  same-certificate check across all five, `gh release create` only from those artifacts.
- **Debug/structural**: throwaway key with `OU=NOT-A-RELEASE`, artifacts explicitly labeled not-for-release.
- Key management documented in `docs/signing.md` (+ README/security/milestone-1). No keystore password or
  signing material is ever written to logs or source control.

## 8. Architecture corrections (item 6) — evidence

- Extension **installation separated from downloading**: `UpdateInstallCoordinator` (download/verify) vs
  authorized install flow; **zero** `PackageInstaller`/silent-install code (grep).
- **Last-known-good preserved**: `RoomRepositoryStore.replaceRepositoryIndex` transactional swap +
  `lastGoodSyncAt` (`core/database/Entities.kt`); failed syncs never touch cached rows.
- **Compatibility per extension**: `InstalledExtension.profile` (`domain/extensions/Extension.kt:39`) +
  `CompatibilityResolver`.
- **Rust independent of Android/UI**: crate deps are `sha2` + `jni` only; no Android SDK refs.
- **Security checks reusable/testable**: `core/security` pure JVM, three test files, exercised by the
  kotlinc harness.
- **No empty modules**: all 18 includes compile real sources (green build; any NO-SOURCE would be visible).

## 9. Remaining blockers / honest limitations

1. **No device/emulator testing** — CI-only environment. ABI coverage is proven by APK content inspection,
   not execution.
2. **Release publishing requires provisioning** `TAIYOSHI_STORE_B64` per `docs/signing.md` — by design.
3. **Maven Central HTTP 429 flake** observed once (`51572229278`); mitigated by Gradle cache +
   `needs: android-build`. Could theoretically recur.
4. Node 20 deprecation warnings on `actions/checkout@v4` / `setup-python` / `cache` — cosmetic for now.

## 10. Audit verdict + next milestone

**All seven audit items pass** on the evidence above (local gates green; CI run `51573239975` 6/6;
release fail-closed run `51574706941`).

**Recommended next milestone: real repository provider + compatibility implementation** —
i.e., an actual index source behind `RepositoryFetcher` (network fetch → JSON schema validation →
last-known-good commit), and compatibility evaluation wired into the update flow using the per-extension
profiles that already exist.
