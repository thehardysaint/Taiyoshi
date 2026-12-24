# JSON parser evaluation: custom `Json.kt` vs kotlinx.serialization

**Date:** 2026-12-24 · **Question:** should `core/common`'s handwritten
JSON parser be replaced by kotlinx.serialization (or another maintained
parser)?

## Method

Both parsers were exercised **side by side on the same adversarial input
set**, in the same JVM (`-Xmx512m`):

- kotlinx.serialization **1.6.3** (`kotlinx-serialization-json-jvm` +
  `kotlinx-serialization-core-jvm`, obtained for evaluation from a
  GitHub-vendored Maven layout via the API; the jar's SHA-1 matches its
  recorded `.sha1`. For evaluation only — a real adoption would resolve
  the artifact from Maven Central in Gradle with verification).
- Taiyoshi `core/common/json/Json.kt` as of this audit.

Other candidates (Gson, Moshi, org.json) were **not evaluated
empirically**: their jars are unreachable in this offline environment,
and the two properties we most need — duplicate-key rejection and a
configurable depth/node budget — are not part of their documented
feature sets either. No decision is based on them.

## Measured results

| Input | kotlinx 1.6.3 (`Json.parseToJsonElement`) | Taiyoshi (audit → fixed) |
| --- | --- | --- |
| 100 000-deep `[[[...]]]` | **StackOverflowError — uncaught crash** | rejected (depth budget) |
| `{"a":1,"a":2}` duplicate keys | **accepted, last wins** | accepted, last wins → **fixed: rejected** |
| `"\uD800"` lone surrogate | **accepted** | accepted → **fixed: rejected** |
| `"\uD800x"` high + plain char | **accepted** | accepted → **fixed: rejected** |
| `01`, `tru`, `NaN` (as top-level/JsonElement) | **accepted as primitives** | rejected (RFC 8259 grammar) |
| `[1] x` trailing garbage | rejected (exception) | rejected |
| BOM `\uFEFF{}` | rejected (exception) | rejected |
| 1 M-element flat array | accepted (memory only bounded by heap) | accepted → **fixed: node budget** |
| invalid UTF-8 bytes | n/a (String API only; caller's job) | accepted via replacement chars → **fixed: rejected** |
| `MAX_STRING_LENGTH` per string | no such concept | declared but unenforced → **fixed: enforced** |

Bytecode inspection of the kotlinx jar confirms there is **no depth,
size, or node-count configuration anywhere** (`maxDepth` absent from
`JsonBuilder`, `JsonConfiguration`, and the whole jar) — the gap cannot
be closed by configuration, only by a wrapper that reimplements a lexer
(duplicate keys are only detectable *during* lexing; last-wins destroys
the evidence before a post-pass could see it).

## Decision

**Keep the custom parser — now hardened — not because it exists, but
because the maintained alternative measurably fails the exact
hostile-input requirements this parser exists for** (crash-free depth
bounds, duplicate-key rejection, strict UTF-8, bounded memory). The
custom parser is zero-dependency, and its strictness is executable: the
regression suite in `JsonTest` (16 audit tests; 107 total in the
harness) is the contract.

Issues found in the audit and fixed in `Json.kt`:

1. invalid UTF-8 silently replaced with U+FFFD → strict
   `CharsetDecoder` with `CodingErrorAction.REPORT`;
2. duplicate object keys accepted (last wins) → rejected;
3. unpaired surrogates accepted (escaped and raw) → rejected, valid
   pairs still accepted;
4. `MAX_STRING_LENGTH` only checked in the escape branch → enforced on
   every appended character (keys included);
5. no total node budget (32 MB of `1,1,1,…` could allocate hundreds of
   MB) → `MAX_NODES = 1 000 000` counter, plus `OutOfMemoryError` mapped
   to rejection;
6. depth check off by one (65 levels for `MAX_DEPTH = 64`) → exactly 64
   nested containers allowed, 65 rejected, scalars at depth 64 allowed;
7. dead `catch` around `String(bytes, UTF_8)` (it never throws) →
   replaced by the strict decoder.

## Revisit criteria (Milestone 2+)

Reconsider kotlinx.serialization if/when: (a) it is resolved from
Maven Central in Gradle with the compiler plugin applied, (b) it is run
against **this same test suite** (the suite is the contract — any parser
must pass it), and (c) a thin wrapper demonstrably restores depth,
duplicate-key, and node-budget guarantees without re-implementing the
lexer. Until then the trade (one small audited file vs. a dependency
that currently fails 5 of the 10 adversarial cases) is not worth making.
