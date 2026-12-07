# News Intelligence — technical audit, 2026-12-07 18:42 MSK

## Repository baseline and integrity

The verified `main` head before this cycle was `64841b1bd7ddcddb57b1ecb759a516af46e2d9d3`. Several later commit identifiers mentioned in earlier chat reports were not present at the branch head during this inspection; they were not treated as repository state. The current changes in this cycle are committed and the branch head was re-read after each update.

## Implemented in this cycle

Commit `e54dc7ea828751eff8d898760706b8399a9565cc`:
- Added nullable `updatedAt: Instant?` to `ArticleRecord`, appended with a default to preserve existing Kotlin call sites.
- Passed `ParsedFeedItem.updatedAt` through `RssIngestionAdapter`.
- Added assertions for publication and update timestamps in the ingestion test.

Commit `1b4280d5ed9e1dd5e197d85951380fb6f8f5bdfc`:
- Added an Atom integration regression test proving that a 2020 `published` timestamp and a 2026 `updated` timestamp remain distinct after ingestion.
- Re-read Models.kt, RssIngestionAdapter.kt and the test from main; verified that all three changes are present.

These changes do not yet define the policy for whether an updated old article should be shown in the current report. They only preserve the data needed to make that decision.

## Verified code limitations

- `ArticleRecord` now preserves `publishedAt`, `updatedAt`, `fetchedAt`; it still has no typed provenance/precision for timestamps.
- `RssIngestionAdapter` filters by `publishedAt` only. An Atom entry with no `published` but a valid `updated` is excluded as having no publication date; this is intentional until a separately reviewed update-only policy exists.
- `ArticleDeduplicator` and `SourceLineageResolver` exist, but this audit has not established a complete persistent, cross-run event-clustering pipeline.
- `EvidenceRecord.scopeMatches` remains a Boolean rather than dimensioned scope results.
- `FactAdmissionGate` checks status, linked evidence, URL shape and relevant contradictions. It does not evaluate editorial independence or establish truth; origin group metadata is not sufficient by itself to prove independence.
- Feed URL syntax validation is not a production SSRF defense. The network client must enforce an allowlist, resolve and validate all destination addresses, connect to the validated address while preserving TLS hostname verification, and revalidate every redirect.

## Source/API assessment

- GDELT DOC 2.0 is a discovery and media-coverage signal, not proof. A current third-party API guide reports rate limiting without a published numeric quota and recommends checking status/content type, caching and backing off on 429. Treat this as operational observation, not an SLA: https://gdeltcloud.com/gdelt-api
- NewsAPI Everything is a discovery adapter with date, domain, language and pagination parameters; API key and plan limits apply. It must not be the only source of article text: https://newsapi.org/docs/endpoints/everything
- Google Fact Check Tools searches already reviewed claims; absence of a match is not verification: https://developers.google.com/fact-check/tools/api/reference/rest/v1alpha1/claims/search
- Atom semantics distinguish `published` from `updated`; updated is the latest significant modification, not a substitute for publication time: https://www.rfc-editor.org/rfc/rfc4287
- SSRF requirements must include exact allowlisting, IP validation and connection pinning; DNS validation followed by a second unchecked resolution is vulnerable: https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html

## Decisions

1. The 06:00 Moscow report window is half-open: [previous day 06:00, report day 06:00), using Europe/Moscow.
2. Keep publication, update, event, statement and fetch timestamps distinct.
3. An old article updated during the window is an update to an existing story, not automatically a newly published story or new event.
4. Unknown publication time is not inferred from update time or fetch time.
5. Keep original articles/revisions and source sightings; deduplication creates reversible relationships and never deletes source records.
6. Reprints sharing a declared origin are one known editorial lineage, not independent confirmations. Unknown lineage is not assumed independent.
7. Claim verification is separate from report admission. A gate must not turn a single supporting URL into a truth determination.
8. Preserve contradictory evidence and report source coverage gaps.
9. Keep the personal archive and microphone data outside News Intelligence.

## Unresolved risks

- No production-safe HTTP transport or persistent feed checkpoint store.
- No typed timestamp provenance or precision; publisher timestamps may be malformed or misleading.
- No robust full-text/translation-aware cross-source deduplication.
- No complete event cluster and claim-specific evidence graph.
- Existing evidence scope is a Boolean; time, geography, population, quantity, units and methodology need independent comparison.
- GDELT availability/rate limits and NewsAPI plan quotas require runtime backoff, caching and observability.
- No end-to-end scheduler/report run at 06:00 has been demonstrated.

## Next implementation stage

1. Introduce timestamp provenance (feed field, parsed value, parser status, fetchedAt) without changing the report-window rule.
2. Define explicit classification: new publication, material update to prior article, event in window, late-arriving article, unknown publication time.
3. Persist article revisions and source sightings transactionally with per-feed checkpoints; advance a checkpoint only after the batch is durably committed.
4. Add ClaimScope dimensions and replace Boolean scope matching with per-dimension MATCH/MISMATCH/UNKNOWN/NOT_APPLICABLE results.
5. Add negative tests for old Atom entries updated today, missing publication dates, contradictory quantities, different population/time scopes and common wire-origin reprints.
6. Only then implement production HTTP transport and source registry.

## CI status

The workflow for the intermediate commit `356189cc60b269c94219d804f02bd38db2a19e9a` was observed in progress. No successful workflow run for the final branch head `1b4280d5ed9e1dd5e197d85951380fb6f8f5bdfc` was confirmed at audit time. Do not treat this change as CI-verified until that exact SHA passes.
