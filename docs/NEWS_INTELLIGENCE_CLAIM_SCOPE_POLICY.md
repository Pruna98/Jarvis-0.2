# News Intelligence — claim scope and verification policy

Status: design specification only; no Kotlin implementation in this change.
Reviewed against main HEAD 3161f2a12a0e5a38bb4102b792719b5910a98d3f.
Date: 2026-12-07.

## 1. Purpose and boundary

This policy defines what it means for evidence to address a particular claim. It does not decide truth by model confidence, source count, political agreement, or textual similarity. Verification is a reasoned decision over claim scope, source provenance, evidence role, and explicit rules. Publication admission remains a separate final guard.

## 2. Claim as a typed proposition

A Claim must carry:
- subject/entity identifiers and canonical display names;
- predicate and normalized proposition;
- polarity and modality (asserted, alleged, estimated, forecast, denied);
- event-time interval, with precision and timezone where known;
- publication/statement time separately from event time;
- geographic scope and administrative level;
- affected population / denominator / inclusion criteria;
- quantity as decimal plus unit, scale, and measurement definition;
- attribution: speaker, organization, role, statement channel and exact source passage;
- claim type: event occurrence, count/rate, quote, legal status, policy/action, scientific finding, or forecast;
- normalization version and original extracted wording.

Do not force unknown dimensions into fabricated defaults. Each dimension is Known(value), Unknown, or NotApplicable, with an explicit reason.

## 3. Evidence-to-claim scope comparison

Replace the unexplained boolean scopeMatches with a ScopeAssessment containing per-dimension outcomes:
- MATCH
- MISMATCH
- UNKNOWN
- NOT_APPLICABLE

Required dimensions are claim-type dependent. For a count/rate claim, time, geography, population, unit, and definition are required. For a direct quotation, speaker, wording, date/context, and primary recording/transcript or attributable publication are required. For a legal-status claim, jurisdiction, instrument, effective date, and authoritative version are required.

Overall assessment is not a weighted average:
- MISMATCH in a required dimension => OUT_OF_SCOPE;
- UNKNOWN in a required dimension => INSUFFICIENT_SCOPE;
- all required dimensions MATCH or explicitly NOT_APPLICABLE => IN_SCOPE.

A matching headline is never enough to establish scope. The evidence excerpt and its surrounding context must be retained with a stable revision reference.

## 4. Numerical and temporal comparison

- Never compare raw values without units and definitions.
- Preserve exact source values and normalized values separately.
- Convert units only with a versioned, deterministic conversion table.
- Rates require the denominator and observation period.
- Population subsets must not be generalized to the whole population.
- Ranges remain ranges; midpoint substitution is prohibited unless the source explicitly reports it.
- Rounding tolerance is claim-type-specific and must be declared in policy, never invented after seeing the result.
- Event time, publication time, update time, retrieval time and statement time remain separate.
- A date-only source timestamp has day precision; it must not be silently upgraded to midnight UTC.
- If source timezone is absent, store local-time interpretation as UNKNOWN unless independently established.

## 5. Provenance and independence

Evidence records reference immutable ArticleRevision or primary-document revisions. Preserve:
- publisher;
- editorial origin / wire-service origin;
- author or issuing body;
- syndication / translation / quotation relationships;
- retrieval and publication timestamps;
- exact URL and archived content hash;
- extraction method and excerpt offsets.

Origin relation UNKNOWN contributes zero independent-source count. Different declared origin groups are only DISTINCT_DECLARED_ORIGINS, not proof of editorial independence or truth. A source may quote a primary document; the document and the report are two evidence objects but not necessarily two independent confirmations of the underlying fact.

## 6. Claim-type verification policies

Each policy is versioned and specifies required dimensions, admissible evidence roles, primary-source expectations, independence constraints, contradiction handling, and rationale.

Examples:
- Direct official action: primary instrument or official record is required to establish that the institution issued it; independent reporting can corroborate context, not replace the instrument.
- Casualty / incident count: identify the reporting authority, timestamp, geographic boundary, definition, and whether the number is confirmed, preliminary, cumulative, or attributed.
- Public quotation: verify exact wording and speaker from recording, transcript, or attributable full context; paraphrase is not a verbatim quote.
- Scientific result: identify study design, sample, endpoint, publication status, limitations, and whether a press release overstates the paper.
- Forecast: classify as forecast, record author/model/date/assumptions, never convert it into a verified event fact.

No universal numeric threshold such as "two sources" is sufficient. Independent corroboration requirements vary by claim type and risk. Repetition count alone never promotes a claim.

## 7. Verification state and admission

Keep distinct:
- evidence assessment: supports / contradicts / context-only, plus scope outcome;
- verification decision: VERIFIED, PARTIALLY_VERIFIED, ATTRIBUTED_CLAIM, CONTRADICTED, UNVERIFIED, REFUTED;
- admission decision: ADMITTED or BLOCKED with deterministic reason codes.

VERIFIED requires all required scope dimensions, admissible evidence, provenance, applicable independence/primary-source rules, and no unresolved material contradiction. If a credible material contradiction exists, do not label VERIFIED; preserve both sides and use a non-verified state pending resolution.

FactAdmissionGate may validate consistency and required links only. It must not be responsible for generating or upgrading verification status. Its output ADMITTED means "eligible for this report under the supplied verified status", not "truth independently established".

## 8. Reporting contract

For every included claim, report:
- exact concise proposition;
- verification state;
- what is established and what is not;
- number of distinct declared origin groups, plus UNKNOWN count;
- primary evidence and independent corroboration separately;
- scope mismatches / unknown dimensions;
- material contradictions;
- as-of timestamp and policy version.

Never use a single confidence percentage as a substitute for these fields. A short report may omit low-value detail from the prose, but the evidence ledger retains it.

## 9. Required tests before implementation is accepted

1. Same value, different denominator => OUT_OF_SCOPE.
2. Same count, different date window => OUT_OF_SCOPE.
3. Date-only timestamp does not become an instant with false precision.
4. Unknown origin never increases independent count.
5. Ten syndicated copies do not satisfy independent corroboration.
6. Two reports quoting one source document are not two independent primary confirmations.
7. A credible scope-matching contradiction prevents VERIFIED.
8. A scope-mismatching contradiction is retained but does not directly refute the claim.
9. A claim with no primary instrument cannot assert an official legal act as directly established.
10. Forecasts remain forecasts even when later cited by many outlets.
11. Unit conversions are deterministic and traceable.
12. ADMITTED never changes verification status.

## 10. Unresolved decisions

- Which source registry fields are manually curated versus inferred.
- Which primary-source registries are required by jurisdiction and topic.
- Exact evidence-retention and copyright-safe excerpt policy.
- Policy for inaccessible, paywalled or corrected source revisions.
- Whether report generation uses a local model only or an approved cloud model; no private archive data is sent.
- Retention period and transactional storage technology.

## 11. Next implementation stage

Implement pure Kotlin ClaimScope, ScopeAssessment, per-dimension comparator, and versioned ClaimVerificationPolicy in news-core. Keep network and database out of this stage. Add the tests in section 9, then run isolated News Core tests, Coordinator tests, Android unit tests, APK build, and inspect workflow artifacts. Do not start production ingestion until the policy tests pass.
