# News Intelligence — implementation audit 2026-12-07 17:40 MSK

Status: repository inspection and design update. No Kotlin code changed in this audit.

## Repository state checked

- Branch: main
- HEAD: 2a39d3f78b0a5cd4fc9b553c32d103653195c45e
- Latest observed workflow run: 47834576935, run 354, conclusion success.
- The successful workflow belongs to HEAD 2a39d3f; it confirms the configured CI workflow for that commit, not a production end-to-end news collection run.

## New integration gap found after the Atom timestamp correction

The parser now exposes separate nullable `publishedAt` and `updatedAt` on `ParsedFeedItem`. However:

1. `ArticleRecord` has `publishedAt`, `fetchedAt`, and `eventTime`, but no `updatedAt` or timestamp provenance.
2. `RssIngestionAdapter` reads `item.publishedAt` for the report-window decision, which is correct, but does not propagate `item.updatedAt` into the stored record.
3. Therefore, the distinction exists at parser output but is lost at the domain-record boundary. The system cannot later distinguish an unchanged old article from one materially updated during the reporting window.
4. RDF `dc:date` is currently read through a generic child-name lookup and treated as `publishedAt`; its provenance/semantics are not represented.
5. The current record has `eventTime` but no separate `statementTime`; the timestamp contract is not yet fully represented in the persisted domain model.

This is an integration gap, not a reason to use `updatedAt` as a substitute for `publishedAt`.

## Required design correction

Introduce a typed timestamp model before persistence:

- `PublicationTimestamp(value, precision, sourceField, sourceTimezone, confidence)`
- `UpdateTimestamp(value, precision, sourceField, sourceTimezone)`
- `EventTime` as an interval or explicitly unknown value
- `StatementTime` as a separate value
- `FetchedAt` as the collector's UTC instant

At minimum, `ArticleRecord` must preserve nullable `updatedAt` and the origin of each parsed timestamp. Unknown values must remain unknown. Do not silently interpret date-only values as midnight UTC. Do not infer publication time from update or retrieval time.

The report pipeline should classify records separately:
- newly published in the 24-hour window;
- materially updated in the window, originally published earlier;
- event occurred in the window but publication time is outside/unknown;
- late-arriving observation;
- publication time unknown.

Only the first class belongs in the default "new publications" count. Updated older stories may appear in a clearly labelled update section and must not be counted as new stories.

## Additional implementation findings

### Deduplication

- `ArticleDeduplicator` matches canonical URL, same-source content hash, and exact cross-source content hash.
- It does not yet implement near-duplicate text detection, revision identity, translation detection, or event clustering.
- Cross-source exact-hash matches are candidates, not proof of syndication or common editorial origin.
- Preserve all source sightings; do not delete duplicate observations.

### Evidence and admission

- `SourceLineageResolver` returns UNKNOWN when either declared origin group is missing. This conservative result should remain.
- `FactAdmissionGate` currently admits a VERIFIED claim when at least one linked, scope-matching supporting evidence item with an HTTP(S) URL exists and no in-scope contradiction is present.
- The gate does not enforce independent-source thresholds, claim-type-specific primary-source requirements, evidence revision immutability, or typed multi-dimensional scope assessments.
- Therefore VERIFIED must not be assigned by the gate itself. Verification must be produced upstream by a versioned policy engine; admission only checks structural invariants.

### Source/API architecture

- GDELT DOC remains discovery, not fact verification; do not make it the sole collection path.
- Prototype GDELT bulk ingestion separately and verify manifest continuity, checksums, missing intervals and late files before relying on it.
- NewsAPI is auxiliary discovery; truncated descriptions are not enough for full-text claim verification.
- Google Fact Check search finds existing fact checks only; no result is not evidence of truth.
- Every external adapter needs per-source quotas, caching, bounded retry with jitter, explicit 429/5xx handling, and a completeness ledger.

## Accepted decisions

1. Preserve publication and update timestamps end-to-end, not only in the parser.
2. Keep publication time, update time, event time, statement time and fetch time separate.
3. Never count an updated old article as a new publication.
4. Preserve timestamp precision and provenance; do not fabricate timezone or precision.
5. Keep story identity, event identity, article revision and source sighting as separate concepts.
6. Treat deduplication as clustering metadata; never delete source observations.
7. Keep verification and report admission as separate decisions.
8. Unknown lineage contributes no independent-source count.
9. Preserve contradictions and report incomplete source coverage.
10. Keep News Intelligence isolated from Jarvis private archive and microphone data.

## Open risks

- No secure HTTP transport with DNS/IP pinning, redirect validation and decompression limits.
- No persistent transactional storage, source registry, checkpointing or completeness ledger.
- No full-text retrieval/revision capture with immutable content hashes.
- No semantic cross-source deduplication or event clustering.
- ClaimScope and claim-type policies remain design-only.
- No scheduler or demonstrated 06:00 report-generation pipeline.
- No end-to-end test from external source through evidence graph to final report.

## Next concrete implementation stage

First close the timestamp domain-boundary gap:

1. Extend the domain record with nullable `updatedAt` and typed timestamp provenance/precision.
2. Propagate parser timestamps through `RssIngestionAdapter` without changing the existing publication-window rule.
3. Add a deterministic publication/update classifier.
4. Add tests for old articles updated today, new articles with both timestamps, missing publication time, date-only timestamps, RDF date provenance, and late retrieval.
5. Audit all `ArticleRecord` constructors and serialization/persistence call sites for compatibility.
6. Run News Core tests, Coordinator tests, Android unit tests and APK build.

After this correction is green, implement ClaimScope and versioned ClaimVerificationPolicy. Do not proceed to production source onboarding or claim that 06:00 reporting is operational before an end-to-end run demonstrates it.
