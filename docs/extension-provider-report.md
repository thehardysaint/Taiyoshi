# Milestone 2 — Extension Provider & Compatibility Engine: Completion Report

Date: 2026-12-24 · Branch: `arena/3f104c97-taiyoshi`

## 1. Repository formats implemented

| Format | Detection | Parser | Fixture-tested against |
| --- | --- | --- | --- |
| `index.min.json` (legacy/min array) | first byte `[` after optional gzip | `parseLegacyArray` | **yuzono/manga-repo** real document |
| `index.json` (combined descriptor+index) | first byte `{` | `parseJsonObject` → `parseCombined` | **keiyoushi/extensions** (1743 extensions), **Suwayomi/tachiyomi-extension@repo** |
| `index.pb` (gzipped protobuf) | first byte ≠ `[`/`{` after gzip sniff | hand-rolled wire decoder (`ProtoIndexParser`) | **keiyoushi/extensions** real `index.pb` |
| `repo.json` (descriptor) | `{` + `meta` object, no payload | descriptor branch; follows `index_v2`, else sibling `index.min.json` | **Suwayomi** (with `index_v2`) and **yuzono** (without) |

- Format selection sniffs gzip then the first significant byte, the
  same way Mihon's `ExtensionStoreService` does.
- Descriptors and extension indexes are distinct types end-to-end
  (`REPO_DESCRIPTOR` has no extensions; only an index document fills
  the catalog).
- Every real fixture lives in
  `domain/repositories/src/test/resources/repository/` with provenance
  recorded in `SOURCES.md`. Schemas were taken from fetched documents
  and loader sources — none were invented.

## 2. Real repositories exercised in tests

- **Keiyoushi** (`keiyoushi/extensions`): full `index.json` +
  `index.pb`, 1743 extensions each; the test asserts JSON and proto
  decode to the *same* package/versionCode set, and that the real
  content-warning distribution (625 SAFE / 622 MIXED / 496 NSFW)
  survives parsing.
- **Suwayomi** (`Suwayomi/tachiyomi-extension@repo`): combined index
  with `extensionList.extensions` object wrapper + descriptor with
  `index_v2` → proto follow.
- **yuzono** (`yuzono/manga-repo`): descriptor without `index_v2`
  (sibling fallback) + min array with relative `apk` resolution.

No live network is used anywhere in tests (deterministic fixtures).

## 3. Screens (existing design system, real data)

- **Explore**: real catalog via `CatalogQuery` (cross-repo duplicate
  collapse, deterministic winner = highest versionCode → lowest
  repositoryId), search, language/NSFW/repository filters, four sort
  orders, verdict chips (`Works`/`Partial`/`Won't work`/`Unknown`),
  duplicate chips, full details dialog (description, download URL,
  extension lib, content warning, repo signing key, sources+mirrors,
  compatibility explanation).
- **Repositories**: probe-before-add (fetch + format detection +
  extension count + fingerprint shown *before* saving), refresh /
  refresh-all, **cancel** in-flight syncs, enable/disable, trust,
  remove, per-repo status chips, last-sync time, detected format,
  last error.
- **Installed**: discovery with visibility-limited notice, manual
  reader selection (detected readers as chips, persisted), installed
  vs catalog comparison, update/blocked status with reasons, staged
  APK → system installer hand-off (user confirmation required).
- **Home**: real repository health (OK / error / never synced /
  disabled), installed count, reliable update count (from the
  planner), refresh-all with failure-aware messaging.

## 4. Compatibility engine (evidence-based)

- Five verdicts (`COMPATIBLE` / `PARTIAL` / `INCOMPATIBLE` /
  `UNKNOWN` / `UNSUPPORTED`) + `Confidence` + `EvidenceCode` list per
  assessment; decision order documented in `docs/compatibility.md`.
- **Verified lib bands** (cited in adapter KDoc and the doc):
  Mihon `{1.6}`, Komikku `{1.4,1.6}`, TachiyomiSY `{1.4,1.6}` from
  their `ExtensionLoader.kt` `SUPPORTED_LIB_VERSIONS`.
- **Unverified forks** (original Tachiyomi, J2K, AZ, generic): band
  `null` → can never produce `COMPATIBLE` from lib evidence; they
  surface `PARTIAL`/`UNKNOWN` only. No universal-compatibility claim
  exists anywhere in code or docs.
- `UNKNOWN` stays `UNKNOWN`: a dedicated test asserts that legacy
  (no-lib) updates are **blocked** while compatibility is unverified.
- Package-name familiarity is not evidence: namespace and lib checks
  are the only inputs, foreign namespaces → `UNSUPPORTED`.

## 5. Installed reader detection

- Targeted `<queries><package>` entries for every known reader
  applicationId and its common build suffixes. **`QUERY_ALL_PACKAGES`
  was removed** in this milestone; no broad visibility permission is
  requested.
- `isDiscoveryLimited()` reports the API 30+ visibility limit; the UI
  explains it instead of claiming "no extensions installed".
- Manual reader selection (`ReaderSelection`, DataStore-backed) is
  always available and feeds both Explore badges and update gating.
- Extension discovery uses the ecosystem's official
  `uses-feature tachiyomi.extension` marker (with GET_CONFIGURATIONS |
  GET_META_DATA) plus a package-name fallback.

## 6. Database changes

- Schema v1 → **v2** with an additive `Migration(1, 2)` — **no
  destructive fallback**:
  - `repositories`: `lastIndexFormat`, `signingKeyFingerprint`
  - `cached_extensions`: `description`, `iconUrl`, `apkUrl`,
    `extensionLib`, `contentWarning`, `signingKeyFingerprint`
  - `cached_sources`: `mirrors`, `message`
- Index replacement stays inside one Room `@Transaction`; failed syncs
  never touch cached rows (last-known-good preserved).

## 7. Security & integrity

- HTTPS-only download URLs; relative URL resolution is URI-based and
  rejects non-http(s) schemes; redirects followed only within the
  fetch pipeline with the response capped at 32 MB.
- Repository metadata is validated (validator rules) before it can
  become the last-known-good index; parsing is bounded and
  non-executing — inspection never runs extension code.
- Duplicate packages collapse deterministically (highest versionCode,
  lowest repositoryId) — no order-dependent behavior.
- Extension APK staging keeps the verified artifact until
  replacement; installation always goes through the system installer
  with user confirmation.
- Signing remains fail-closed (audit milestone); crypto verification
  of repo signing keys is kept separate from "trust" (explicit user
  toggle).

## 8. Tests & results

`scripts/jvm-verify.sh` (local, kotlinc harness): **OK — 133 tests**,
including:

- 12 real-fixture format tests (both Keiyoushi formats, Suwayomi,
  yuzono, gzip sniffing, truncated-proto/unknown-object/empty
  rejections, base-dir rule);
- 16 compatibility-adapter tests (verdict × confidence × evidence for
  all reader profiles, unknown handling);
- 8 catalog-query tests (cross-repo dedup, tie-break determinism,
  filters, sorts, paging, 12k-row large-catalog bounds);
- manager tests: failed sync keeps last-good, invalid index keeps
  previous data, disabled repos skipped, **cancellation leaves state
  byte-for-byte untouched**;
- update-planner tests: incompatible blocked, unverified blocked,
  URL selection prefers absolute `apkUrl`.

## 9. CI results (GitHub Actions)

- Run **51594937741** (commit `d796aff`): **all jobs green** —
  JVM module tests, Android build (Gradle unit tests + `assembleDebug`
  + five-APK ABI verification), Rust engine (host tests + Android
  target checks), JNI bridge round-trip, build-script tests, release
  structure check.
- Earlier milestone-2 runs 51588693519 → 51591647879 iterated to green
  (each failure was a real compile error surfaced via compact CI
  annotations; all fixed, none suppressed).

## 10. APK artifacts

- CI produces debug APKs for **armeabi-v7a, arm64-v8a, x86, x86_64,
  universal** (`Taiyoshi-*.apk`) and verifies them with
  `scripts/verify-apk-abis.py` — the five-APK requirement holds.
- Release APKs remain gated: the workflow FAILS when signing secrets
  are missing (fail-closed, demonstrated in audit run 51574706941).
- **No device/emulator testing was performed** — ABI artifacts are
  compiled and structurally verified, not run on hardware.

## 11. Rust

No Rust additions in this milestone: parsing throughput measured on
the real 1.8 MB Keiyoushi index is **~25 ms** (JSON) and **~9.5 ms**
(gzipped proto) per run on the JVM harness — far below any UI
budget, so a native module would add ABI surface with no measurable
value. The four ABI targets and existing JNI bridge remain untouched
and green.

## 12. Remaining limitations (honest list)

1. **Lib bands for original Tachiyomi, J2K, AZ and the generic
   adapter are unverified** — those adapters return only
   `PARTIAL`/`UNKNOWN`, never `COMPATIBLE`. Verification needs their
   loader sources (GitHub API rate limits deferred the fetch).
2. **Extension-package visibility on API 30+ is limited** by the
   deliberate absence of `QUERY_ALL_PACKAGES`; reader detection is
   unaffected (targeted queries), and the UI states the limitation.
   Manual reader selection covers the reader side.
3. **No on-device validation** — everything above is verified by JVM
   tests and CI builds, not by running the app.
4. **Live-network integration tests are intentionally absent** —
   fixtures are captured, committed and deterministic.
5. Popularity/stats are not shown anywhere (none exist in the
   source data — by design).
