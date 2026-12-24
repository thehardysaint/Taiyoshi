# Real-world repository fixtures

Captured from public repositories on 2026-12-24 via the GitHub API
(`Accept: application/vnd.github.raw`). These files are untrusted-input
fixtures: they are parsed, never executed.

| File | Source | Format exercised |
|------|--------|------------------|
| `keiyoushi-index.json` | `keiyoushi/extensions` → `index.json` | combined descriptor+index (1743 extensions) |
| `keiyoushi-index.pb` | `keiyoushi/extensions` → `index.pb` | gzipped protobuf (Index.proto) |
| `suwayomi-index.json` | `Suwayomi/tachiyomi-extension@repo` → `index.json` | combined with `extensionList.extensions` object |
| `suwayomi-repo.json` | `Suwayomi/tachiyomi-extension@repo` → `repo.json` | descriptor with `index_v2` |
| `yuzono-repo.json` | `yuzono/manga-repo` → `repo.json` | descriptor without `index_v2` (sibling fallback) |
| `yuzono-index.min.json` | `yuzono/manga-repo` → `index.min.json` | legacy/min array (`pkg`/`apk`/`code`/`nsfw:0`) |

If upstream documents change shape, update the fixtures AND the parser
together — never weaken a parser to keep an old fixture green.
