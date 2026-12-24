# Compatibility Engine

Taiyoshi tracks extension compatibility **per extension**, not
app-wide. The model lives in `domain/compatibility` and is pure Kotlin.

## Adapter profiles

| Profile | Target | Notes |
| --- | --- | --- |
| `MihonProfile` | Mihon (current Tachiyomi successor) | Default priority 0 when present |
| `TachiyomiProfile` | Legacy Tachiyomi | Priority 1 |
| `KomikkuProfile` | Komikku | Priority 2 |
| `SyProfile` | SY (Sy) | Priority 3 |
| `J2kProfile` | J2K (Tachiyomi J2K) | Priority 4 — historically supports older API levels |
| `AzProfile` | AZ | Priority 5 |
| `GenericAdapterProfile` | Any fork via generic adapter | Fallback — accepted API level range unbounded |

`CompatibilityResolver.resolve(profiles, extension)` returns:

- the best matching profile for the extension's `apiLevel` and package
  marker (fork package prefixes such as `eu.kanade.tachiyomi` vs
  `app.mihon` are recognized), or
- `CompatibilityStatus.GENERIC` when no specific profile matches but a
  generic adapter is available.

`UpdatePlanner` uses the resolution result to decide whether an installed
extension is **updateable, unsupported, or needs attention** — an
extension outside every present profile's accepted API range is reported
as incompatible instead of being offered as an update.

## Per-extension tracking

Every `InstalledExtension` carries:

- `profile: CompatibilityProfile?` — resolved at scan time from the
  device's installed fork packages (queried via `PackageManager` query
  intents / known packages) and the extension's API level;
- `resolution: CompatibilityResolution` — full resolution detail for UI.

`InstalledExtensionDiscovery` (data layer) performs the device-side scan;
the planning and presentation logic stays testable on the JVM.

## API levels

Extensions declare an API level as the `x.y.z` prefix of their version
(`1.4.0` → API 1.4). Profiles accept ranges:

- Mihon: 1.4 – 1.9 (inclusive upper bound documented as "current stable")
- Tachiyomi: 1.3 – 1.9
- J2K: 1.2 – 1.7 (older API support)
- generic: no upper bound

Ranges are data, not code — adjust them in the profile definitions as
forks evolve, with unit coverage in `CompatibilityResolverTest`.
