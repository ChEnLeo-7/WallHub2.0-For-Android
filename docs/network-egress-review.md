# Egress review: VPN, gateway proxy, and fake-IP

Scope: read-only review of `app/src/main/kotlin/com/wallhub/android/data/steamaccess/`.
Reviewed 2026-12-04 against `f9d6304a`. No files were changed for the review.

Two user setups were examined:

1. A VPN/proxy app runs on the device together with 自动防阻断.
2. The proxy lives on the gateway (soft router, e.g. OpenWrt + OpenClash), the device sees a plain
   Wi-Fi network with no VPN transport, and the gateway answers DNS with fake-IP addresses
   (`198.18.0.0/15`, or a ULA range for IPv6).

## Findings

### 1. [High] An empty `ProxySelector` answer becomes "egress unavailable"

`SteamSystemProxy.kt:44` maps an empty `select()` list to `EmptySelection`, which the same function turns
into `Ambiguous` (`:49-51`), then `SteamEgressPlan.kt:306-307` turns into `SteamEgress.Unavailable`, and
`SteamHttpClientFactory.kt:138-139` turns into a thrown `IOException` for every request.

Two consequences matter when a VPN or proxy app is installed:

- all Steam traffic fails instead of falling back to direct;
- the anti-blocking gate requires `baseline is SteamEgress.Direct` (`SteamEgressPlan.kt:250`), so the
  enhancement cannot recover from `Unavailable`.

Third-party selectors and failed PAC evaluation do return empty lists; Java does not forbid it.

### 2. [Medium] A VPN disconnect can leave the plan on "offline"

`SteamAccessManager.kt:237-239` sets the plan to offline when the default network is lost, and recovery
depends on `onAvailable` being delivered again for the underlying network. On stacks that only report a
network once, the process stays `offline`/`Unavailable` until restart. Reading `connectivityManager.activeNetwork`
in `onLost` instead of writing `null` removes the dependency on that callback.

### 3. [Low] Empty-selection semantics disagree between two paths

`SteamHttpClientFactory.kt:142-146` treats an empty `safeSelect` result as `NO_PROXY`, while
`SteamSystemProxy.kt:44` treats the same input as ambiguous. The probe and the plan can therefore describe
the same system state differently, which makes finding 1 harder to diagnose.

### 4. [Medium] The enhanced verification never consults system DNS

`SteamAccessManager.kt:1050-1061` resolves the verify host only through DoH and maps any failure to an empty
map, which becomes `DNS_FAILURE`. On a gateway-proxied network the working resolver is the gateway's, and
the app's own DoH endpoints may be unreachable or unable to answer for Steam hosts. The enhanced plane then
declares DNS failure without ever trying the resolver the baseline already used successfully.

### 5. [Medium] The web verification plane bypasses the gateway's fake-IP mapping

Correction after tracing further: the CDN plane already mixes both resolvers (`SteamAccessManager.kt:645-674`
feeds `selectSteamCandidates(system, resolved, …)`), so it does use the gateway's answers. Only the *web*
verification resolve is DoH-only (`SteamAccessManager.kt:1050-1062`), and `SteamLoopbackTlsBridge.kt:133-156`
dials exactly what that produced. On a soft router that routes by fake-IP destination, a DoH-resolved real
address can therefore be handed to the path the proxy was meant to avoid, while the baseline mapping would
have worked.

### 6. [Medium] IPv6 ULA addresses are rejected, IPv4 fake-IP is not

`SteamLoopbackTlsBridge.kt:592` rejects `fc00::/7`, while `:612` deliberately allows `198.18/15` with the
comment "Includes Android VPN fake-IP 198.18/15 on this authenticated CDN-only route". A gateway configured
with the IPv6 fake-IP range inside ULA space therefore yields no usable address and the bridge fails with
"No public route for `<host>`" (`:412`). The policy is asymmetric: one fake-IP family is trusted, the other is
treated as unroutable.

### 7. [Low] `isAuthenticatedCdnAddress` accepts addresses that are not authenticated

Because `198.18/15` passes (`:612`), a local gateway can steer the bridge to an arbitrary address it owns.
That is acceptable for the user's own router, but the function name promises more than it checks; the
guarantee really comes from the TLS identity check on the other side.

## Fixes applied (source only, not built)

- **Finding 1** — `SteamSystemProxy.kt`: when every target answers with an empty selection, the result is
  now `Absent` (direct) instead of `Ambiguous`. Mixed empty/present targets and multiple proxies stay
  ambiguous, so the fail-closed behaviour is kept where it is warranted. This also makes the probe and plan
  paths agree, which closes finding 3.
- **Finding 2** — `SteamAccessManager.kt` `onLost`: re-reads `connectivityManager.activeNetwork` instead of
  publishing `null`, so losing a VPN no longer depends on a second `onAvailable` delivery.
- **Finding 4** — `SteamAccessManager.kt` `verifyEnhancedPath`: when DoH returns no address, the verify host
  is resolved through `Dns.SYSTEM` before declaring `DNS_FAILURE`, matching how the CDN plane already mixes
  both resolvers.
- **Findings 5–7** — no code change. Finding 5 is narrowed above to the web verification plane; the CDN plane
  already mixes resolvers. Finding 6 is a deliberate policy choice (IPv6 ULA is not treated as a routable
  CDN address) and needs a product decision on IPv6 fake-IP, not a drive-by edit. Finding 7 is inherent to
  trusting a local gateway and is covered by the TLS identity check.

## Open questions

- Does the retry loop re-probe the baseline after `ENHANCED_PATH_UNAVAILABLE`, or does the degraded verdict
  persist until a network change? This decides how visible findings 4 and 5 are to the user.
- Which fake-IP family does the target router use for IPv6 (none, ULA, or the IPv4 range only)? Finding 6
  only bites when it is ULA.

## Verification

Read-only review: call chains from `SteamSystemProxy` through `SteamEgressPlanner` to `plannedSteamProxies`,
and from `SteamLoopbackTlsBridge.connectDirect` through `enhancedAddresses` to `SteamAccessDohResolver`.

The three fixes above were written but **not compiled and not tested** (the request was source-only). Treat
them as unverified until `:app:assembleRelease` and a device run on a gateway-proxied network confirm them.
The previous device measurements in `docs/streaming-bandwidth.md` are unrelated to these code paths.

## Summary

VPN handling itself is sound (the bridge is disabled on a VPN default network and the VPN is left in charge).
The risk concentrates in two places: a system-proxy answer the app cannot represent becomes a hard failure
with no direct fallback (finding 1), and the enhanced plane resolves around the local gateway instead of
through it (findings 4–6), so a soft-router proxy with fake-IP can be bypassed by the very feature meant to
repair connectivity.
