# Session Memory — Taiyoshi (branch arena/3f104c97-taiyoshi)

# Current State
**MILESTONE 3 (Production-Quality Extension Updater) COMPLETE** as of 2026-12-24:
branch tip (with report) `…`, local `scripts/jvm-verify.sh` → **OK (178 tests)**, GitHub Actions
run **51611973929 (e6338c2) = success** (6/6 jobs incl. Android build + five-APK ABI verification);
run **51610758802 (1833421)** also green. Deliverables: `docs/extension-updater-report.md`
(features/arch/security/tests/CI/APKs/device-status/limitations) + `docs/compatibility.md` (M2).
M3 stack: domain `DownloadQueue` (dedup, per-package lock, concurrency default 2 live 1–4, bounded
backoff 1s→60s/5 attempts, pause/resume/cancel, process-restart requeue), `ValidationGate` five
distinct properties (AUTO strict / MANUAL confirm; cert change + unknown compat never auto),
`UpdateHistory` audit port, `DiskSpaceGuard`; `HttpTransport.downloadTo(resume)` + `ResumePlan`
(206 append / 200 truncate / 416 reset); Room **v3** (`download_queue`, `update_history`,
additive migration); data `ApkDownloadEngine`/`DownloadCoordinator` (wifi-only for auto starts,
throttled progress), `PackageInstallCoordinator` (PackageInstaller sessions, observed results,
PENDING_USER_ACTION), `UpdatePipeline` (validate→gate→install→history); app `UpdateCheckWorker`
+ `WorkManagerUpdateCheckScheduler` (6/12/24h, notify + optional auto-download, NEVER auto-install);
settings: auto-checks/frequency/notifications(+POST_NOTIFICATIONS runtime request)/auto-download/
wifi-only/concurrency; new `feature/updates` Update Center (Available/Queue/History tabs, Update all,
speed/progress, confirmation dialogs only when gate requires); Installed Update=enqueue only,
install in Update Center; Home quick action + notification deep-link entry points; `Routes.UPDATE_CENTER`.
**Device verification: NONE available** — no emulator/hardware claims anywhere (report §7).
Follow-ups: on-device install-session pass before release; v2/v3-only signer continuity still
platform-`PackageInfo`-based (NONE_KNOWN never guessed).

---
# Previous (Milestone 2) state
**MILESTONE 2 (Extension Provider + Compatibility Engine) COMPLETE** as of 2026-12-24:
branch tip `3366e7f`, `scripts/jvm-verify.sh` → `OK (133 tests)`, GitHub Actions run
**51596578597 = success** (all 6 jobs: JVM, Android build incl. Gradle unit tests +
`assembleDebug` + five-APK ABI verification, Rust host+target checks, JNI round-trip,
build-script tests, release structure check). Four repository formats parser-validated
against real fixtures (Keiyoushi index.json/index.pb 1743 exts, Suwayomi, yuzono) in
`domain/repositories/src/test/resources/repository/` (see SOURCES.md); evidence-based
compat engine (5 verdicts + confidence + cited lib bands Mihon 1.6 / Komikku+SY 1.4,1.6;
unverified forks never return COMPATIBLE); targeted `<queries>` only — QUERY_ALL_PACKAGES
removed; Room schema v2 additive migration (no destructive fallback); probe-before-add +
cancellable syncs in Repositories; Explore catalog via CatalogQuery (cross-repo dedup,
sorts, details dialog, verdict chips); manual reader selection (ReaderSelection port,
DataStore-backed). Deliverables: `docs/compatibility.md` (evidence matrix) +
`docs/extension-provider-report.md` (completion report with honest limitations).
Remaining follow-ups (documented, not blocking): fetch J2K/AZ/original-Tachiyomi loader
sources when GitHub rate limit allows to verify their lib bands; on-device validation.

---
# Previous (Foundation) state
**MILESTONE "FOUNDATION" COMPLETE and committed as `d154a64`** (working tree clean, 133 files).
Everything is written: 18 Gradle modules + build-engine included build, app entry/DI/navigation,
6 Compose destinations (Home, Explore, Installed, Repositories, Creator, Settings), core
{common,designsystem,database,network,security,preferences}, all 5 domain modules, data layer
(Room store, OkHttp fetch/install, discovery, project storage), Rust engine crate, compile-native.sh,
verify-apk-abis.py, CI + release workflows (5 APKs), README, docs/{architecture,compatibility,security,milestone-1}.md.

**Verified in-sandbox (verbatim):**
- `scripts/jvm-verify.sh` → `OK (91 tests)`, exit 0 (12 classes; rerun after all edits).
- `cd scripts && python3 -m unittest test_verify_apk_abis.py` → `Ran 6 tests … OK`; script also
  exits 0 on a synthetic good 5-APK set.
- Whole-tree kotlinc parse check: 0 syntax errors; remaining diagnostics only unresolved
  androidx/android/okhttp refs (expected — no Android classpath in sandbox).

**Not verified (stated honestly in docs/milestone-1.md):** no Gradle/AGP build, no APK, no
cargo/NDK run, no device/emulator. CI is the compile gate.

# Task
Build Taiyoshi: production-minded standalone Android app (Kotlin + Compose + M3 + Gradle KDSL)
managing the Tachiyomi/fork extension ecosystem — Extension Updater, Provider, Source Manager,
Creator, Compatibility Engine, Security Engine; selective Rust (JNI) only for zip inspection,
bulk parsing, hashing. Milestone Foundation: build config, modular architecture, app entry +
navigation, design system, five functional destinations, DB/network/prefs/WorkManager foundations,
compatibility models + adapters, working Kotlin↔Rust bridge, tests, reproducible build.
Mandatory: five APKs per release — Taiyoshi-{armv7,arm64,x86,x86_64,universal}.apk (universal
genuinely all four ABIs) via ABI splits + Rust cross-compile ×4, CI publishing all five, debug/
release separation, never claim untested ABIs/devices. Final deliverable: repository audit, honest
build/test report, APK locations, limitations, next-milestone recommendation.

# User Constraints & Corrections
- Develop the actual application, not plans/docs alone; preserve existing files; understand before overwriting.
- Rust only where it genuinely wins; independent of Android/UI; bridge must compile & be callable in a capable env.
- Never claim a feature works unless implemented and verified; never claim device testing; never label an ABI tested if only compiled; report untested behavior honestly.
- Extension APKs/repos untrusted: no install outside Android flow, no unexpected identity, no silent cert change, no executing downloaded code, never destroy last-good before verified replacement, never report download as installation.
- Stable dependency versions, no deprecated APIs, no fake success states, no suppressed build errors, secrets out of VCS, meaningful tests.
- If blocked: investigate and propose concrete solutions, don't silently skip.

# Workspace
- /home/user/Taiyoshi — repo, branch arena/3f104c97-taiyoshi, commit d154a64 (parent dfa5c32).
  Key paths: settings.gradle.kts (18 modules + includeBuild build-engine), gradle/libs.versions.toml
  (AGP 8.7.3, Kotlin 2.0.21, KSP 2.0.21-1.0.28, compose BOM 2024.10.00, room 2.6.1, work 2.9.1,
  okhttp 4.12.0, serialization 1.7.3, coroutines 1.9.0), gradle/wrapper (gradle-8.9-bin, real jar),
  scripts/{jvm-verify.sh, compile-native.sh, verify-apk-abis.py, test_verify_apk_abis.py},
  .github/workflows/{ci.yml, release.yml}, native/taiyoshi-engine/{Cargo.toml, src/{lib,hash,archive}.rs},
  build-engine/src/main/kotlin/app/taiyoshi/build/NativeEnginePlugin.kt,
  docs/milestone-1.md (final report), README.md.
- /home/user/toolenv — venv (jdk4py Temurin 25, cryptography).
- /home/user/toolchain — kotlinc 2.5.0 dist (lib/kotlinx-coroutines-core-jvm.jar, kotlinx-serialization-{json,core}.jar),
  junit-4.8.2.jar.

# Actions Taken
(see git log d154a64; all files committed). Highlights: full JVM foundation + 91 tests green;
Android side (database/preferences/network/data/domain-ports/app/features home/explore/installed/
repositories/creator/settings) written; adaptive icon PNGs; Rust crate + JNI; Gradle plugin; scripts;
CI/release workflows; docs; README; fixed Security(url=)→subject, swapped VisualBuilder→DesignServices
icon, gradle-wrapper.properties→8.9, ci.yml JUNIT_JAR export.

# Key Results
- Green verbatim: `export JAVA_HOME=/home/user/toolenv/lib/python3.11/site-packages/jdk4py/java-runtime; export KOTLINC=/home/user/toolchain/kotlinc-dist/package/bin/kotlinc; export JUNIT_JAR=/home/user/toolchain/junit-4.8.2.jar; scripts/jvm-verify.sh` → `OK (91 tests)` exit 0.
- Python: `cd scripts && python3 -m unittest test_verify_apk_abis.py` → OK (6 tests).
- Whole-tree smoke: `kotlinc -nowarn -jvm-target 17 -cp coroutines:json:core @all-kt.txt` → 0 syntax errors.
- Inventory: 74 Kotlin files (~8.5k LOC), 3 Rust (~410), 23 gradle.kts, 20 includes, 2 workflows.
- Gradle decisions: manual AppContainer DI; feature factories take domain ports; Room KSP;
  ABI splits rename via applicationVariants→BaseVariantOutputImpl (CI-sensitive, noted in report);
  release signing TAIYOSHI_STORE_* env, ephemeral CI fallback with warning.
- JNI names: Java_app_taiyoshi_core_security_NativeEngine_{nativeVersion,nativeSha256File,nativeInspectArchive};
  lib name taiyoshi-engine → compile-native.sh renames libtaiyoshi_engine.so → libtaiyoshi-engine.so.
- jvm-verify harness env overrides JAVA_HOME/KOTLINC/JUNIT_JAR (colon classpath supported); CI sets
  JUNIT_JAR to merged junit+hamcrest via export (fixed in ci.yml).
- CI-sensitive known points (documented): BaseVariantOutputImpl rename, KSP pin, serialization plugin
  only in core/network, Material icons chosen from classic set (DesignServices/Build/Code/Explore/
  Refresh/Add/Search/CloudSync/SystemUpdateAlt/Extension/ArrowBack-AutoMirrored).
- APK outputs: app/build/outputs/apk/release/Taiyoshi-{armv7,arm64,x86,x86_64,universal}.apk;
  native libs build/native-libs/<abi>/libtaiyoshi-engine.so.
- Final report lives at docs/milestone-1.md (audit table, verbatim evidence, limitations, next milestone:
  "First real run" — CI green → device install arm64 → live repo refresh → real update/install prompt).

# External Sources
- deepwiki keiyoushi/extensions: index.min.json schema (name,pkg,apk,lang,code,version,nsfw,sources[id,name,lang,baseUrl]); apk/ + icon/ paths; 1.4.x = API level. Drives parser/validator.
- github api contents + raw wrapper fetches; .svn/text-base JAR blobs; npm kotlin-compiler 2.5.0 bootstrap.

# Errors & Dead Ends
- PEP668/apt/GitHub-releases/Maven/Google-Maven blocked → no Gradle/AGP/cargo in sandbox (do not retry).
- Git LFS traps; jdk4py lacks javac/jarsigner; coroutines npm JS-only.
- Kotlin compile fixes en route: Result in worker is androidx nested (artifact), @Serializable needs core jar,
  named-arg Security(url=)→subject (real bug, fixed), suspend-in-lambda errors were missing-cp artifacts.
- Do not re-run smoke expecting zero errors — remaining 2k errors are all unresolved androidx/android/okhttp refs by design.

# Audit CI evidence (branch arena/3f104c97-taiyoshi)
- Run chain: 51556026251 → 51558290269 → 51558833298 → 51559375981 → 51559919921 → 51560704477 →
  51561345123 → 51562248653 → 51562973536 → 51563643644 → 51564488586 → 51565373052 → 51566569847 →
  51567492122 → 51568324342 → 51569312686 → 51570159613 → 51570979046 → 51572229278 → **51573239975 (6/6 GREEN)**.
- Green run 51573239975 steps: android-build = native engine 4 ABIs → verify JNI symbols → Gradle unit
  tests → build debug APKs (ABI splits) → verify five debug APKs + ABI coverage; structural-release-check =
  throwaway key → assembleRelease five APKs → verify artifacts + ABI coverage → inspect package identity →
  same-cert signature check ×5 → upload structural-apks-NOT-for-release; plus JVM 107 tests, cargo 4 targets,
  host JNI round-trip, build-scripts tests.
- CI diagnosis recipe: `gh run watch <id>` (renders annotations), else check-runs annotations API; ci-run.sh
  emits compact `e:`-line + FAILURE-block diagnosis (Gradle runs `-q --console=plain`).
- Compile fixes en route (all real): M3 `inverseSurface`/`inverseOnSurface` (verified vs androidx
  ColorScheme.kt), designsystem androidx.core dep, CachedSourceEntity @PrimaryKey, domain/repositories
  coroutines dep, HttpTransport Job.invokeOnCompletion (invokeOnCancellation is CancellableContinuation-only),
  ExploreViewModel rewrite (combine ≤5 flows + stateIn), UserPreferences setters as block bodies (expression
  bodies leaked datastore Preferences type), app room-runtime dep, jniLibs srcDir → repo-root
  build/native-libs (compile-native.sh output), Gradle cache in CI + structural `needs: android-build`
  (parallel cold starts hit Maven Central HTTP 429).

# Next Steps (for continuation)
1. Dispatch release.yml WITHOUT secrets via gh → capture preflight hard-fail evidence (signing policy).
2. Collect five-APK inspection evidence from green run artifacts (names/ABIs/signatures documented).
3. Finalize §6 architecture checklist + write evidence-based audit report; recommend next milestone
   (real repository provider + compatibility implementation) only after audit passes.
4. Do not claim device/emulator results — none exist; ABI coverage proven by APK content inspection only.
