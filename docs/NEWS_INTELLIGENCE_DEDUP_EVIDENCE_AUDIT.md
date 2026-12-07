# News Intelligence — deduplication and evidence audit

Review date: 2026-12-07
Reviewed branch: main
Reviewed baseline: e1be5557619144c9fb23e129b802b48ea2c8edce

Status: design/audit record only. This document does not implement code, connect live feeds, or certify source coverage.

## 1. Confirmed current code shape

Reviewed:
- `NewsSource`, `ArticleRecord`, `ClaimRecord`, `EvidenceRecord`, `EvidenceRole`, `VerificationStatus` in `news-core/.../Models.kt`.
- `RssIngestionAdapter`, `CanonicalUrl`, `ContentFingerprint`, `ReportWindow`.

Confirmed capabilities:
- ReportWindow represents a half-open interval and derives the daily 06:00 boundary with `Europe/Moscow`.
- RSS ingestion parses publication time and filters records against the supplied interval.
- CanonicalUrl removes a limited set of tracking parameters.
- SHA-256 fingerprints are generated for title + description.
- Evidence roles distinguish SUPPORTS, CONTRADICTS and CONTEXT_ONLY.
- Verification status vocabulary includes VERIFIED, PARTIALLY_VERIFIED, ATTRIBUTED_CLAIM, CONTRADICTED, UNVERIFIED and REFUTED.

Important limitations:
- URL duplicate detection currently uses an in-memory set local to one ingestion call. It does not deduplicate across feeds or runs.
- The generated article ID is source-specific (source ID + canonical URL). It intentionally cannot identify the same syndicated story across different source IDs.
- The content fingerprint is currently calculated from title and description only; it is not yet a full-body fingerprint or a near-duplicate detector.
- The fingerprint is stored but is not used by the adapter to merge records.
- There is no persisted source-sighting relation, story-cluster relation, event-cluster relation or editorial-origin registry in the inspected model.
- ClaimRecord stores normalized text and evidence IDs but does not yet expose structured subject/predicate/object, units, population, geographic scope, event time or attribution fields.
- EvidenceRecord has a source origin group field and a scopeMatches boolean, but does not preserve a structured excerpt, publication/update timestamps, evidence capture time, locator within the source, or a method/version for claim extraction.
- A boolean scopeMatches is insufficient for explaining *why* two items do or do not match in time, geography, population, units and definition.
- No production persistence or transaction semantics were confirmed in the inspected files.

## 2. Required record separation

Do not collapse these entities into one article row:

1. **ArticleRevision** — one captured version of a source item; immutable after capture. Fields: articleRevisionId, sourceId, canonicalUrl, originalUrl, title, bodyHash, titleHash, language, publishedAt, updatedAt, fetchedAt, rawSnapshotHash, parserVersion.
2. **SourceSighting** — a source's observation of an article revision. Fields: sourceId, articleRevisionId, feedRunId, firstSeenAt, lastSeenAt, sourceItemId, declaredOriginGroupId.
3. **StoryCluster** — a set of article revisions covering the same reported story. Keep cluster membership explainable and reversible.
4. **EventCluster** — one real-world event or continuing development; distinct from a story cluster. One event can have multiple story clusters and vice versa.
5. **Claim** — one atomic proposition with subject, predicate, object/value, event time, place, population/scope, units/definition, attribution, modality and extraction provenance.
6. **EvidenceLink** — a typed relation from one claim to one immutable article revision or primary document: SUPPORTS, CONTRADICTS or CONTEXT_ONLY, with excerpt hash, locator, captured time, source role, scope comparison and rationale.

The source registry must model both publisher identity and editorial origin. A publisher may syndicate a wire; multiple publishers may share one editorial origin; a publisher may also publish original reporting. Store provenance per item where possible rather than assuming a publisher has one fixed origin for all content.

## 3. Deterministic deduplication order

Apply the following stages, preserving every original record and all decisions:

A. **Exact canonical URL**
- Normalize scheme/host case, default ports, dot segments and known tracking parameters only.
- Do not reorder arbitrary query parameters, remove unknown parameters, or strip path components.
- Keep the original URL and the normalization policy version.
- URL equality is a duplicate candidate, not proof that two revisions have identical content.

B. **Exact content hash**
- Hash normalized extracted main text, not only title/description.
- Keep a separate title hash and normalized-text hash.
- Normalization may standardize Unicode and whitespace but must not remove negation, numbers, dates, units, named entities or attribution.
- Identical content across distinct domains creates one content cluster with multiple source sightings; it does not create multiple independent confirmations.

C. **Near-duplicate candidate**
- Use a deterministic text similarity method (e.g. token shingles + MinHash/SimHash) to find candidates.
- Compare language-aware normalized text and title separately.
- Thresholds are versioned and calibrated on a labelled test corpus. Do not treat a similarity score as a merge verdict.
- Human-review or conservative auto-cluster rules are required for borderline cases, translated copies, partial quotations and live-updating articles.
- Preserve a merge/split audit trail and allow cluster membership to be corrected.

D. **Syndication and editorial origin**
- Detect known wire attribution, canonical source references and repeated text fingerprints.
- Count independent editorial origins, not the number of URLs, domains, or social reposts.
- If origin cannot be established, mark independence UNKNOWN; do not assume independence.

## 4. Claim-level cross-checking

Each evidence link must be compared on dimensions:
- temporal scope (event period and publication period);
- geographic scope;
- population/sample;
- quantity and unit;
- definition and methodology;
- directness (primary record, eyewitness/direct reporting, secondary report, commentary);
- attribution (who asserts the proposition);
- version/correction state.

Do not use a single scalar confidence score as a substitute for these dimensions. If a summary score is later exposed, retain its inputs, policy version and explanation.

Verification labels:
- VERIFIED: admitted, scope-matched evidence reaches a documented claim-type-specific rule; retain evidence links and rule ID.
- PARTIALLY_VERIFIED: only a subset or narrower formulation is supported.
- ATTRIBUTED_CLAIM: accurately reports that a named actor/source made a statement, without asserting the statement's content as true.
- CONTRADICTED: admissible evidence conflicts with the proposition, but the exact proposition or scope is not conclusively resolved.
- REFUTED: affirmative, scope-matched evidence establishes that the proposition is false.
- UNVERIFIED: evidence is insufficient, unavailable or not comparable.

Absence of evidence, lack of a Google Fact Check match, and repetition by many outlets must never independently produce VERIFIED or REFUTED.

## 5. Journalism and political-analysis separation

Produce distinct layers:
1. **Observed record** — dated actions, published documents, direct statements and independently established events.
2. **Attributed positions** — what named institutions, officials, parties, journalists or experts say; preserve exact attribution.
3. **Media framing** — compare headline language, emphasis, omitted context and source selection without claiming hidden intent.
4. **Analytical implications** — explicitly labelled reasoning derived from stated premises; include alternatives and uncertainty.
5. **Unknowns** — missing documents, conflicting figures, unconfirmed attribution and unverified claims.

Do not infer hidden motives, psychological states or private intentions. Do not rank political actors or present editorial preference as factual analysis. Compare documented policies/actions and their measurable effects only where the data and population are specified.

## 6. 06:00 report run and quality gate

For report date D, compute:
- endExclusive = D at 06:00 in `Europe/Moscow`;
- startInclusive = endExclusive minus 24 hours;
- all stored instants UTC;
- interval semantics: start inclusive, end exclusive.

Persist an immutable run manifest:
- reportRunId, windowStart, windowEnd, timezone ID;
- sourceRegistryVersion, parserVersion, dedupPolicyVersion, claimExtractionVersion, verificationPolicyVersion;
- expected sources, attempted sources, successful/failed/stale sources;
- article revisions captured, duplicate clusters, claims evaluated, evidence links by role;
- unresolved claims and known coverage gaps;
- generation time, model/prompt versions and report revision.

A source failure must not advance its successful checkpoint. A late run retains the original window and is marked delayed/partial. A report may be published with gaps, but must never imply complete coverage when expected source families failed.

## 7. Next implementation sequence

1. Add persistence-independent domain types for ArticleRevision, SourceSighting, StoryCluster, EventCluster and structured Claim/EvidenceLink; add schema/serialization tests.
2. Implement cross-feed exact canonical URL and full-text hash candidate indexing without destructive merge.
3. Add a versioned near-duplicate candidate detector and labelled fixtures for wire syndication, translated copies, updated articles and partial quotes.
4. Add origin-group resolution and tests proving that multiple syndicated domains count as one origin.
5. Add claim-scope comparison with explicit per-dimension outcomes rather than a single boolean.
6. Only after domain tests pass, design transactional persistence and checkpoint semantics.
7. Integrate with the secured fetch client only after its DNS pinning, redirect and resource-limit gates pass.

## 8. Acceptance criteria

- Reprocessing the same source run is idempotent.
- Same story copied by several publishers preserves all sightings but does not inflate independent-source count.
- An updated article creates a new revision and retains the old snapshot.
- Near-duplicate suggestions are explainable and reversible.
- Unknown editorial origin remains UNKNOWN.
- Evidence scope mismatches are visible per dimension.
- Contradictory evidence is retained.
- A failed source fetch never advances its checkpoint.
- Fixed-window report manifests can be reproduced and show coverage gaps.

## 9. External references checked 2026-12-07

- OWASP SSRF Prevention Cheat Sheet: https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html
- GDELT data and API overview: https://gdeltproject.org/data.html
- NewsAPI Everything endpoint: https://newsapi.org/docs/endpoints/everything
- Google Fact Check Tools claims.search: https://developers.google.com/fact-check/tools/api/reference/rest/v1alpha1/claims/search

Provider notes checked against current documentation:
- NewsAPI supports `from`, `to`, `language`, `domains`, `page` and `pageSize` (maximum 100); article `content` is truncated to 200 characters where present. It is discovery-only for this architecture.
- GDELT offers live APIs and datasets; availability/limits differ by endpoint. Treat it as discovery and media-coverage context, not independent fact confirmation. Check response content type and rate limits; cache and back off.
- Google Fact Check claims.search searches previously fact-checked claims. Its result set is not universal and no match is not evidence of truth.

## 10. Explicit non-claims

This audit did not implement domain types, database tables, deduplication, a claim verifier, network fetching, a source registry, a scheduler or the 06:00 publisher. It did not validate live feed completeness or run a production news cycle.
