# Milestone 3 — Production-Quality Extension Updater: Completion Report

Date: 2026-12-24 · Branch: `arena/3f104c97-taiyoshi` · Base: M2 tip `451a2ad`

## 1. Features implemented (update lifecycle)

| Stage | Implementation |
| --- | --- |
| 1–4. Discover → read identity → match → identify updates | `PackageManagerExtensionDiscovery` (package id primary key, signing fingerprints, `uses-feature tachiyomi.extension` marker) + `CatalogQuery` deterministic winner + `UpdatePlanner` (version-code comparison, provenance, differentiated blocked reasons) |
| 5. Compatibility before update | `UpdatePlanner` verdicts per reader + `ValidationGate` (AUTO strict / MANUAL confirm; `UNKNOWN` never becomes auto-eligible; `INCOMPATIBLE` always blocked) |
| 6. Download | `DownloadQueue` state machine + `DownloadCoordinator` + `ApkDownloadEngine` (streaming, HTTP Range resume, disk pre-flight) |
| 7. Validate | `UpdatePipeline.validate` → `ApkValidator` (archive/manifest/identity/cert/hash) + `ArtifactAssessment` five-property model + `ValidationGate` |
| 8. Install | `PackageInstallCoordinator` — Android **PackageInstaller sessions** with platform result callback |
| 9. Observe results | BroadcastReceiver on session commit: SUCCESS / FAILURE / ABORTED / BLOCKED / CONFLICT / INCOMPATIBLE / PENDING_USER_ACTION → `InstallResult` |
| 10. Refresh | `refresh()` after final result; Installed state re-derived from PackageManager |

**Invariant (tested):** a download is recorded as `DOWNLOADED` — never as `INSTALLED`. History events are `QUEUED → DOWNLOADED → VALIDATED → INSTALL_REQUESTED → INSTALLED|INSTALL_FAILED|CANCELLED`, in order.

## 2. Architecture changes

**New domain (`domain/updates`, pure JVM):**
- `DownloadQueue` — states QUEUED/DOWNLOADING/PAUSED/FAILED/CANCELLED/COMPLETED; per-package lock (keyed by package id); dedup; concurrency (default **2**, live-adjustable 1–4); bounded exponential backoff (1s→2s→… capped 60s, 5 attempts, manual retry resets); process-death recovery (DOWNLOADING → QUEUED on load, `.part` preserved); full-snapshot persistence port.
- `RetryPolicy`, `DiskSpaceGuard` (64 MB floor + 16 MB headroom; defer vs fail).
- `ValidationGate` / `ArtifactAssessment` / `CertificateStatus` — the five distinct properties: structural integrity, identity verified, signer matched, repository trusted, compatibility verified.
- `UpdateHistory` port + event kinds (append-only audit).
- `UpdateCheckScheduler` port; `UpdatePlanner` + `alternateRepositoryIds`/`provenance()` and reason strings that distinguish *unverified* vs *partial* vs *incompatible*.

**Core:**
- `HttpTransport.downloadTo(resume = true)` — `Range: bytes=N-`; 206+matching `Content-Range` appends; 200 truncates (never appends a full body onto partial bytes); 416 resets; decision logic in pure `ResumePlan` (unit-tested).
- Room **v3** (additive `MIGRATION_2_3`, no destructive fallback): `download_queue`, `update_history` tables + DAOs with transactional snapshot replace.

**Data:**
- `RoomDownloadQueueStore`, `RoomUpdateHistoryStore`, `ApkDownloadEngine` (streaming, stable per-package target for resume, disk pre-flight), `DownloadCoordinator` (pump loop, concurrency, wifi-only for automatic starts, throttled progress persistence, retry classification: connection/5xx/429/408 retryable, 4xx terminal), `PackageInstallCoordinator`, `UpdatePipeline` (validate → gate → install → history).

**App/workers/settings:**
- `UpdateCheckWorker` (WorkManager periodic, network-connected): refresh (last-good preserved) → plan → notify (if granted + enabled) → optional auto-download (**never auto-install**). `WorkManagerUpdateCheckScheduler` reschedules on frequency change (6/12/24 h).
- Settings: automatic checks, frequency, notifications (runtime `POST_NOTIFICATIONS` request on 33+), auto-download, Wi-Fi-only downloads, download concurrency.
- Navigation: `Routes.UPDATE_CENTER` — reachable from Home quick action, Installed header, and the notification deep-link (`MainActivity.EXTRA_DESTINATION`).

**UI:** new `feature/updates` module — **Update Center** with Available / Queue / History tabs:
- Available: icon (Coil), name, installed→available versions, repository provenance ("from X (also in N more)"), compatibility verdict chip, blocked reasons, single Update / **Update all (N)**, Validate → Install / "Review & install (n notes)" for confirmation-gated items.
- Queue: progress bar, bytes/total, percent, speed estimate, state chip, pause/resume/cancel/retry/dismiss, failure details.
- History: per-event kind chips + detail + timestamp; downloads and installs never conflated.

**Installed screen:** Update button now *queues a download* (separate operations); live download state on rows; "Update Center" header action for the install step. `UpdateInstaller`/`UpdateInstallCoordinator` (ACTION_VIEW staging) replaced by the PackageInstaller pipeline.

## 3. Security validation performed

- **Five properties evaluated independently**; green in one says nothing about the others (unit-tested).
- **Signing-certificate change**: never accepted automatically — AUTO path hard-blocks; MANUAL requires explicit per-artifact approval (`certificateChangeApproved`); first-install (`NONE_KNOWN`) distinguished from *change*.
- **Unknown/unverified compatibility**: blocked on AUTO always; MANUAL only after explicit confirmation; `INCOMPATIBLE`/`UNSUPPORTED` blocked on every path.
- Package identity + version verified against index expectations before any install request; hash recorded in history.
- Download integrity: streaming with size caps, atomic rename, `.part` only; Range-append guarded by `Content-Range` match (prevents corrupted APKs).
- Disk pre-flight; temp cleanup on terminal failure/cancel.
- Install permission (`REQUEST_INSTALL_PACKAGES`) checked before session creation; system confirmation always required; user cancel → `CANCELLED`, never success.
- No `QUERY_ALL_PACKAGES` (unchanged from M2); no silent install; auto-download ≠ auto-install (tested boundary in worker code).

## 4. Tests and results

**Local `scripts/jvm-verify.sh`: OK — 178 tests** (was 133 at M2 close; +45):

| Suite | Coverage |
| --- | --- |
| `DownloadQueueTest` (13) | dedup/per-package lock, concurrency=2 slots, backoff window, bounded exponential policy, terminal exhaustion + manual retry, pause keeps progress, cancel, process-death reload, persistence, clear |
| `ValidationGateTest` (10) | property independence, structural/identity/trust/incompatible hard blocks, unknown+partial AUTO-block/MANUAL-confirm, cert-change rules, first-install, auto reason aggregation |
| `DiskSpaceGuardTest` (4) | proceed / fail / defer boundaries |
| `UpdateLifecycleTest` (14) | full happy path ordered history, **download≠install invariant**, interruption+backoff recovery, process restart, duplicate requests, retry exhaustion, invalid APK, identity mismatch, cert change, unknown compat, incompatible, untrusted repo, user-cancel, install-failure, reader-gone, cross-repo provenance, up-to-date edges |
| Existing suites (M2) | formats (real fixtures), manager (malformed/unavailable/last-good/cancel), catalog dedup/sort/page, compatibility, planner, security (APK fixtures) |

Repository-unavailable and malformed-metadata behavior is covered by the M2 `RepositoryManagerTest` suite (kept green).

## 5. Android CI results

- Run **51610758802** (commit `1833421`): **all 6 jobs green** — JVM harness, Android build (Gradle unit tests + `assembleDebug` + five-APK ABI verification), Rust (host + Android target checks), JNI round-trip, build scripts, release structure check.
- Final tip `e6338c2` re-verified in the same pipeline (live-metering fix only).
- Intermediate runs 51607490811 → 51608470259 iterated on real compile errors (missing `domain:updates` dep in settings, assemble arity) — all fixed, none suppressed.

## 6. APK build results

- CI produces and verifies **Taiyoshi-{armv7,arm64,x86,x86_64,universal}.apk** via `scripts/verify-apk-abis.py` — five-APK requirement holds (job green).
- Release signing remains fail-closed (M1 audit behavior unchanged).

## 7. Device testing status

**No Android device or emulator is available in this environment.** Therefore:

| Verified automatically | NOT verified on a device |
| --- | --- |
| All 178 JVM tests; full Gradle compile + unit tests; APK builds + ABI structure | App launch, live PackageManager discovery, real repository sync, real network download, actual PackageInstaller prompt, real installation result, notification display, WorkManager scheduling on a real OS |

The PackageInstaller/session code compiles against the real SDK and maps platform status constants, but has not been executed on hardware. This is stated plainly: **no device claims are made.**

## 8. Remaining limitations

1. **No on-device run** (above) — the install receiver and session flow need a real device pass before release.
2. **v2/v3-only APK signer extraction** remains file-level-limited (documented in `docs/security.md`); certificate continuity for v2/v3-signed APKs relies on the platform `PackageInfo` path already used by discovery — the gate reports `NONE_KNOWN` rather than guessing.
3. **Speed indicator** is a smoothed byte-delta estimate, not a network-layer measurement.
4. **Notification permission** is requested only when the setting is enabled on API 33+; if denied, checks still run silently (setting persists).
5. **Auto-download + Wi-Fi-only** gate automatic starts only; a user tapping Update downloads on any network by design.
6. Disk exhaustion mid-transfer surfaces as a retryable I/O failure (terminal after bounded attempts) rather than a dedicated Storage classification — pre-flight covers the predictable case.
7. Batch "Update all" enqueues downloads only; each install still requires its own explicit tap/confirmation (by design — no dialogs storm, no silent installs).

## 9. Evidence index

- Local: `bash scripts/jvm-verify.sh` → `OK (178 tests)` (runnable in sandbox, JAVA_HOME recipe in session memory).
- CI: run `51610758802` conclusion `success` (6/6 jobs); follow-up tip `e6338c2`.
- Key files: `domain/updates/**` (queue/gate/history/planner), `core/network/ResumePlan.kt`, `core/database` v3, `data/download/**`, `data/install/{PackageInstallCoordinator,UpdatePipeline}.kt`, `feature/updates/**`, `app/work/UpdateCheckWorker.kt`, settings rows in `feature/settings`.
