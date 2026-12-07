
# News Core Prototype v0.1

This is an isolated, pure Kotlin/JVM module. It has no Android, Room, network,
cloud-model, personal-archive, or UI dependencies.

## Included in v0.1

- Canonical HTTP(S) URL normalization that removes fragments and common tracking parameters.
- SHA-256 fingerprints with line-ending normalization only.
- Conservative article duplicate classification.
- Explicit source-origin classification that never equates different declared origin groups with proven independence.
- A fact-admission gate that admits only externally verified claims with matching, scope-relevant supporting evidence and no relevant contradiction.
- A half-open 24-hour report window ending at 06:00 Europe/Moscow.

## Deliberate limitations

- No RSS/GDELT/API collector.
- No semantic similarity or automatic event clustering.
- No automatic claim extraction or truth assessment.
- No Room persistence or migration.
- No server scheduler, API, or Android integration.
- No historical pattern engine or forecast generation.

The module is a deterministic domain core and test fixture. It does not claim that a claim is true: FactAdmissionGate only enforces the consistency and admission rules for a claim already assessed as VERIFIED by a separate verification process.

## Run

    gradle :news-core:test
