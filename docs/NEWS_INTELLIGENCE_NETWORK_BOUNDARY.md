# News Intelligence — network boundary implementation contract

Status: implementation specification only. No production HTTP client is implemented by this document.

Reviewed against `main` at `0e0419aafedd611765b8b156305e3d32d77b4caf` on 2026-12-07.

## 1. Existing boundary

`RssIngestionAdapter` accepts a `FeedFetcher` and currently validates URL syntax (HTTP/HTTPS, host present, no user-info) before calling it. This is not SSRF protection. No DNS resolution, address pinning, redirect policy, timeout, response-size or content-type policy exists in that adapter. Keep the parser and ingestion adapter independent of Android networking APIs.

## 2. Required design

Introduce a production `FeedHttpClient : FeedFetcher` with injected interfaces:

- `DnsResolver.resolve(host): List<InetAddress>`
- `HttpTransport.execute(request, pinnedAddress, tlsHost, timeoutPolicy): HttpResponse`
- `Clock` for deterministic retry and freshness tests
- `FeedHostPolicy` for exact configured hostnames and approved ports

The production transport must connect to a validated resolved address while preserving the original hostname for TLS SNI and certificate hostname verification. Do not validate DNS and then let a second unconstrained DNS lookup occur during connection. If the chosen HTTP stack cannot pin the validated destination while retaining hostname verification, do not claim DNS-rebinding protection; replace or wrap the transport.

## 3. Destination policy

- Accept only HTTPS by default. Permit HTTP only for an explicitly reviewed feed endpoint with a documented reason.
- Require an exact hostname allowlist from the versioned feed registry. No wildcard suffix matching.
- Reject user-info, fragments, ambiguous numeric IP host forms, invalid IDNs, unexpected ports and malformed authorities.
- Resolve A and AAAA records. Reject the hostname if any candidate answer is loopback, private, link-local, multicast, unspecified, reserved, IPv4-mapped IPv6 or otherwise non-global. Normalize IPv4-mapped IPv6 before classification.
- Pin one validated address for the request; do not silently fall back to an unvalidated address.
- Disable automatic redirects. For each redirect: resolve and validate the new hostname and port, reapply allowlist policy, reject downgrade to HTTP, enforce a maximum of three hops, and pin the new destination.
- Never fetch arbitrary article links or URLs found inside feed XML. Only registry-configured feed endpoints may enter this client.

DNS validation should use a maintained IP classification library or a carefully reviewed explicit special-purpose range table. A hand-written partial check for RFC1918 alone is insufficient.

## 4. HTTP resource limits

Initial conservative defaults, configurable per feed but never unbounded:

| Control | Initial value |
|---|---:|
| Connect timeout | 5 s |
| Read timeout | 10 s |
| Total request deadline | 20 s |
| Redirects | 3 |
| Concurrent requests | 4 |
| Compressed response bytes | 2 MiB |
| Decompressed response bytes | 2 MiB |
| Retry attempts | 3 total |
| Retryable statuses | 408, 429, 500, 502, 503, 504 |

Reject unsupported content encodings and content types. Permit only configured XML/RSS/Atom media types; tolerate a known feed host returning `text/plain` only through a per-host reviewed exception. Enforce both declared Content-Length and streaming byte counts. Enforce decompressed byte limits while reading to prevent compression bombs. Close response bodies on every path.

Retry only transient transport failures and listed status codes. Respect a valid bounded Retry-After value; otherwise use exponential backoff with jitter and a total deadline. Do not retry parse errors, policy rejections, TLS failures, 4xx responses other than 408/429, or oversized bodies. Cache validators (ETag/Last-Modified) per source only after a successful validated response.

## 5. Error taxonomy and audit

Return typed outcomes, not empty feeds:

- `POLICY_REJECTED`
- `DNS_FAILED`
- `UNSAFE_DESTINATION`
- `TLS_FAILED`
- `REDIRECT_REJECTED`
- `HTTP_STATUS`
- `CONTENT_TYPE_REJECTED`
- `BODY_TOO_LARGE`
- `TIMEOUT`
- `PARSE_FAILED`

Record source ID, registry version, request time, resolved address classification (not secrets), redirect count, status, byte counts, latency, retry count and error category. Do not log API keys, authorization headers, full private query strings or article bodies. Feed content is untrusted data and must never be treated as instructions.

## 6. Required tests before integration

Use fake resolver and fake transport; tests must not depend on public DNS or live websites.

1. IPv4 loopback, RFC1918, link-local, multicast, unspecified and reserved targets rejected.
2. IPv6 loopback, ULA, link-local, multicast, unspecified and IPv4-mapped private targets rejected.
3. Mixed DNS answer containing one public and one prohibited address rejected.
4. DNS answer changes between validation and connection; transport uses only the pinned validated address or fails closed.
5. Redirect to localhost/private IP, unapproved host, unapproved port or HTTP downgrade rejected.
6. Redirect loop and more than three hops rejected.
7. User-info, malformed IDN, numeric-IP obfuscation and unsupported scheme rejected.
8. Oversized Content-Length, chunked oversized body and compressed expansion beyond limit rejected.
9. Wrong MIME, malformed XML, TLS error and timeout produce typed failures.
10. 429 honors bounded Retry-After; 503 uses bounded backoff; permanent 404 is not retried.
11. ETag/304 does not replace last successful body with an empty document.
12. All failure paths close transport resources and leave source checkpoint unchanged.

## 7. Data and scheduling contract

After the network boundary passes:

- Add a versioned feed registry with canonical host, endpoint, language, geography, topic, origin group, access terms and health state.
- Persist each fetch attempt and source checkpoint transactionally. A failed fetch must not advance the checkpoint.
- Store raw response hash and normalized article records; retain source sightings even when records join a duplicate cluster.
- Use an idempotency key derived from source ID + canonical URL + content hash. Updates create a new revision, not destructive overwrite.
- Use a durable run record for the Europe/Moscow half-open reporting interval [D-1 06:00, D 06:00). The 06:00 report must expose late feeds, failed sources and incomplete coverage. Do not shift the window to compensate for failures.

## 8. Acceptance gate

Do not connect live feeds or call the network client production-ready until all policy tests above pass, transport pinning is demonstrated, the feed allowlist is reviewed, persistence is transactional, and an end-to-end fixed-window run produces an auditable coverage manifest.

## 9. External references checked 2026-12-07

- MDN SSRF guidance: https://developer.mozilla.org/en-US/docs/Web/Security/Attacks/SSRF
- Microsoft Security Response Center, SSRF and DNS TOCTOU / redirect revalidation (October 2026): https://www.microsoft.com/en-us/msrc/blog/2026/10/ssrf-impact-in-cloud-environments-beyond-network-reachability
- NewsAPI Everything endpoint: https://newsapi.org/docs/endpoints/everything
- GDELT data documentation: https://www.gdeltproject.org/data.html
- Google Fact Check claims.search: https://developers.google.com/fact-check/tools/api/reference/rest/v1alpha1/claims/search

Provider notes:
- NewsAPI is discovery-only; its documented article content is truncated to 200 characters where available. API key, plan quota and redistribution terms require review before enabling.
- Google Fact Check API returns previously reviewed claims, not a universal fact verifier; no result is not corroboration.
- GDELT is discovery/coverage analysis, not a source of independent fact confirmation. Apply pacing, caching and explicit handling of 429 and non-JSON responses.
- Media Cloud remains unapproved pending access, coverage, rate-limit and terms review.

## 10. Current state and next action

No network client, persistent feed registry, transactional checkpoint store, scheduler or 06:00 report publisher is implemented by this specification. Next code task: implement injected resolver + pinned transport + redirect policy and the deterministic security test suite. Only then add persistence and source registry.
