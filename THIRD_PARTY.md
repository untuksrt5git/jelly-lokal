# Third-party software and dependency audit

Jelly Lokal is a Jellyfin client that uses the transplanted StreamHub native player. This file distinguishes code and libraries present in the repository from components actually initialized or packaged in the Jelly Lokal APK.

## Android libraries

| Component | Version in repository | License | Purpose / audit note |
| --- | --- | --- | --- |
| AndroidX Media3 (ExoPlayer) | 1.11.1 | Apache-2.0 | Required by the native player and Jellyfin HTTP data source. Common, datasource, decoder, extractor, exoplayer, HLS and DASH modules are retained for playback formats and player features. |
| AndroidX WebKit | 1.12.1 | Apache-2.0 | Present for shared legacy WebView source that is still compiled; not part of the Jellyfin catalog or player flow. Candidate for removal only after legacy source compilation is separated safely. |
| Guava (Android flavor) | 33.8.0-android | Apache-2.0 | Media3 support dependency. Includes the upstream fix for CVE-2026-102554 and hash-flooding hardening for selected map implementations. |
| AndroidX annotation-experimental | 1.3.1 | Apache-2.0 | Compile/runtime annotation support used by bundled AndroidX libraries. |
| AndroidX concurrent-futures | 1.2.0 | Apache-2.0 | Future interoperability support for AndroidX libraries. |
| failureaccess | 1.0.3 | Apache-2.0 | Guava runtime support dependency; SHA-256 is pinned in `scripts/update-android-deps.sh`. |

The JARs above are vendored under `libs/` and are passed to both javac and D8. Before each build, `scripts/update-android-deps.sh` refreshes Guava and failureaccess from Maven Central and verifies their checksums. The build currently compiles the shared Java source tree, so a dependency is not safe to delete merely because its feature is not exposed by the Jellyfin-only manifest.

## Security dependency update

Guava was upgraded from 33.3.1-android to 33.8.0-android. Version 33.7.2 fixed CVE-2026-102554 (unbounded allocation during deserialization); 33.8.0 includes that fix and upstream hash-flooding hardening for selected map implementations. Jelly Lokal does not intentionally deserialize Java object streams from remote Jellyfin servers; the upgrade is defense in depth. The matching `failureaccess` runtime component is 1.0.3.

## Components retained as source, not Jelly Lokal APK dependencies

| Component | Location | Audit status |
| --- | --- | --- |
| wireguard-go, gVisor netstack, golang.org/x modules | `warp/`, `warp/go.mod`, `warp/go.sum` | Source/dependency metadata remains in the repository for the shared StreamHub lineage. Jelly Lokal sets `jellyfinOnly`, bypasses WARP initialization, has no WARP service in its manifest, and does not package `libwarp.so`. These Go modules are not runtime dependencies of the Jelly Lokal APK. |
| HaGeZi DNS blocklists and StreamHub add-on/catalog feeds | Shared legacy source | Not required by the Jellyfin-only app flow; no bundled site or stream catalog is shipped. |

The Jelly Lokal Android build workflow therefore validates Android/Jellyfin code only; it does not download Go modules or build the unused WARP helper.

## Fonts

[Noto Sans Sinhala](https://github.com/notofonts/sinhala), © The Noto Project Authors, is distributed under the SIL Open Font License 1.1. The license and copyright notice are included alongside the font in `assets/NotoSansSinhala-OFL.txt`. The unmodified font is staged into both APKs for Sinhala subtitle rendering. SHA-256: `9e32612d47004552f3125e78648a9e2e7899a216ccd3cefbb93a9b5f4c809feb`.

## Icons

Material Symbols by Google (Rounded, filled), Apache-2.0, are used by player drawable resources.

## Licensing and service notes

This product uses Jellyfin server APIs and is not affiliated with or endorsed by the Jellyfin project. Third-party servers and metadata providers remain subject to their own terms. Each dependency's upstream license must be preserved when updating or redistributing the corresponding files.
