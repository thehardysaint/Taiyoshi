# Visual Extension Creator — M4 Completion Report

Date: 2026-12-24 · Branch: `arena/3f104c97-taiyoshi` · Verified tip lineage from `cab3a28`

Evidence anchors: local `scripts/jvm-verify.sh` → **OK (316 tests)** + **generated-project type-check OK**; GitHub Actions run **51645212485** → all 6 jobs green (prior full green: 51641390810). New Android-module unit tests: **29** (`data` module), all green in CI.

---

## 1. Functional capabilities

What genuinely works end-to-end in the app code (unit-verified where marked; see §12 for what has *not* been exercised on a device):

| Capability | Status | Evidence |
|---|---|---|
| Project list: create, open, rename, duplicate, delete-with-confirmation, autosave (600 ms debounce), export JSON, import JSON | Implemented + tested | `ProjectFileStoreTest` (11 tests) |
| Stable UUID project IDs; renames never orphan history; hostile IDs (`../../etc/passwd`) never reach the filesystem | Tested | `hostileIdsNeverReachTheFilesystem` |
| Bounded revision history (20 snapshots) + restore-as-new-revision | Tested | `saveBumpsRevisionAndRotatesHistory`, `restoreBringsBackOldContentAsNewRevision` |
| Guided wizard: Projects → 1 Details → 2 Source → 3 Selectors → 4 Test → 5 Validate → 6 Review → 7 Build, with per-step gating | Implemented | `CreatorViewModel` gates driven by `ProjectValidator`; REVIEW requires build-ready, BUILD requires generated files |
| Structured editors for every field (no manual JSON anywhere in the UI) | Implemented | `CreatorSteps.kt` — details/source/pagination/rule editors |
| Request testing with request preview, status, headers, body preview, redirects, diagnostics | Implemented + fixture-tested | `SourceTestClientTest` (10 tests, MockWebServer) |
| CSS selector probe with match previews and parse-error reporting | Tested | `selectorProbeWorksOnFetchedHtml`, domain selector suite |
| Extraction preview (details/chapters/pages/list rows) with MISSING-field highlighting | Implemented | `ExtractionPreview` renders `FullExtraction` + per-field diagnostics |
| Validation screen: errors / warnings / info reported separately; build-ready banner only when zero errors AND mandatory present | Tested | domain `ProjectValidatorTest` (C1) |
| Review: generate project, inspect file tree + contents, export config, history restore | Implemented + tested | `ProjectGeneratorTest` (21 tests) |
| Remote-first build: configure endpoint → request build → progress/logs → download → zip-verified export | Implemented + fixture-tested | `RemoteBuildProviderTest` (8), `BuildOrchestratorTest` (6) |
| Honest `NOT_CONFIGURED` state when no build service is set (never a fake success) | Tested | `notConfiguredIsHonestAndDoesNotSubmit`, `notConfiguredProviderRefusesWithoutNetwork` |

**Unsupported vs needs-developer-intervention (explicit, never claimed):**

- **Unsupported:** XPath, JavaScript execution, non-HTML sources, paywall/login-wall bypass, Cloudflare `401`/`402` (non-challenge) responses, Keiyoushi `KeiSource`-style extensions (see §12).
- **Needs developer intervention:** configuring a build service endpoint; solving an *interactive* CAPTCHA (solver reports `INTERACTIVE`, never attempts it); any site whose structure needs logic beyond CSS rules.

## 2. Project format

`CreatorProject` schema **v2** (`domain/creator/.../project/CreatorProject.kt`, `ProjectJson.kt`):

- Identity: `schemaVersion`, UUID `id`, `name`, `packageName`, `language`, `author`, `description`, `iconUrl`.
- Target: `baseUrl`, `ecosystem` (`TACHYOMI_API_1_6` | `TACHYOMI_API_1_4`), `sourceType` (`HTML` only today).
- Versioning: `extensionVersionCode`, `extensionVersionName`.
- Capabilities: `Set<Capability>` (search/popular/latest/details/chapters/pages/pagination) — cross-checked by the validator against actual config.
- Endpoints: `searchUrlPattern` (`{query}`/`{page}`), `popular`/`latest` `ListingConfig(urlPattern)`, `PaginationConfig(type=PAGE_PARAM|NEXT_LINK, startPage, nextSelector)`.
- `ExtractionConfig{list, details(scope), chapters, pages}` — each section a set of `FieldRule(selector, mode=TEXT|HTML|ATTR|URL, attribute, multiple, optional, maxResults≤500)`.
- Bookkeeping: `createdAt/updatedAt/revision`.

Serialization: `Json.parse` (bounded 32 MB / depth 64 / 1M nodes), duplicate-key reject, `JsonWriter` insertion order; v1 documents migrate (extraction stays null); unknown enums/schema rejected; docs >1 MB rejected; export capped at 4 MB.

## 3. Selector functionality

Implemented subset (all tested in `CssSelectorTest`/`SelectorMatcherTest`, Batch B):

- tag / `*` / `#id` / `.class`; attribute ops `[attr]`, `^= $= *= ~= |=`; combinators ` `, `›`, `+`, `~`; comma groups; `:first-child :last-child :nth-child(an+b|odd|even)`.
- **Errors, not guesses:** `:not`, `:contains`, any pseudo beyond the list, and XPath → `SelectorSyntaxException` with character position. Parser itself never throws (returns a diagnostic).
- Scope semantics: rules execute inside their entry/scope element (descendants only), document order, cross-group dedup.
- **No XPath. No JS execution. Not implemented, not claimed anywhere in the UI.**

## 4. Extraction functionality

`ExtractionEngine` (`extract/`): `extractList`, `extractDetails`, `extractChapters`, `extractPages`, `extractAll` → typed results (`ListPageResult`, `DetailsResult`, `ChapterListResult`, `PageResult`, `FullExtraction`) with per-field `FieldDiagnostic(ERROR|WARNING|INFO)`.

- URL mode resolves relative hrefs/srcs against the page's real URL (round-trip via `relativize()` in the generated source — Batch C2 fix).
- `multiple` collects up to `maxResults` (≤500); `optional` downgrades missing matches to warnings.
- Live HTML fixtures only — **no live websites in any test** (M4 §10).

## 5. Validation rules

`ProjectValidator` (Batch C1, 12 tests): metadata (name/author/description/icon), package id regex, language tag, base/search/listing URL shape via `UrlPattern`, selector syntax per section, required fields per declared capability, ecosystem/sourceType enum validity, version code/name, pagination consistency, extraction completeness.

- Issues carry `severity ∈ {ERROR, WARNING, INFO}` + field + message; the three lists render separately in the UI.
- `isBuildReady = no errors AND mandatoryPresent` — **generation refuses to emit anything unless this holds**, so a project with missing mandatory fields can never be reported build-ready (tested in `ProjectGeneratorTest`).

## 6. Generation support

Pipeline: **Visual Project → Validation → IR (`ExtensionIr`) → Ecosystem Adapter (`TachiyomiAdapter`) → files (`ProjectGenerator`)**.

Emitted standalone Gradle project (25-file sample verified end-to-end by `GenerateSampleMainKt` + kotlinc type-check in every jvm-verify run):

- `settings/root/gradle.properties`, `app/build.gradle.kts` (AGP 8.7.3, Kotlin 2.0.21, jsoup 1.24.1, okhttp 4.12.0), `stub/` module vendoring the **14 processed source-api files from Mihon `source-api` v0.21.3** (lib 1.6 surface; rx/serialization/android-stripped).
- `app/src/main/AndroidManifest.xml` honors the `ExtensionLoader` hard contract: required `uses-feature tachiyomi.extension`, `tachiyomi.extension.class` → `…VisualSourceFactory`, `tachiyomi.extension.factory`, `tachiyomix.name/extensionLib/contentWarning`.
- Version formula per keiyoushi conventions: `versionCode = libDigits*1000+N` ("1.6"→106 → `106001`), `versionName = "1.6.N"` — tested for both 1.6 and 1.4.
- **Security:** all user strings pass `KotlinLiteral.string` (quotes/`$`→`\$`/newlines) + XML escaping; templates carry only `{{TOKEN}}` placeholders which are asserted gone after render; data never enters template structure. `hostileStringsNeverBecomeCode` proves `${Runtime…}`, embedded quotes, etc. cannot become executable code (fixed this session: `$`-substring false-positive via `containsUnescaped`, manifest `$` is legal XML).
- No arbitrary executable Kotlin is ever derived from untrusted config — the only emitted logic is the fixed `VisualSource.kt.tmpl` interpreter reading escaped data from `VisualRules.kt`.
- Adapter failures become `ValidationReport` errors — never partial trees.

## 7. Build-provider progress

- **Architecture:** remote-first by requirement. `BuildProvider` port + `BuildOrchestrator` (submit → poll → terminal) + `RemoteBuildProvider` (HTTP) + `ConfigurableBuildProvider` (endpoint holder, honest `NOT_CONFIGURED`). Wire contract documented in `BuildModels.kt`: `POST {base}/builds {projectId, files}` → `{buildId}`; `GET {base}/builds/{id}` → `{state, progress?, message?, logs?, artifactUrl?, artifactSha256?}`.
- Download streams through `HttpTransport.downloadTo` (size caps, optional sha256, atomic rename) and then applies a **zip/APK magic-byte gate** — a non-zip artifact is deleted and reported (`downloadRejectsNonZipArtifact`).
- **Compilation success never publishes:** success only produces a verified file in the app-private export dir with an explicit “inspect before install” message; no install or publish is triggered.
- Progress/logs flow to the UI via `onStatus`; polling budget bounded (150 polls).
- Tests: `BuildOrchestratorTest` (6 — not-configured, empty-files, submit failure, poll-to-success with logs, failed build without download, status error) + `RemoteBuildProviderTest` (8 — fixture-server payload/status/unknown-state/download gates + honest not-configured). **Not yet exercised against a real build service** (none is configured — by design).

## 8. Security testing

| Threat | Defense | Test |
|---|---|---|
| SSRF (initial URL) | `UrlPolicy` layer-1 static checks: http/https only, no userinfo, IPv4 special ranges incl. `169.254.169.254` first, IPv6 ULA/link-local/multicast/mapped, localhost/.local/.internal/.home.arpa/.lan, leading-zero octets | `UrlPolicyTest` (Batch B) + `metadataIpIsBlockedBeforeAnyRequest` (0 requests leave the app) |
| SSRF (DNS rebinding) | `ValidatingDns` refuses hostnames resolving to blocked addresses | `validatingDnsRefusesLoopbackAnswers` |
| SSRF (redirects) | Manual redirect loop (max 5), `UrlPolicy` on **every hop** | `redirectIntoPrivateNetworkIsBlocked` (private hop never requested), `redirectLimitIsEnforced` |
| Response bombs | 2 MB hard body cap + 200 k char preview cap, flagged `truncated` | `oversizedBodyIsTruncatedAtTheCap` |
| Cloudflare bot checks | Detection = `cf-mitigated: challenge` + Cloudflare `Server` only (ported from Komikku); optional webview clearance solve via `ClearanceSolver` | `CloudflareChallengeTest` (7) |
| Paywalls | `401/402` → `PAYWALL` diagnostic, **never** challenge-classified, never bypassed | `paywallStatusesAreFlaggedAndNeverBypassed` |
| WebView hardening | No file/content access, `shouldOverrideUrlLoading` http(s)-only, bridge exposes exactly one `postMessage` method, destroyed after timeout, never invoked off the main-thread contract | code review + compile (device run pending, §12) |
| Code injection via config | `KotlinLiteral`/XML escaping + `{{}}` render assertion | `hostileStringsNeverBecomeCode` |
| Path traversal via project id/import | `ID_PATTERN` UUID gate before any filesystem op; import sanitizes hostile ids to fresh UUIDs | `hostileIdsNeverTouchTheFilesystem` |
| Oversized/corrupt documents | Export 4 MB cap, import 4 MB cap, corrupt JSON → typed error | `importRejectsGarbageAndOversizedDocuments`, `corruptProjectFileFailsInsteadOfThrowing` |
| Untrusted rendering | Test responses are plain-text previews only; no privileged WebView ever loads fetched content | architecture (UI renders text) |

## 9. Test results

- **Local jvm-verify (kotlinc harness):** `OK (316 tests)` covering all `domain/*` + `core/*` modules, **plus** `Generated project type-check OK` (sample tree compiled against vendored API stubs + test-only okhttp/jsoup stubs).
- **Full Gradle suite in CI (run 51645212485):** all module unit tests green, including the 29 new `data` tests (project store 11, source test client 10, remote build provider 8) and every M1–M3 suite.
- **Test inventory added by M4:** Batch A 198 → B 255 → C1 291 → C2 304 → D/E/F **316** (domain), plus 29 data-module tests.
- Deterministic local fixtures everywhere; **zero live-website calls in any test**.

## 10. Android CI + APK results

Run **51645212485** (head `8ef150d`), all jobs green:

| Job | Result |
|---|---|
| JVM module tests (kotlinc harness) | ✅ |
| Android build (native engine + unit tests + debug APKs + ABI verification) | ✅ |
| Kotlin↔Rust JNI bridge (host round-trip) | ✅ |
| Build scripts tests | ✅ |
| Rust engine (host tests + Android target checks) | ✅ |
| Release pipeline structure check (NOT published) | ✅ |

Debug ABI-split APKs assemble and pass `scripts/verify-apk-abis.py` (five-APK output preserved). Release five-APK output remains gated by the M1 signing/CI safeguards — unchanged. CI ergonomics improved this session: failing-test names + assertion messages + `at app.taiyoshi…` frames now flow into check annotations (`ci-run.sh`, `testLogging` in `data`, `-q` dropped from the test step), and a `.gitignore` negation stops the generic `build/` rule from swallowing source packages named `build`.

## 11. What the user flow looks like

Projects → *New* → Details (name/package/lang/base URL/ecosystem/version/capabilities, field-level errors inline) → Source (search/popular/latest patterns, pagination) → Selectors (structured list/details/chapters/pages rule editors with mode/attribute/multiple/optional/maxResults) → Test (URL fetch with guarded client → status/headers/body/diagnostics → selector probe → extraction preview with MISSING highlighting) → Validate (separated severity lists + build-ready banner) → Review (generate, browse emitted files, export config, restore history) → Build (endpoint setting, request build, progress/logs, download & verify APK). Back/next are gated; every gate message names the exact blocker.

## 12. Remaining limitations (honest)

1. **No device/emulator run of the UI or the WebView Cloudflare solver this milestone** — everything is verified by compilation, unit tests, and CI; the solver is a faithful port of Komikku's mechanism but has not been pointed at a real challenge page from this app.
2. **No live-site tests by design** (M4 §10) — request testing is proven only against local MockWebServer fixtures.
3. **No real build service deployment** — the provider speaks the documented contract and is fully fixture-tested, but an actual remote builder endpoint still has to be configured (Settings → build service URL) before the flow yields an APK from CI.
4. **Ecosystem coverage:** classic `HttpSource` API only (Mihon/Komikku/Tachiyomi-SY/J2K/AZ — lib 1.6 and 1.4). Keiyoushi's `KeiSource` suspend API is deliberately not targeted; selecting it would need a new adapter.
5. **Source type:** HTML scraping only; no JSON API or hybrid sources yet.
6. **Selectors:** CSS subset per §3 — sites needing XPath/JS need developer intervention (and the UI says so).
7. **Icons** are referenced by URL, not fetched/validated yet; export/import uses SAF document pickers rather than a cloud share sheet.
8. **Autosave history** is local-only (20 revisions, app-private storage); no cross-device sync.

---

### Module map

- `core/common/json/JsonWriter.kt` — escaping primitives.
- `domain/creator` — `project/` (schema v2 + JSON), `html/`, `selector/`, `extract/`, `net/` (UrlPolicy, UrlPattern, CloudflareChallenge, SourceTester, ClearanceSolver), `validate/`, `generate/` (IR, TachiyomiAdapter, ProjectGenerator), `build/` (BuildModels, BuildOrchestrator, BuildEndpoint), `ProjectStorage` port.
- `data` — `creator/ProjectFileStore` (+Android `ProjectStore`), `creator/net/SourceTestClient`, `CloudflareBypass`, `WebViewCookieJar`, `creator/build/RemoteBuildProvider`, `ConfigurableBuildProvider` + the three test suites.
- `feature/creator` — `CreatorViewModel` (wizard state machine, autosave, gating), `CreatorScreen`/`CreatorSteps` (Compose wizard).
- `app` — DI wiring (`AppContainer`), navigation factory; `core/preferences` — `buildServiceUrl`.
- Resources — `domain/creator/src/main/resources/generator/{templates,stub}`; `scripts/jvm-verify.sh` (resource copy, prune, sample-gen + type-check).
