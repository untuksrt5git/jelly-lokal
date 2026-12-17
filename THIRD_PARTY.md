# Third-party software and dependency audit

Jelly Lokal is a Jellyfin client for Android. The Android build compiles the native player and Jellyfin integration from this repository.

## Android libraries

| Component | Version in repository | License | Purpose |
| --- | --- | --- | --- |
| AndroidX Media3 (ExoPlayer) | 1.11.1 | Apache-2.0 | Native playback, stream extraction, HLS and DASH. |
| AndroidX WebKit | 1.12.1 | Apache-2.0 | Kept for shared player support code that is still compiled; it is not the Jellyfin catalog UI. |
| Guava (Android flavor) | 33.8.0-android | Apache-2.0 | Media3 support dependency, including upstream deserialization and hash-flooding fixes. |
| AndroidX annotation-experimental | 1.3.1 | Apache-2.0 | Annotation support for bundled AndroidX libraries. |
| AndroidX concurrent-futures | 1.2.0 | Apache-2.0 | Future interoperability support. |
| failureaccess | 1.0.3 | Apache-2.0 | Guava runtime support dependency. |

The JARs are vendored under `libs/`. Before compilation, `scripts/update-android-deps.sh` refreshes Guava and failureaccess from Maven Central and verifies their integrity.

## Fonts

[Noto Sans Sinhala](https://github.com/notofonts/sinhala), © The Noto Project Authors, is distributed under the SIL Open Font License 1.1. Its license and copyright notice are included in `assets/NotoSansSinhala-OFL.txt`. The font is staged into both APKs for Sinhala subtitle rendering.

## Icons and licensing

Material Symbols by Google (Rounded, filled), Apache-2.0, are used by player drawable resources.

Jelly Lokal uses Jellyfin server APIs and is not affiliated with or endorsed by the Jellyfin project. Third-party media servers and media files remain subject to their own terms. The repository's MIT license and upstream copyright notices must be preserved when modifying or redistributing the covered source.
