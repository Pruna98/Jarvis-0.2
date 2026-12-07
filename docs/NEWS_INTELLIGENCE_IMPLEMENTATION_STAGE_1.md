# News Intelligence — implementation stage 1

Status: implementation foundation; not production-enabled.

## Included in this branch

- Android app owns a separate Room database file, `news_intelligence.db`.
- The database has no foreign keys or DAO path into Jarvis's personal archive.
- Source records are inert on registration. A source must pass exact-host HTTPS validation and receive an explicit approval timestamp before collection can use it.
- `SafeFeedHttpClient` enforces HTTPS, standard port 443, exact host matching, public DNS answers, per-request DNS pinning, same-host redirect revalidation, bounded timeouts and a 2 MiB response limit.
- `NewsCollectionService` uses the isolated source registry and existing `news-core` RSS/Atom parser.
- Publication-time discovery and material-update discovery are separate. An update is not inferred from a changed feed timestamp alone: a prior revision from the same source must exist and the content fingerprint must change.
- Each successful fetch stores the original response, normalized article, immutable revision and source sightings in one transaction with checkpoint advancement.
- Failed fetches do not advance checkpoints. HTTP 304 updates only the successful-fetch timestamp and validators.
- Raw response bytes are cleared after 90 days. Claim/evidence tables have no automatic expiry.
- Collection runs retain their intended report-window boundaries and a coverage manifest.

## Explicit non-features at this stage

- No source is pre-approved or activated.
- No live collection is scheduled.
- No 06:00 report is generated or published.
- No automatic claim extraction or claim verification is implemented.
- No LLM is allowed to set a claim's verification status.
- No News Intelligence UI is connected yet.
- No archive, microphone, contacts, private messages or location data are read.
- No cloud API keys are stored in this module.

## Entry points for the next implementation stage

Application wiring is exposed through `JarvisApplication.newsRepository` and `JarvisApplication.newsCollectionService`.

A source must be registered disabled, reviewed, and explicitly approved before it appears in `getApprovedSources()`. Do not add a bulk list of endpoints until each publisher's feed URL, ownership/origin group, language, region, licensing and terms are reviewed.

To execute a collection, call `newsCollectionService.collect(window, runId)` with an explicit `ReportWindow`. Do not invent a successful coverage result when no approved sources exist; the service reports `NO_APPROVED_SOURCES`.

## Next implementation gates

1. Add typed timestamp provenance and parse outcomes (known, absent, malformed, ambiguous); keep publication, update, event and ingestion times distinct.
2. Add deterministic per-dimension claim scope and independent-origin evidence policy before any claim can be stored as `VERIFIED`.
3. Add a transactional source registry editor and auditable approval flow.
4. Add retry/backoff, failure injection, replay/idempotency and Room transaction tests.
5. Add the durable 06:00 Europe/Moscow scheduler and coverage-aware report generation only after evidence policy passes.
6. Add model orchestration with a hard rule that only public-news excerpts enter cloud requests; Coordinator remains the owner of credentials.
7. Add report UI, retention maintenance scheduling, manual backup/export and offline behavior.

A successful APK build at this stage would prove integration/compilation only, not production readiness of News Intelligence.
