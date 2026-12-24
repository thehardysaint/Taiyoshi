# Security Model

Extension APKs and repository indexes are **untrusted input**. The rules
below are implemented (not aspirational) — see the referenced classes and
tests.

## Hard rules

| # | Rule | Implementation | Test |
| --- | --- | --- | --- |
| 1 | No install outside Android's authorized flow | `UpdateInstallCoordinator` downloads to `cacheDir/staged-updates`, then exposes a `content://` URI through `FileProvider`; the UI launches `ACTION_VIEW` with `GRANT_READ_URI_PERMISSION`. Taiyoshi never calls `PackageInstaller`/never writes to `/data/app` | security module tests; `RepositoryManagerTest` (policy docs) |
| 2 | No unexpected package identity | Every staged APK is re-validated: `packageName`, `versionCode`, `minSdk/targetSdk` against the index candidate — mismatch ⇒ delete + `Security` failure | `ApkValidatorTest` |
| 3 | No silent certificate change | `requireKnownCertificate`: if the installed extension's cert fingerprints are known, the downloaded APK must match (or the repo's pinned certs cover it); otherwise install is blocked with a Security failure | `ApkValidatorTest` |
| 4 | No executing downloaded code | Nothing in the app loads DEX/so from downloads; the only native code executed is Taiyoshi's own `libtaiyoshi-engine.so` shipped inside its APKs | architecture (no code paths) |
| 5 | Never destroy last-good before replacement verified | `RoomRepositoryStore.putCachedIndex` upserts sources first, only then replaces `last_good_index`; `getLastGoodIndex` falls back to the pre-existing index when the new one is missing | `RepositoryStoreTest` |
| 6 | Never report download as installation | UI states separate `downloading` / `readyToInstall` / `installing`; `UpdatePlanner` re-scans packages after install and only then marks `INSTALLED` | `UpdatePlannerTest`, `InstalledViewModel` |
| 7 | Validate repository URLs + index schema | `RepositoryValidator` (schema, package name syntax, URL/HTTPS policy, size caps); indexes parsed size-limited (`HttpTransport` caps index bytes) | `RepositoryValidatorTest`, `HttpTransportTest` |
| 8 | Certificate pinning per repository | `CertificatePinning` pins SHA-256 fingerprints per repository (persisted in Room); trust decisions are explicit and user-visible (`userTrusted`) | `CertificatePinningTest` |
| 9 | Secrets out of source control; release identity is persistent | Signing keys come from `TAIYOSHI_STORE_*` env vars only; `packageRelease` fails without them; the release workflow fails closed when its signing secret is missing — no ephemeral key can be published (docs/signing.md) | repo audit + workflow preflight |

## Threat model (summary)

- **Malicious repository index** — validated schema + package syntax +
  size caps; a bad index never overwrites the last good one.
- **Malicious/replaced APK** — identity (package/version/certs) checked
  before the user ever sees the install prompt; hash verified when the
  index publishes one.
- **Repo operator silently changing signer** — blocked by pinning rule 3;
  the user must act (re-pin) to accept a new signer.
- **Path traversal in creator projects** — `ProjectStore` canonicalizes
  every written path against the project root; `delete` rejects `..` and
  absolute escapes.
- **Native engine attack surface** — the Rust code parses only local zip
  central directories with bounds checks (`native/taiyoshi-engine`), has
  `panic = "abort"`, and is never reachable with remote data except
  through files the user already chose to download.

## Native engine boundary

`core/security/NativeEngine` loads `libtaiyoshi-engine.so` if present and
returns `null` otherwise — Kotlin remains the reference implementation
for every rule in this document. Native code speeds up hashing and
archive structure checks; it never makes trust decisions.
