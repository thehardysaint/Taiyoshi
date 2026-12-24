# Compatibility Engine

Taiyoshi evaluates **each extension against each detected reader**
using independent per-fork adapters. Every verdict carries a
confidence level and machine-readable evidence — the engine never
guesses and never converts "unknown" into "compatible".

> Scope note: this document describes what Taiyoshi has **verified
> from source**. Where a fork's supported extension-lib range has not
> been verified, the adapter says so (`null` band) and the UI renders
> `UNKNOWN` / `PARTIAL` — that is intentional, not a gap to paper over.

## Verdicts

`CompatibilityVerdict` (domain/compatibility):

| Verdict | Meaning |
| --- | --- |
| `COMPATIBLE` | Evidence shows the reader accepts this extension's lib level |
| `PARTIAL` | Some evidence supports compatibility, but not enough for a full verdict |
| `INCOMPATIBLE` | Evidence shows the reader rejects this extension |
| `UNKNOWN` | Not enough evidence to say anything |
| `UNSUPPORTED` | Out of scope entirely (foreign extension namespace) |

`Confidence` (`HIGH` / `MEDIUM` / `LOW`) and a list of
`EvidenceCode` entries ride along with every verdict so the UI can
explain *why* — e.g. `LIB_SUPPORTED`, `READER_NOT_DETECTED`,
`NAMESPACE_UNSUPPORTED`.

## Adapters and evidence sources

| Reader | applicationIds | Accepted extension lib band | Source |
| --- | --- | --- | --- |
| Mihon | `app.mihon` (+ `.dev`, `.foss`, `.debug`) | **1.6** | `mihonapp/mihon` `ExtensionLoader.kt`: `SUPPORTED_LIB_VERSIONS = listOf(1.6)` |
| Komikku | `app.komikku` (+ `.dev`, `.rt`) | **1.4, 1.6** | `komikku-app/komikku` `ExtensionLoader.kt`: `listOf(1.4, 1.6)` |
| TachiyomiSY | `eu.kanade.tachiyomi.sy` (+ `.debug`) | **1.4, 1.6** | `jobobby04/TachiyomiSY` `ExtensionLoader.kt`: `listOf(1.4, 1.6)` |
| Tachiyomi (original) | `eu.kanade.tachiyomi` | *unverified* | no loader source verified yet |
| TachiyomiJ2K | `eu.kanade.tachiyomi.j2k` | *unverified* | no loader source verified yet |
| TachiyomiAZ | `eu.kanade.tachiyomi.az` (+ `.debug`, `.rt`) | *unverified* | no loader source verified yet |
| Generic | — | *unverified* | fallback adapter, deliberately never claims a band |

An adapter with a `null` band never returns `COMPATIBLE` from lib
evidence — the best it can do is `PARTIAL` (reader present, band
unknown) or `UNKNOWN` (no reader context).

## Decision order (`CompatibilityAdapter.assess`)

1. Parse the extension's declared lib (`extensionLib`). Unparseable →
   `UNKNOWN`.
2. Namespace not starting with `eu.kanade.tachiyomi.extension` →
   `UNSUPPORTED` (foreign package conventions are not guessed at).
3. Namespace recognizable but outside the reader's known namespace
   rules → `INCOMPATIBLE`.
4. Lib missing:
   - reader detected → `PARTIAL` (evidence: `READER_DETECTED`,
     `LIB_MISSING`);
   - no reader context → `UNKNOWN`.
5. Adapter band `null` (unverified fork) → `PARTIAL` with
   `LIB_BAND_UNVERIFIED` — the UI must not present this as "works".
6. Lib in band → `COMPATIBLE` (`HIGH` confidence when the reader is
   actually installed, `MEDIUM` otherwise; evidence cites
   `SUPPORTED_LIB_VERSIONS`).
7. Lib outside band → `INCOMPATIBLE` with `LIB_UNSUPPORTED`.

Familiarity of a package name is **never** evidence — only the
namespace/lib checks above and the cited loader sources are.

## Update gating (`UpdatePlanner`)

- Updates are offered only when at least one detected reader yields
  `COMPATIBLE`. `PARTIAL`, `UNKNOWN` and `UNKNOWN`-reader situations
  block the update with an explanatory reason (there is a dedicated
  test asserting that legacy-index updates are blocked while
  compatibility is unverified).
- Blocked updates remain visible with their reasons — never silently
  hidden, never silently allowed.

## Reader detection & package visibility

- The manifest declares **only targeted `<queries><package>` entries**
  for the applicationIds above (plus their common build suffixes).
  `QUERY_ALL_PACKAGES` is deliberately not requested.
- `InstalledExtensionDiscovery.isDiscoveryLimited()` reports when
  Android's package-visibility rules restrict what can be seen
  (API 30+); the Installed screen surfaces this instead of implying
  "nothing is installed".
- Users can always **select a reader manually** (persisted via
  `ReaderSelection`), which both the Explore badges and the update
  planner then use as context.

## UI rendering

- Explore cards show a verdict chip: `Works` / `Partial` /
  `Won't work` / `Unsupported` / `Unknown`.
- The details dialog spells out the verdict, confidence, and the
  selected reader it was evaluated against.
- Unknown is rendered as `Unknown` — there is no code path that maps
  `UNKNOWN` to a positive claim.

## Changing bands

Update the adapter table **only from cited source** (loader files,
`SUPPORTED_LIB_VERSIONS`, manifest features). Every change must land
with: adapter update + evidence citation in this file + a test in
`CompatibilityAdapterTest`.
