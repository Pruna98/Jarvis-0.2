# News Intelligence — technical audit 2026-12-07 16:47 MSK

Status: implementation correction committed; CI run is in progress at the time of this audit.

## Verified implementation finding

The RSS/Atom parser previously treated Atom `updated` as a fallback for `publishedAt`. RFC 4287 defines `published` as the instant associated with an early lifecycle event (typically initial creation/availability), while `updated` is the latest significant modification. These are not interchangeable.

## Change made

Commit `9e36cbd092034b26ee924316d6628c43f3dd3076`:
- `ParsedFeedItem` now carries separate nullable `publishedAt` and `updatedAt`.
- Atom `published` populates publication time only.
- Atom `updated` populates update time only.
- An Atom entry with only `updated` remains publication-time UNKNOWN and is not admitted into the publication-based 24-hour window by the current ingestion adapter.
- Tests cover both timestamps and an old entry updated today.

RDF `dc:date` remains accepted as a publication-date candidate for compatibility, but its semantic provenance is not yet represented in the model. This needs a typed timestamp-origin field before the source registry is considered complete.

## 24-hour report contract

Use the half-open interval [D-1 06:00 Europe/Moscow, D 06:00 Europe/Moscow). Store instants in UTC. Keep event time, statement time, publication time, update time and retrieval time separate. Never infer a missing publication time from update time or retrieval time. Late-arriving items retain their source publication time and are marked late; they do not move the report window.

## Source/API findings

- Atom semantics are defined by RFC 4287 sections 4.2.9 and 4.2.15.
- GDELT DOC 2.0 is a discovery/search surface, not a fact-verification service. A recent third-party technical probe reports throttling and inconsistent response behavior; do not make DOC the only ingestion path.
- Evaluate GDELT bulk 15-minute exports as a more suitable backfill/coverage path, with checksum, manifest and completeness checks. Treat this as a candidate requiring a prototype, not an already integrated source.
- On HTTP 429, use bounded exponential backoff with jitter, cache queries and cap request concurrency. Do not assume Retry-After is always present.
- NewsAPI remains an auxiliary discovery adapter; truncated article text is insufficient for full claim verification.
- Google Fact Check search is a lookup of existing fact-checks, not universal truth adjudication.

## Accepted decisions

1. Publication and update timestamps are distinct fields.
2. Missing publication time is UNKNOWN, not a timestamp synthesized from updated/fetched time.
3. Event time, statement time and publication time are distinct.
4. Report window is fixed and half-open; collection lag is reported separately.
5. Syndicated copies remain separate observations but do not count as independent editorial origins.
6. Contradictions and provenance uncertainty remain visible in the evidence ledger.
7. News Intelligence remains isolated from private Jarvis archive and microphone data.

## Open issues and risks

- `ClaimScope` and versioned claim-type policies are still specification-only.
- RSS/Atom date provenance is not typed; generic RDF `dc:date` semantics can vary.
- Full-text retrieval and revision history are not implemented.
- Cross-source semantic deduplication and event clustering are incomplete.
- Secure HTTP transport with DNS/IP pinning, redirect validation and decompression limits is not implemented.
- GDELT DOC availability/rate behavior is variable; bulk path has not been prototyped.
- Persistent transactional storage, source registry, checkpointing and 06:00 scheduler are not implemented.
- No end-to-end report generation has been demonstrated.

## Next implementation stage

Implement pure Kotlin `ClaimScope`, `ScopeAssessment` and versioned `ClaimVerificationPolicy` in `news-core`, without network/database dependencies. Add negative tests for date-window mismatch, denominator mismatch, unknown precision, unknown origin, syndicated copies, shared primary documents, and material contradictions. Then run News Core, Coordinator, Android unit tests and APK build. Only after these policy tests pass should the team proceed to source registry and transactional persistence.
