#!/bin/sh
# Builds JellyLokal-TV-v<version>.apk and JellyLokal-Android-v<version>.apk with plain SDK tools (no Gradle).
# Needs: an Android SDK (platform 34 + build-tools) and a JDK 17+.
# Env: ANDROID_HOME, VERSION_NAME, VERSION_CODE, TEST_EXPORT=1 (emulator test build), DEBUG_TV=1 (TV build with web inspection, for a real TV).
# TV: Android TV launcher + banner, remote navigation with the cursor on by default. Android: phone/tablet launcher, touch.
