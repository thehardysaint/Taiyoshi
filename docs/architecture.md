# Architecture

## Layering

```
feature/*  ──►  domain/*  ◄──  data/*  ──►  core/* (database, network, preferences, security)
    │                                              ▲
    └──────────►  core/designsystem, core/common ──┘
    │
    └──────────►  app (DI wiring, navigation, WorkManager)
```

Rules enforced by the Gradle module graph:

1. **`domain/*` is pure Kotlin/JVM** — no Android imports, no Room, no
   OkHttp. It defines models, ports (interfaces), and business rules
   (update planning, compatibility resolution, repository refresh logic).
2. **`data/*` implements domain ports** against Room, OkHttp, and the
   Android filesystem. It is the only place that knows persistence and
   transport details.
3. **`feature/*` depends on domain ports only** (plus designsystem).
   ViewModels receive collaborators through factory functions, so screens
   are testable with fakes.
4. **`app` is the composition root.** `di/AppContainer` builds the object
   graph; `navigation/TaiyoshiRoot` maps Compose destinations to ViewModels.
5. **`core/*` cross-cuts**: `common` (result taxonomy, JSON, logging),
   `designsystem` (theme/components), `database`, `network`, `security`,
   `preferences`.

## Key flows

### Repository refresh (last-known-good preserved)

```
UI / WorkManager
  └─► RepositoryManager.refresh(id)
        1. IndexFetcher.fetch(url)            (HttpTransport, size-limited)
        2. RepositoryIndexParser.parse(json)
        3. RepositoryValidator.validate(index)
        4. only if valid: store.putCachedIndex + sources upsert
           — on ANY failure: cached index untouched, repo.lastError set,
             refreshOutcome = Failed (lastGoodSyncAt keeps serving reads)
```

### Update detection and install (platform flow only)

```
InstalledExtensionDiscovery (PackageManager)
  └─► UpdatePlanner.plan(installed, repositoryExtensions)
        — package name, versionCode, compatibility, pinned repo, security state
  └─► UI Install → UpdateInstaller.prepare (downloads to cache/staged-updates,
        verifies package/versionCode/certs/hash)
  └─► content:// URI via FileProvider → ACTION_VIEW with GRANT_READ_URI_PERMISSION
        — Taiyoshi never calls PackageInstaller directly and never
          reports a download as an installation
```

### Creator

```
CreatorViewModel
  ├─ Visual mode: form → ProjectDescriptorValidator → ProjectScaffolder
  │                → ProjectStorage.create (staged write, rename into place)
  └─ Studio mode: ProjectStorage.list / readFileTree / delete
```

Scaffolded projects are real Gradle projects (Kotlin DSL, package name
`<slug>.extension`, Tachiyomi-compatible manifest metadata) that the user
can open in Android Studio and build with their own toolchain.

### Compatibility resolution

`CompatibilityResolver.resolve(profiles)` walks profiles in priority
order; `UpdatePlanner` then keeps only extensions whose `apiLevel` is
accepted by the highest-priority profile present on the device (or by
`GenericAdapterProfile` as the fallback). Per-extension resolved profiles
are exposed through `InstalledExtension`.

## Navigation

`Destinations`: Home · Explore · Installed · Creator · Settings,
plus Repositories (pushed from Home quick action / Settings entry).
Bottom bar in the app bar area; five top-level tabs.

## Background work

`WorkManagerRefreshScheduler` enqueues a 12-hour periodic
`RepositoryRefreshWorker` (network constraint) honoring the user's
background-refresh preference; the worker triggers
`RepositoryManager.refreshAll()` and requests retry on partial failure.
