# News Intelligence — technical audit, 2026-12-07 19:47 MSK

## Scope and repository baseline

Inspected the actual `main` ref and the current Kotlin sources. Baseline before this document-only commit:
`84b4e97733eb16500bfece5988adef48b6a07c2e`.

The preceding code changes are present in the branch:
- `ArticleRecord.updatedAt` exists.
- `RssIngestionAdapter` copies `ParsedFeedItem.updatedAt` into `ArticleRecord.updatedAt`.
- an ingestion regression test was committed in the preceding history.

This audit adds documentation only. No Kotlin implementation was changed in this cycle.

## Findings from current code

### 1. Timestamp propagation is fixed, but update semantics are incomplete

`RssFeedParser` now separates Atom `published` from `updated`. `RssIngestionAdapter` retains both values in `ArticleRecord`.

However, ingestion currently admits an item only when `publishedAt` exists and lies inside the report window. A previously published item updated during the window is excluded from the accepted article list as outside-window. This is safe against relabelling an old article as new, but it loses the opportunity to report a material update separately.

Decision:
- New-publication discovery is based on `publishedAt` and the half-open report window.
- Update discovery is a separate stream based on `updatedAt`, and only when a previous revision/checkpoint exists for comparison.
- `updatedAt` must never be substituted for missing `publishedAt`.
- An update is reportable only when a content/revision comparison identifies a material change; feed timestamp changes alone are not sufficient.
- Event time remains independent of publication and update time.

### 2. Timestamp provenance is still missing

`ArticleRecord` stores instants but does not state whether a timestamp came from RSS pubDate, Atom published, Atom updated, a Dublin Core element, an API field, or a fallback. The parser also maps a generic non-Atom `date` element to publication time; that mapping needs feed-format-specific validation before being treated as authoritative.

Decision: add a typed timestamp provenance and parse outcome (known, absent, malformed, ambiguous) before adding more feed formats. Preserve raw timestamp text for audit and parser regression tests, subject to size limits.

### 3. Deduplication is exact-only at present

`ArticleDeduplicator` compares canonical URL and exact `contentSha256`. The current ingestion hash is calculated from title plus description, not full article text. Cross-source exact matches are only syndicated-copy candidates. There is no fuzzy/translation-aware comparison in this code path.

Decision:
- keep exact URL and exact content matches as high-confidence deterministic signals;
- treat fuzzy, translated, or partial-copy matches as candidates, never automatic destructive merges;
- preserve every original article and revision;
- record match features, algorithm version, and reversible cluster membership;
- do not infer factual correctness or source independence from textual similarity.

### 4. Fact admission is not a fact-verification engine

`EvidenceRecord.scopeMatches` is a single Boolean. `FactAdmissionGate` accepts a claim marked `VERIFIED` when at least one linked supporting record has `scopeMatches=true`, a valid HTTP(S) URL, and no known scope-matching contradiction. It does not itself establish that the verification status was earned by an independent evidence policy, nor does it enforce independent-origin thresholds.

Decision:
- replace the Boolean with per-dimension comparisons: time, geography, population, quantity, unit, denominator, method, attribution and definition;
- distinguish `MATCH`, `MISMATCH`, `UNKNOWN`, and `NOT_APPLICABLE`;
- verification must be produced by a dedicated policy and retain its inputs, rule version, and explanation;
- admission remains a separate publication-safety gate;
- count independent origin groups, not URLs or outlet count;
- preserve contradictory evidence and block a definitive label when material unresolved contradictions exist.

### 5. Network boundary remains unsafe for production

The current adapter only parses the URL and permits both HTTP and HTTPS. It has no implemented allowlist, DNS/IP validation, connection pinning, redirect policy, response-size/time limits, or transport implementation. The comment explicitly leaves network policy to the caller.

Decision: do not connect arbitrary feeds to this adapter in production until a transport enforces HTTPS policy, exact host allowlisting, public IPv4/IPv6 validation, DNS pinning to the actual connection, revalidation on every redirect, and bounded compressed/decompressed response sizes and timeouts. Prefer a fixed source registry over user-supplied arbitrary URLs.

## Source/API review

- NewsAPI Everything is an article-discovery API with date/domain/language filters and pagination. Its documentation says returned `content`, when present, is truncated to 200 characters; it is not a full-text evidence source. API key and plan limits must be handled explicitly.
- Google Fact Check Tools `claims.search` searches the existing fact-check corpus. It is a discovery of prior reviews, not a universal verifier; no result is not evidence that a claim is true. API key setup and quota/error handling are required.
- GDELT DOC 2.0 is suitable for discovery and media-coverage analysis, but must be treated as a best-effort query endpoint with rate-limit handling, cache, content-type validation and bounded backoff. The 15-minute bulk export path is a separate candidate for recovery/backfill, not proof that all news coverage is complete.
- Official/source documents and direct statements remain necessary for claim-specific evidence. Aggregators are discovery inputs, not evidence authority by themselves.

## Report contract at 06:00 Europe/Moscow

Use the half-open interval `[D-1 06:00, D 06:00)` in `Europe/Moscow`, with stored instants in UTC. Persist the exact local window and resolved UTC bounds in each run manifest.

The report must distinguish:
1. events that occurred during the window;
2. articles first published during the window;
3. material updates to older articles during the window;
4. statements made during the window;
5. late-arriving records and collection failures.

Do not silently expand the window to compensate for outages. Publish an explicit coverage manifest: expected/available sources, fetched feeds, failed feeds, article counts, duplicate candidates, unknown timestamps, parser versions, evidence-policy version, and generation time. If minimum coverage or evidence criteria are not met, mark the report incomplete rather than implying completeness.

Editorial/political analysis must separate documented acts and records, attributed statements, media framing, analysis/inference, and unknowns. Do not infer hidden motives. Do not convert the number of outlets repeating one wire story into independent corroboration.

## Open issues and risks

- no production HTTP transport or SSRF-safe source registry;
- no typed timestamp provenance or material-update stream;
- no persistent revision/sighting/checkpoint store;
- no transactional checkpoint advancement or replay/backfill protocol;
- no full-text/near-duplicate/translation-aware candidate matching;
- no per-dimension ClaimScope policy or enforceable independent-origin threshold;
- no report scheduler, run manifest persistence, or 06:00 delivery path;
- source coverage, licensing, language coverage, quotas and retention policy remain to be verified for each selected publisher/API.

## Next implementation stage

Implement the persistence boundary before broadening source ingestion:
1. define `ArticleRevision`, `SourceSighting`, `FeedCheckpoint`, and `CollectionRun`;
2. store immutable raw observations separately from normalized article/revision records;
3. commit article/revision/sighting and checkpoint advancement atomically;
4. advance a checkpoint only after all corresponding records are durably committed;
5. make replay idempotent and preserve late arrivals;
6. add failure-injection tests for database interruption, duplicate replay, changed article revision, partial feed failure, and checkpoint rollback.

In parallel, specify typed timestamp provenance and the separate update-discovery query. Do not implement semantic merging or mark claims VERIFIED until the ClaimScope and independent-evidence policy is executable and tested.

## Verification status

At audit time, the current `main` head before this documentation commit was `84b4e97733eb16500bfece5988adef48b6a07c2e`. Its GitHub Actions run 47857631600 completed successfully: isolated News Core tests, Coordinator unit tests, Debug APK build, and Compose preview generation all succeeded. The run uploaded `Jarvis-0.5-debug` and `Jarvis-0.5-visual-previews` artifacts.

This CI result covers the code in that head. It does not mean News Intelligence is a production-running service; collection, persistence, fact verification, scheduling and 06:00 delivery remain unimplemented.
