# Jelly Lokal security review

Review date: 2026-12-18  
Reviewed baseline: main Build #302, commit `2fb2d8db4414a3eeaedf12130007384a9bbf2ec1`

This document records the application security boundaries and the follow-up hardening changes in the `security/jelly-lokal-hardening` branch. It is not a claim of a complete penetration test.

## Protections reviewed

- The Jellyfin access token is encrypted with AES-GCM using an Android Keystore key. The encrypted value uses per-secret associated data, and legacy ciphertext is re-encrypted into the bound format after it is read.
- Jellyfin credentials are not stored in the ordinary `jellyfin.xml` preferences. The legacy plaintext-token migration removes the old token after the encrypted copy is persisted.
- Jellyfin API, poster, subtitle and playback requests use the configured Jellyfin server origin. Redirects are disabled or manually followed only after revalidation; media and subtitle URLs must match the configured scheme, host and port.
- The Jellyfin network policy requires an active Wi-Fi transport and a private/link-local address routed on that Wi-Fi subnet. It rejects user-info URLs, public destinations and non-local routes.
- Download destinations are checked against loopback, private, link-local, special-use and reserved address ranges. Downloads manually process redirects, reject HTTPS-to-HTTP downgrade, limit redirects, filter cross-origin headers, scope WebView cookies to the original origin, set connection/read timeouts and cap resource sizes.
- The launcher activity is the only exported app component. The player, downloads screen and download foreground service are not exported.
- The app has no WebView-based browsing surface or JavaScript bridge in the current manifest-rooted source closure.
- GitHub Actions pins third-party actions by full commit SHA, uses read-only repository permissions, disables persisted checkout credentials and only injects release-signing secrets for trusted pushes to `main` or manual dispatches on `main`.

## Hardening in this branch

1. External downloads now require HTTPS. This protects downloaded media, HLS/DASH manifests, segments and keys from passive interception or modification on the network. Local Jellyfin playback remains separately governed by the private-Wi-Fi policy and can still use HTTP for compatibility.
2. The legacy `fmhyplay.xml` preferences file is excluded from cloud backup and device transfer. It contains the download queue, including signed URLs and request headers that can carry provider credentials.
3. Download failure logging no longer writes exception text or stack traces to logcat, because URL/HTTP exceptions can contain signed query strings or other request details.
4. Network-policy tests retain HTTPS cases for the private/reserved-address checks and add explicit public HTTP rejection cases.

## Known limitations and operational guidance

- **HTTP Jellyfin is not encrypted.** The manifest permits cleartext traffic to preserve local HTTP Jellyfin servers. The app restricts Jellyfin requests to the directly connected private Wi-Fi subnet, but this does not encrypt login passwords, access tokens or media on that LAN. Prefer HTTPS with a certificate trusted by Android. Use HTTP only on a trusted network.
- **Download metadata remains in app-private preferences at rest.** The `fmhyplay.xml` file is excluded from Android backup/transfer, but the URL and request-header strings are not individually encrypted. A rooted device, forensic extraction or compromise of the app process can expose them.
- **DNS results are checked before `HttpURLConnection` opens the socket, but IP addresses are not pinned to the connection.** A hostile DNS operator may be able to exploit a DNS-rebinding/time-of-check-to-time-of-use gap. Only download from trusted HTTPS providers; a future hardening pass should pin the resolved destination while preserving TLS hostname verification.
- `android:usesCleartextTraffic="true"` is still application-wide because Android's static network-security configuration cannot express this app's dynamic private-subnet rule for arbitrary user-configured Jellyfin IPs. The source-level network policies are therefore part of the security boundary; every new network call path must be reviewed and must not bypass them.
- This review did not include a rooted-device test, packet-capture assessment, runtime fuzzing, Android backup/restore exercise or independent penetration test.

## Dependency review

- AndroidX Media3 `1.11.1` is the stable version recorded in the official AndroidX release notes at the review date. The 1.12 line was still prerelease in the AndroidX versions table; this project does not move to prerelease bits solely to chase a version number.
- Guava `33.8.0-android` is newer than the affected versions for CVE-2026-102554 and includes the upstream hash-flooding hardening noted for CVE-2026-118042.
- `scripts/update-android-deps.sh` validates Guava against its Maven Central SHA-1 sidecar and pins failureaccess with SHA-256. A future supply-chain hardening pass should replace the Guava SHA-1 sidecar check with a committed SHA-256 digest or signed provenance verification.

## Release signing

Build #302 successfully validated the permanent PKCS12 keystore, signed the Android and TV APKs, verified their signatures and checksum manifest, and uploaded the artifact. Both APK variants reported certificate SHA-256:

`d9762fbe7f54033e1950faa4b200764ad7b1d6853cb37f4c8f3785c722e22f5a`

Keep the corresponding release keystore and password backed up securely. Never commit them or paste them into issues, pull requests or chat.


## Download queue and DNS hardening follow-up

The `security/download-queue-encryption-dns` follow-up branch adds:

- AES-GCM encryption for saved download URLs and request headers, using a dedicated Android Keystore key separate from the Jellyfin account-token key.
- Associated data binding each encrypted value to its download item ID and field name (`url` or `headers`), preventing ciphertext from being copied between queue entries or fields.
- One-time legacy migration that writes an encrypted replacement of the queue to the same SharedPreferences key and uses synchronous commit before considering the plaintext version replaced. If parsing, decryption, key access or commit fails, the old preference value is not overwritten.
- Redaction of old persisted exception text during migration and no URL/exception payloads in download-plan or download-run log messages.
- A pinned DNS transport for downloads: the app resolves and validates every hostname (including each redirect destination), then supplies only that exact vetted address list to OkHttp's custom DNS resolver for the socket connection. The original HTTPS hostname remains in the request URL, so TLS SNI and certificate hostname verification are retained. Redirects remain manual and HTTPS-only.

This follow-up is validated separately from Build #305. Its PR-validation artifact, if produced, uses temporary CI signing and must not be installed as an update. The production release signing key remains unchanged.


The OkHttp 5.5.1 and Okio 3.18.1 runtime JARs are verified against fixed SHA-256 digests in `scripts/update-android-deps.sh`; Kotlin stdlib 2.1.21 is likewise pinned to JetBrains' published verification-metadata digest.
