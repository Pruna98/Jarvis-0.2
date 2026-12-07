# News Intelligence — architecture decisions

Status: design baseline, not a claim that the full subsystem is implemented.
Repository baseline reviewed: `main` at `8c387dc690fc788f4c6ff0620f178f6f8917832f`.
Review date: 2026-12-07.

## 1. Product contract

- Produce one concise Russian-language briefing at 06:00 Europe/Moscow.
- The briefing covers the half-open interval [previous day 06:00:00, current day 06:00:00) in Europe/Moscow. Store all instants in UTC; derive the interval from the IANA zone `Europe/Moscow`, never from a hard-coded UTC offset.
- Late or failed runs must retain the intended cutoff and publish a delayed/partial report with an explicit coverage warning. Never silently shift the window.
- Separate publication time, last-updated time, event time and ingestion time. Do not treat them as interchangeable.
- News Intelligence processes public news and public-source metadata only. It has no read path into Jarvis personal archive, microphone recordings, contacts, private messages or location history.

## 2. Pipeline

1. **Schedule and snapshot** — create an immutable report-run record with window start/end, run ID, source-registry version and cutoff. Run collection before 06:00 with bounded retries; finalize at 06:00.
2. **Discover** — poll curated RSS/Atom feeds and official institutional release feeds. Use an aggregator/search API only as a discovery supplement, not as the sole source of truth.
3. **Fetch safely** — enforce HTTPS where available, exact host allowlists, DNS resolution checks against loopback/private/link-local/multicast/reserved ranges, redirect revalidation on every hop, small redirect cap, connection/read deadlines, response byte cap, content-type validation and bounded concurrency. Do not fetch arbitrary URLs extracted from article bodies. Reject user-info URLs and non-HTTP(S) schemes. Never put API secrets in the Android APK.
4. **Parse and normalize** — preserve raw source metadata and original URL; parse RSS 2.0, RDF RSS 1.0 and Atom. Normalize language, timestamps, publisher, author, title and description. Keep unknown timestamps unknown; do not invent dates.
5. **Deduplicate** — first canonical URL (remove known tracking parameters only), then exact normalized-content hash, then near-duplicate candidate matching (title/body shingling or SimHash) with a reviewable similarity threshold. Preserve all source sightings and original URLs. Syndicated copies form one story cluster, not multiple independent confirmations.
6. **Cluster events and extract claims** — identify event clusters separately from individual articles. Break prose into atomic, attributable claims; each claim stores subject, predicate, object, event time, place, scope, units, attribution and uncertainty.
7. **Verify** — build an evidence graph linking claim IDs to source records with SUPPORTS, CONTRADICTS or CONTEXT_ONLY roles. Require scope/time/place agreement. Count independent editorial origins, not URL count or repost count. Primary documents and direct records are preferred for claims they directly establish. Preserve conflicting evidence.
8. **Analyze** — perform a factual chronology and a separate media-framing comparison. Political analysis describes documented actions, statements, policy text, institutional context and attributed interpretations. Do not infer hidden motives, present editorial opinion as fact, or rank political actors. Mark descriptive fact, attributed claim, analysis and uncertainty separately.
9. **Synthesize** — select stories by verified consequence, scale, novelty and relevance, not by raw mention volume alone. Produce a short lead, key developments, what is confirmed, what remains disputed/unknown, and source links. If evidence is weak, say so and omit unsupported conclusions.
10. **Publish and audit** — persist report, evidence links, source coverage, rejected records, failures, model/prompt versions and a reproducibility manifest. A report is immutable after publication; corrections create a new revision with an audit trail.

## 3. Source strategy

### Tier A — primary records
Government and regulator releases, court and parliamentary documents, election commissions, central banks/statistical agencies, emergency services, company filings, official datasets and direct statements/transcripts. These establish what an institution published or officially recorded, not necessarily whether every assertion in it is true.

### Tier B — independent editorial reporting
Established wire services, public broadcasters and national/regional newsrooms with named editorial responsibility, corrections policy and traceable authorship. Build geographic and language diversity into the registry; do not assume multiple outlets are independent when they share a wire or owner.

### Tier C — specialist and local reporting
Local outlets, sector publications, academic/expert institutions and NGOs. Use when they have direct access or domain expertise; record the limits of their remit.

### Discovery and verification supplements
- **GDELT DOC 2.0**: broad multilingual discovery and coverage-volume/context exploration. It is not a verification authority and its monitored corpus is not complete. Apply conservative request pacing, cache responses and handle HTTP 429 or non-JSON error bodies.
- **Google Fact Check Tools Claim Search API**: search already-reviewed claims. A matching fact-check is one evidence item with publisher, date, exact claim and scope; absence of a match is not evidence that a claim is true.
- **NewsAPI Everything**: optional discovery connector only. Its documentation requires an API key, supports time/domain/language filters and paging, but article content is truncated to 200 characters where available. Do not rely on it for full-text analysis or completeness; check plan/licensing before production.
- **Media Cloud**: keep as a research candidate only until current API access, credentials, rate limits, collection coverage and terms are confirmed.

Maintain a versioned source registry with canonical domain, feed/API endpoint, language, geography, topic remit, source ownership/origin group, source type, access/usage terms, expected cadence, last successful fetch and health state. No static universal trust score: source reliability is claim- and subject-specific.

## 4. Verification and deduplication rules

- A story cluster is not a fact. Each factual statement is assessed independently.
- Independent confirmation requires independent reporting or a separate primary record. Syndication, shared wire copy, press-release rewrites and identical quotations do not add independent weight.
- Evidence must match the claim's time, geography, population, units and definition. A statistic from another period or population is not direct corroboration.
- A claim can be VERIFIED only when admissible, scope-matched evidence establishes it to the configured standard; otherwise use PARTIALLY_VERIFIED, ATTRIBUTED_CLAIM, CONTRADICTED or UNVERIFIED. REFUTED requires affirmative contradictory evidence, not merely absence of support.
- Keep contradictory evidence visible. Do not average incompatible figures; explain differences in methodology or scope.
- Record correction/deletion signals and re-fetch changed source items. Never overwrite historical snapshots without audit history.

## 5. Output contract at 06:00 MSK

Recommended compact structure:
1. **Главное за 24 часа** — up to five high-significance event clusters.
2. **Подтверждено** — atomic claims with independent-source count and primary-source links.
3. **Спорно / пока не подтверждено** — disputed claims and missing evidence.
4. **Контекст и последствия** — explicitly labeled analysis, with factual premises cited.
5. **Покрытие** — feeds checked/failed, time-window coverage, stale sources and known blind spots.

Every item carries publication time, event-time qualifier where known, source links and verification label. If the run misses a source family or API, disclose it. No fabricated certainty and no forced filler when the 24-hour window is quiet.

## 6. Security and privacy boundaries

- Curated feeds only; no arbitrary URL fetching.
- Egress allowlist and DNS/IP checks must be implemented in the actual network client, not only in a URL validator.
- Revalidate redirects and DNS on each hop; reject private, loopback, link-local, multicast, reserved and IPv4-mapped IPv6 destinations.
- Bound response bytes, decompressed bytes, parser depth/records, timeouts, redirects and concurrency. Treat HTML, XML and article text as untrusted input.
- Store API credentials server-side or in an appropriate secret store; never commit them or embed them in APK resources/BuildConfig.
- Public-news pipeline must not access the user's private Jarvis archive. Cloud LLM requests receive only public article excerpts and the minimum necessary claim context. No personal archive fragment is sent.
- LLM output is untrusted analysis, never an authority. It cannot change source registry, evidence status or publish a report without deterministic policy checks.

## 7. Decisions recorded

- Fixed report window: previous 06:00 to current 06:00 Europe/Moscow, half-open.
- Keep publication, event, update and ingestion timestamps distinct.
- RSS/Atom ingestion is a source adapter, not yet a production network fetcher.
- Aggregators are discovery aids; verification relies on primary records and independent editorial origins.
- Syndicated copies count once for independence.
- Contradictions and unknowns remain visible; no forced resolution.
- Political coverage remains neutral, descriptive and attributable; no inferred motives or political rankings.
- Personal archive and News Intelligence remain isolated.
- 06:00 report includes a coverage/limitations section and supports delayed/partial publication.

## 8. Open questions and risks

- Final source roster and language/geographic priorities have not been approved; registry coverage cannot yet be claimed complete.
- API keys, quotas, licensing and redistribution rights need confirmation for each chosen provider.
- RSS feeds vary in timestamp quality, GUID stability, full-text availability and update behavior.
- SSRF/DNS-rebinding protection requires a network implementation and integration tests; current URL syntax validation alone is insufficient.
- Near-duplicate thresholds can merge distinct updates or split syndicated copies; threshold calibration needs a labeled test corpus.
- Fact-check databases are incomplete and may disagree in scope or methodology.
- Political/media-framing analysis can reproduce source bias; require attribution and show the source sample/coverage.
- A 06:00 deadline may conflict with delayed source publication; use a fixed cutoff and a clearly marked late supplement rather than moving the window.
- Current module is JVM-only. Android integration, persistent storage, scheduler, retries, source health, network fetch and end-to-end report generation remain unimplemented.

## 9. Next implementation stage

Implement the network boundary before expanding source count:
1. Add a `FeedHttpClient` behind the existing `FeedFetcher` interface.
2. Inject resolver/connection abstractions so DNS, redirect and destination checks can be tested deterministically.
3. Enforce host allowlist, public-address validation, redirect revalidation, connect/read timeouts, response/decompressed-size caps, content-type checks and bounded retries with exponential backoff+jitter.
4. Add tests for loopback/private/link-local IPv4 and IPv6, DNS rebinding, redirect-to-private, redirect loops, oversized/chunked/gzip bodies, wrong MIME, timeout, 429/5xx and malformed XML.
5. Only after these tests pass, add a versioned feed registry and transactional persistence with per-source checkpoints.

Do not claim production readiness until the network and persistence tests, source coverage audit and end-to-end 06:00 run are green.
