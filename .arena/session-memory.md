# Session Memory — Taiyoshi (branch arena/3f104c97-taiyoshi)

# Current State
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

# Next Steps (for continuation)
1. If user asks to push/PR: `git push -u origin arena/3f104c97-taiyoshi` (commit d154a64 ready); PR via gh.
2. Monitor CI first run; fix any compile deltas (most likely candidates: BaseVariantOutputImpl import,
   icon names, Material3 API details).
3. Do not claim APK/device results until CI + device evidence exists.
