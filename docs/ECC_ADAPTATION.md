# ECC adaptation for Jarvis 0.5

## Source review
Reviewed the current ECC repository (renamed from affaan-m/everything-claude-code to affaan-m/ECC) and selected only platform-independent engineering practices relevant to a private Android/Kotlin agent.

Adapted source concepts:
- Kotlin patterns and coroutine/lifecycle discipline.
- TDD workflow and RED/GREEN evidence.
- Security review and agent security hardening.
- Verification loop and three-stage release gate.
- Search-first / documentation-first research.
- Change-impact and dependency review.
- Continuous Learning v2 / instincts, redesigned as local, feedback-driven, project-scoped learning.

Explicit exclusions:
- Claude CLI Observer and shell-based background observers.
- Automatic external MCP installation or invocation.
- Unreviewed executable scripts, shell commands, or generated binaries.
- Any agent authority to access Room/archive/audio/device files or execute actions directly.
- Any network request without a typed NetworkSecurityGateway permit.

## Implemented in this change
1. One application-scoped NetworkSecurityGateway is injected into the cloud and model-download OkHttp clients. It enforces HTTPS, provider/model host allowlists, short-lived permits, request purpose, and data-class restrictions. Cloud permits are revalidated against the live CoordinatorAuthority grant at request time, including redirects; revoking the task grant invalidates an outstanding permit. Model downloads use a separate permit and are initiated from the model-download UI.
2. JarvisDevelopmentQualityGate implements three gates: patch integrity/path/secret checks; compatibility/change-impact/dependency review; CI evidence for unit tests and APK build. It never executes generated scripts.
3. InstinctLearningPolicy only proposes a local skill after at least two positively rated successful experiences. Candidate skills remain disabled for user review.
4. JarvisAgentRegistry defines coordinator-owned specialist roles (planner, architect, Kotlin/Android reviewer, build resolver, TDD, security, dependency, documentation, change impact, verification). These are role profiles, not independent processes or privileged agents.

## Security boundary limitations
The gateway is a single application-scoped policy object for the Jarvis-owned OkHttp clients currently used by cloud inference and model downloads. It does not sandbox arbitrary native code, third-party SDK internals, Android OS traffic, or other processes. Nearby Connections is a separate peer-to-peer transport and is not an Internet/cloud route; it must remain restricted to explicit pairing and user-approved payloads. Archive/Room/audio/device content remains prohibited from cloud inference.

## Validation

The complete patch gate is enforced in both JarvisEngine and SelfUpgradeManager. Prepared updates persist as REVIEW_REQUIRED or WAITING_FOR_CI; neither state is release-approved. Unscoped legacy cloud inference APIs fail closed. The application shares one gateway instance across its cloud and model-download clients.
Unit tests cover gateway denial/allow paths, patch integrity, TDD-related review gates, CI evidence requirements, and learning thresholds. GitHub Actions must provide the final build/test evidence. A successful CI build does not prove on-device inference or every Android lifecycle behavior; those require device tests.
