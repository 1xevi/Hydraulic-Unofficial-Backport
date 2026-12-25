# Phase 1 — Offline canonical block-state matcher and allocator

## Scope

This phase implements the offline matcher and allocator only. It does **not** touch Geyser,
ViaVersion, packet translators, or registration code. No state is registered and no raw source id
is passed to Geyser.

The implementation lives in the pure-Java package:

`shared/src/main/java/org/geysermc/hydraulic/blockstate/`

## Inputs and provenance

### Canonical table

- Reference: **26.3**, data version **5023**
- Version SHA-1: `96c00d95a31328714d3811cfade2804bb050e455`
- Blocks: **1,286**
- States: **35,723**
- IDs: **0–35,722**, contiguous
- Table SHA-256: `bc891e11cd76625fa5643aae64bd5cc2ce08970407b7819590bbc1aa280a7e99`
- Defaults SHA-256: `8ede14598fc29b5cf4880ee7db374ff633959e2f9f4998291d9e744335a4f0f9`

Artifacts:

- `shared/src/main/resources/hydraulic/blockstate/canonical/blockstates_26_3.tsv.gz`
- `shared/src/main/resources/hydraulic/blockstate/canonical/defaults_26_3.tsv.gz`
- `shared/src/main/resources/hydraulic/blockstate/canonical/table_26_3.meta`

The table and defaults were validated against the 26.3 `blocks/data.json` schema and default maps
(1,286 blocks, 35,723 derived states, no schema/default mismatches).

### Source registry

The real 1.21.1 data-generator registry was produced from the 1.21.1 client/server artifact via
`net.minecraft.data.Main --reports` and converted to the offline TSV fixture:

- Version: **1.21.1**, data version **3955**
- Version SHA-1: `94f420093e771cd1e72614184736b044c747a8df`
- Blocks: **1,060**
- States: **26,684**
- IDs: **0–26,683**
- Table SHA-256: `63f0608dfa6377db0dfd539078a3ca36ece4b309758bc448a95d87ff4c9be7a1`

Artifacts:

- `shared/src/test/resources/hydraulic/blockstate/source/blockstates_1_21_1.tsv.gz`
- `shared/src/test/resources/hydraulic/blockstate/source/registry_1_21_1.meta`

The source registry is exposed to the matcher through `SourceBlockStateRegistry`, so a live
1.21.1 adapter can replace the TSV fixture without changing the matcher or allocator.

#### Real NeoForge runtime dump

The pack's authoritative 1.21.1 registry is a live NeoForge runtime dump generated on 2026-12-05
from NeoForge 21.1.264 / Minecraft 1.21.1:

- Blocks: **6,901**
- States: **507,747**
- Namespaces: **52**
- IDs: **0–507,746** (bijective and contiguous)
- SHA-1: `51eefdd462299613e028cf7906abb27f10e8577d`
- SHA-256: `6d987992a1d78bfb76d8aac4e5e6bb66f37452f6971b6d6a0ee1bb60e5847c0b`

`NeoForgeRuntimeDumpSourceRegistry` parses
`namespace<TAB>block<TAB>state_id<TAB>properties` (an empty fourth column means the block declares
no properties), verifies both hashes and every count/range/uniqueness invariant, and exposes the
result through `SourceBlockStateRegistry`. `RealRuntimeRegistryTest` loads all 507,747 states when
the dump is present; the location can be overridden with
`-Dhydraulic.runtimeDump=/path/to/blockstate-dump.tsv`. If the dump is absent the test is skipped
with an explicit message instead of falling back to the fixture below.

The larger runtime dump is not committed because it is a 68 MB generated artifact. The smaller
vanilla-only data-generator fixture above remains an independent regression test. Matching against
the full runtime registry is covered by the real-registry tests and is the source of the Phase 1
baseline below.

#### Verified source defaults

Verified-default recovery needs the source block's real `defaultBlockState()`. The dump generator
(`D:\Repositories\blockstate-dump`) now exports that value per block:

- `blockstate-defaults.tsv` —
  `namespace<TAB>block<TAB>default_state_id<TAB>properties` (comma-separated properties)
- `blockstate-defaults.meta` — `sourceVersion`, `dataVersion`, `loaderVersion`, `blockCount`,
  `stateCount`, `defaultCount`, `sha1`, `tableSha256`, `dumpSha256`

The export was generated on a NeoForge 21.1.264 / Minecraft 1.21.1 server run. Every value is the
verbatim `block.defaultBlockState()` map; nothing is inferred from state ids, property ordering, or
assumed boolean values. That run's captured state dump differs from the authoritative runtime dump
only by two swapped `visualworkbench` default-state ids; the bundled sidecar was reconciled to the
authoritative dump by exact `(block, properties)` lookup. The export itself was not altered, and the
verified dump remains byte-for-byte untouched.

Bundled sidecar (6,901 blocks, 507,747 states):

- `shared/src/main/resources/hydraulic/blockstate/source/defaults_1_21_1.tsv`
- `shared/src/main/resources/hydraulic/blockstate/source/defaults_1_21_1.meta`
- SHA-1: `cf044b3ff96d67b0b0db090a948525c170b49fca`
- Table SHA-256: `959192832ff4f873f197e375b80424e370867316ec9ed3fa6c9634101e0ad5d0`
- Dump SHA-256: `6d987992a1d78bfb76d8aac4e5e6bb66f37452f6971b6d6a0ee1bb60e5847c0b`

`SourceDefaultsLoader` fails closed on version, hash, count, header, duplicate and malformed-line
problems, and `SourceDefaultsLoader.loadBundled()` additionally binds the artifact to the hashes and
counts recorded in source. The engine also requires the defaults' `sourceVersion` to match the
source registry's metadata. Passing `SourceDefaults.empty()` disables omission entirely.

## Pipeline

1. Normalize the identifier (namespace/path lower-case, properties preserved).
2. Apply the versioned, block-scoped lossy projection on a copy. Only properties named for the exact
   source block in the allowlist, known to be source-cosmetic, present on the state and absent from
   the canonical schema may be dropped.
3. Exact canonical lookup.
4. Verified-default omission: drop a source property only when the canonical block schema does not
   declare it and its value equals the block's verified `defaultBlockState()` value, then look up
   exactly and, failing that, project remaining canonical defaults.
5. Default-property projection (fill only absent canonical properties with canonical defaults).
6. Forward `minecraft:chain -> minecraft:iron_chain` rename (exact, then default; not applied to the
   omission path).
7. `VANILLA_EXTENSION` when the block is in the canonical table but the state is not.
8. `CUSTOM` when the block is absent from the canonical table.

`MatchMethod` distinguishes the stages: `EXACT`, `DEFAULT_OMISSION`, `DEFAULT_PROJECTION`,
`RENAME_EXACT`, `RENAME_DEFAULT`, `EXTENSION`, `CUSTOM`. An omission is lossless recovery, not a
degradation: it never populates `droppedProperties`, never produces a degradation record, and keeps
`OFFICIAL_RECOVERED` as its origin.

Origins are `OFFICIAL_EXACT`, `OFFICIAL_RECOVERED`, `OFFICIAL_RENAMED`, `OFFICIAL_LOSSY`,
`VANILLA_EXTENSION`, and `CUSTOM`. An official match with any allowlisted drop is always
`OFFICIAL_LOSSY`, regardless of the matching stage. A dropped property on an extension/custom
state keeps that origin but still produces a degradation record.

### Lossy aliases

A lossy match is an official canonical match reached only after an approved projection drop. Every
such mapping:

- is recorded as `OFFICIAL_LOSSY`, with the dropped properties in `droppedProperties()`;
- keeps the canonical destination id;
- produces one degradation record per dropped property;
- never receives an extension/custom id.

When several source states become equivalent through the approved projection, they **share** the
same canonical destination id. Exactly one record is the owner; every other record is a lossy alias
documented by an `AliasRecord` with reason `lossy collapse`. Exact (and other lossless) candidates
take precedence: if a lossless record already owns the canonical id, the lossy records alias to it;
otherwise the lexicographically smallest lossy source identifier owns it. `MatchReport` validates
that each canonical id has exactly one non-alias owner, that every lossy sharer is an
`OFFICIAL_LOSSY` record with at least one dropped property and a matching `AliasRecord`, and that no
lossy alias uses an allocated id.

The alias relationship itself is a release gate: a `lossy collapse` alias must resolve its winner
and loser to the **same** canonical destination id, and a conflict alias must resolve its loser to an
allocated id. `MatchReport.validateAliasOwnership` rejects either relationship being mislabelled, so
an alias can never claim a collapse while its loser actually owns a different id (or vice versa).

The production allowlist is deliberately empty, so the real-registry run has no lossy matches and no
aliases. `sporing`, `boiling`, `waterlogged` and the spawner `multiplayer_*` properties are **not**
approved; only `sporing` and `boiling` are ever considered droppable, and only when a future,
separately reviewed allowlist names them for a specific block.

`MatchRecord.sourceProperties()` always preserves every property the source registry declared,
including properties omitted by verified-default recovery and properties dropped by lossy projection.
The omission and drop are recorded separately in `defaultOmittedProperties()` and
`droppedProperties()` for diagnostics.

### Determinism and collisions

- Exact matches claim their canonical id first.
- Verified-default omission candidates are resolved next, then default-projection, then renames.
  Collisions keep the lexicographically smallest raw source identifier; the remainder become
  extension states and are recorded as aliases. An aliased omission candidate falls back with its
  original projected properties, so the canonical claim and the omission are both discarded.
- Default-projection collisions keep the lexicographically smallest raw source identifier; the
  remainder become extension states and are recorded as aliases.
- Rename collisions follow the same rule and are processed after default projection.
- Lossy projection collapses are different: the lossy candidates **share** the winner's canonical
  id. A lossless owner always wins; otherwise the smallest raw lossy identifier owns the id. Every
  other lossy candidate is recorded as an `OFFICIAL_LOSSY` alias and receives no extension id.
- If lossy projection collapses two *fallback* targets onto the same extension/custom state, the run
  fails closed instead of silently assigning one id to both.
- The allocator works on the unique, sorted target identifiers, starting at
  `canonicalMaxId + 1 = 35,723` and ending at `524,287`, the largest destination id representable in
  the current 19-bit direct palette. The canonical-plus-fallback union of the current dataset ends at
  `507,953`; that is the dataset's last id, not a hard limit. It leaves no order-dependent gaps and
  throws `AllocationExhaustedException` explicitly if its capacity is exceeded.
- Final reports are checked for duplicate source ids, duplicate allocated ids, out-of-range
  allocations, exactly one non-alias owner per canonical id, alias ownership/identity, and
  reason/resolution consistency (winner and loser share the canonical id exactly when the alias is a
  `lossy collapse`).
  `MatchReport.aliasCount()` splits into `lossyAliasCount()` and `allocatedAliasCount()`.

## Results — vanilla data-generator fixture (empty allowlist)

| Origin | Count |
| --- | ---: |
| `OFFICIAL_EXACT` | 26,678 |
| `OFFICIAL_RECOVERED` | 0 |
| `OFFICIAL_RENAMED` | 6 |
| `OFFICIAL_LOSSY` | 0 |
| `VANILLA_EXTENSION` | 0 |
| `CUSTOM` | 0 |
| **Total** | **26,684** |

- Canonical ids claimed: **26,684** (no duplicates)
- Allocated extension/custom ids: **0**
- Aliases: **0**
- Degradation records: **0**
- The six renamed states are `minecraft:chain` → `minecraft:iron_chain`, canonical ids
  **9,980–9,985**, all `RENAME_EXACT`.

The vanilla fixture has no source-only properties, so omission is inert here.

Sample report: `docs/phase1-match-report.json` (five sample records per origin).

## Results — full NeoForge runtime (empty allowlist)

This is the Phase 1 baseline for the 507,747-state 1.21.1 runtime registry, with the bundled verified
defaults and an empty lossy allowlist:

| Origin | Count |
| --- | ---: |
| `OFFICIAL_EXACT` | 35,174 |
| `OFFICIAL_RECOVERED` | 336 |
| `OFFICIAL_RENAMED` | 6 |
| `OFFICIAL_LOSSY` | 0 |
| `VANILLA_EXTENSION` | 638 |
| `CUSTOM` | 471,593 |
| **Total** | **507,747** |

By `MatchMethod`:

| Method | Count |
| --- | ---: |
| `EXACT` | 35,174 |
| `DEFAULT_OMISSION` | 336 |
| `DEFAULT_PROJECTION` | 0 |
| `RENAME_EXACT` | 6 |
| `RENAME_DEFAULT` | 0 |
| `EXTENSION` | 638 |
| `CUSTOM` | 471,593 |

- All 336 `OFFICIAL_RECOVERED` states are `DEFAULT_OMISSION`; none is an ordinary projection.
- Omitted property instances: **337** across 336 states — `waterlogged` 280, `sporing` 52,
  `boiling` 3, `multiplayer_activated` 1, `multiplayer_placed` 1.
- Canonical ids claimed: **35,516**
- Allocated extension/custom ids: **472,231**, range **35,723–507,953**
- Unclaimed canonical ids: **207** (`note_block` 200, `test_block` 4, `golden_dandelion` 1,
  `potted_golden_dandelion` 1, `test_instance_block` 1)
- Aliases, degradation records and dropped properties: **0**

### Why the recovered states are exactly 336

The 19 source properties absent from the 26.3 schema occur on 678 property instances across the
runtime registry (head/skull `waterlogged`, vines `sporing`, cauldron `boiling`, spawner
`multiplayer_*`). Only instances whose value equals the verified source default are omitted: 339
property instances are at their defaults, but the spawner omits only when *both* multiplayer
properties match, giving 337 omitted instances over 336 states. Non-default values (for example
`waterlogged=true` on a head) remain extensions. This is the earlier expected 336 — it is a
property-of-the-modded-registry figure, not recoverable from the vanilla fixture alone.

## Tests

Run with JUnit 5 (90 tests, all passing):

- `CanonicalTableLoaderTest` — bundled counts/defaults, version/hash/count mismatches, duplicate
  ids/states, non-contiguous ids, missing/out-of-schema defaults.
- `SourceRegistryLoaderTest` — real registry counts, hash mismatch, runtime version guard.
- `MatchingPipelineTest` — exact, default recovery, exact > default, rename, default > rename,
  extension, custom, duplicate exact fail-closed, collision checks.
- `SourceDefaultsTest` — bundled provenance/hashes/counts, verified defaults for all 19
  extra-property pairs, wrong-version/hash/count rejection, and synthetic parsing.
- `DefaultOmissionTest` — verified-default omission, omission feeding ordinary filling, non-default
  and unknown properties staying extensions, disabled omission, separate reporting, omission staying
  `OFFICIAL_RECOVERED` while an allowlist is active, version guard, and deterministic repeated runs.
- `DefaultProjectionConflictTest` — non-injective default projection, lexicographic winner,
  allocated-alias accounting, input-order independence.
- `LossyProjectionTest` — source-property preservation, degradation records, canonical id usage,
  structural/unknown property rejection, declared-property and source-only checks, block scoping,
  custom-block rejection, malformed/version-mismatched allowlists falling back to empty, no silent
  drops, exact-over-lossy precedence, multiple lossy states sharing one canonical id, lossy alias
  ownership/validation, no extension allocation for lossy aliases, deterministic matching/reporting,
  and fail-closed over-aggressive projection.
- `ExtensionAllocatorTest` — deterministic order, no gaps, duplicate state deduplication, explicit
  capacity exhaustion, empty allocation, the current 472,231-allocation union endpoint (`507,953`),
  the next allocation (`507,954`), and the full 19-bit capacity (`488,565` allocations ending at
  `524,287`, with `488,566` failing).
- `RealRegistryMatchTest` — real 1.21.1 → 26.3 end-to-end counts and chain mappings.
- `NeoForgeRuntimeDumpIntegrityTest` — dump header, SHA-256, duplicate id/state, missing ids,
  malformed/duplicate properties, namespace and block counts, and empty-property parsing.
- `RealRuntimeRegistryTest` — loads all 507,747 states from the external NeoForge runtime dump and
  verifies metadata, contiguity, namespace/block counts, state uniqueness, and property totals;
  skipped with an explicit message when the dump is unavailable.
- `RealDefaultsMatchTest` — verifies every default against the runtime state at its recorded id,
  that the only source-only properties are the 19 known pairs (678 instances, 339 at defaults),
  the full 35,174 / 6 / 336 / 638 / 471,593 / 507,747 accounting and 337 omitted instances,
  preserved source properties, and deterministic repeated full runs.

Run the suite with `./gradlew :shared:test`. The test task uses a 2 GB heap because the full-runtime
tests load all 507,747 states; a JDK 25 toolchain is required, and both the runtime dump and the
bundled defaults must be present (the dump may be pointed at with
`-Dhydraulic.runtimeDump=...`).

## Files added or changed

Main:

- `shared/src/main/java/org/geysermc/hydraulic/blockstate/package-info.java`
- `.../BlockStateIdentifier.java`
- `.../SourceBlockState.java`
- `.../SourceBlockStateRegistry.java`
- `.../SourceRegistryMetadata.java`
- `.../TsvSourceBlockStateRegistry.java`
- `.../NeoForgeRuntimeDumpSourceRegistry.java`
- `.../SourceRegistryException.java`
- `.../CanonicalBlockState.java`
- `.../CanonicalBlockSchema.java`
- `.../CanonicalTable.java`
- `.../CanonicalTableMetadata.java`
- `.../CanonicalTableLoader.java`
- `.../CanonicalTableException.java`
- `.../BlockRenames.java`
- `.../StructuralProperties.java`
- `.../LossyProjectionAllowlist.java`
- `.../ProjectionResult.java`
- `.../AllowlistValidationException.java`
- `.../MatchOrigin.java`
- `.../MatchMethod.java`
- `.../MatchCandidate.java`
- `.../MatchPlan.java`
- `.../BlockStateMatcher.java`
- `.../MatchingGuard.java`
- `.../VersionMismatchException.java`
- `.../MatchRecord.java`
- `.../AliasRecord.java`
- `.../DegradationRecord.java`
- `.../ExtensionAllocator.java`
- `.../AllocationExhaustedException.java`
- `.../MatchReport.java`
- `.../OfflineMatchEngine.java`
- `.../SourceDefaults.java`
- `.../SourceDefaultsLoader.java`

Resources:

- `shared/src/main/resources/hydraulic/blockstate/canonical/blockstates_26_3.tsv.gz`
- `shared/src/main/resources/hydraulic/blockstate/canonical/defaults_26_3.tsv.gz`
- `shared/src/main/resources/hydraulic/blockstate/canonical/table_26_3.meta`
- `shared/src/main/resources/hydraulic/blockstate/allowlist_1_21_1.tsv`
- `shared/src/main/resources/hydraulic/blockstate/source/defaults_1_21_1.tsv`
- `shared/src/main/resources/hydraulic/blockstate/source/defaults_1_21_1.meta`

Tests:

- `shared/src/test/java/org/geysermc/hydraulic/blockstate/OfflineTestSupport.java`
- `.../CanonicalTableLoaderTest.java`
- `.../SourceRegistryLoaderTest.java`
- `.../MatchingPipelineTest.java`
- `.../DefaultOmissionTest.java`
- `.../SourceDefaultsTest.java`
- `.../DefaultProjectionConflictTest.java`
- `.../LossyProjectionTest.java`
- `.../ExtensionAllocatorTest.java`
- `.../RealRegistryMatchTest.java`
- `.../RealDefaultsMatchTest.java`
- `.../NeoForgeRuntimeDumpIntegrityTest.java`
- `.../RealRuntimeRegistryTest.java`

Other:

- `shared/build.gradle.kts` — JUnit 5 test dependencies, `useJUnitPlatform()`, platform launcher and
  2 GB test heap
- `D:\Repositories\blockstate-dump\src\main\java\dev\blockstatedump\BlockStateDump.java` — extended
  to export `blockstate-defaults.tsv` and `.meta` (outside this repository)
- `docs/phase1-match-report.json` — generated sample report
- `docs/phase1-offline-matcher.md` — this document

## Unresolved assumptions and limitations

1. **The 336 `OFFICIAL_RECOVERED` value is a property of the full modded runtime registry.** It is 0
   on the vanilla fixture and 336 on the 507,747-state NeoForge dump, all by verified default
   omission. Both values are asserted; neither is fabricated.
2. The committed source fixture is the **vanilla 1.21.1** registry. The full runtime registry is an
   external 68 MB generated artifact; the tests skip with an explicit message when it is absent.
3. `sporing` and `boiling` do not occur on the vanilla fixture's blocks, but they do occur on the
   full runtime registry (twisting/weeping vines and `water_cauldron`). They are recovered only by
   verified-default omission; the shipped lossy allowlist remains empty. The `26_40`/`26_50`
   Bedrock palettes were not independently checked.
4. No Bedrock palette property layer or Geyser registration is implemented in this phase. That is
   intentionally deferred; this package only emits canonical Java properties and source properties.
5. The repository declares `minecraft_version=26.3`, while the backport source is 1.21.1. The source
   version is supplied by the registry metadata and enforced by `MatchingGuard`; the canonical
   reference is independently validated by the table loader against `26.3`. Verified defaults are
   bound to the same source version and rejected on mismatch.
6. The allocator's upper bound is `524,287`, the 19-bit destination-ID compatibility ceiling. The
   current canonical-plus-fallback union ends at `507,953`; that value is the dataset's last id, not
   a protocol constant. Wider direct palettes (20–32 bits) are supported, so integration may raise
   the bound; palette width for Geyser must still be derived from the populated
   `BLOCK_STATES.size()`, not from a fixed value.
