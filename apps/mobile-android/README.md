# Cap for Android

Native Android app for Cap, written in Kotlin and Jetpack Compose. This is the scaffold: an empty app and an empty `capkit` module that build, format, lint and test. [PLAN.md](PLAN.md) holds the audit of the iOS app and the plan for the rest.

## Layout

- `capkit/` is a plain Kotlin module on the JVM with no Android imports, the counterpart of the Foundation-only CapKit Swift package. Its tests run without an emulator.
- `media/` is an Android library, `so.cap.media`, for everything that touches codecs. `SegmentWriter` owns an H.264 and an AAC encoder and a fragmented MP4 writer per track, and turns frames drawn into its input surface and 48 kHz mono PCM into the `init.mp4` and numbered `.m4s` segments the Cap server takes a recording as. It names the files as the iOS recorder does (`video_init.mp4`, `video_000001.m4s`) and reports each one, with its index and duration, on its own thread.
- `app/` is the Android application, `so.cap.mobile`. For now it is one Compose activity that shows a blank screen titled "Cap".
- `gradle/libs.versions.toml` is the one place versions are pinned. The Gradle wrapper is checked in with its distribution checksum.

The directory has no `package.json`, so it is not a Bun workspace member and has no Turbo task. Gradle is the only build tool here.

## Develop

You need JDK 17 and an Android SDK with the API 37.2 platform (`platforms;android-37.2`). The Android Gradle plugin downloads its default Build Tools, 36.0.0, into the SDK on the first build if the SDK licences have been accepted.

```sh
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=$HOME/Library/Android/sdk
```

Run the checks from this directory. This is also what CI runs, apart from the debug build:

```sh
./gradlew spotlessCheck :capkit:test :app:lintDebug :app:assembleDebug :app:assembleRelease
```

The `media` module has its own checks. The last one drives real encoders, so it needs a running emulator or a connected device:

```sh
./gradlew :media:lintDebug :media:testDebugUnitTest
./gradlew :media:connectedDebugAndroidTest
```

- `spotlessCheck` checks Kotlin sources and Gradle scripts against ktfmt in the kotlinlang style. `./gradlew spotlessApply` rewrites them.
- Kotlin warnings fail the build in every module.
- Android Lint treats warnings as errors. `app/lint-baseline.xml` and `media/lint-baseline.xml` are empty and should stay empty.

## Run on an emulator

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n so.cap.mobile.debug/so.cap.mobile.MainActivity
```

## Debug and release builds

- Debug builds install as `so.cap.mobile.debug`, so a debug and a release build can sit on one device.
- Only debug builds allow HTTP, and only to `localhost` and `127.0.0.1`, through `app/src/debug/res/xml/network_security_config.xml`. Release builds carry no network security config.
- Release builds are unsigned and not shrunk yet.
- minSdk is 29 and targetSdk is 37. compileSdk is 37.2 because Compose 1.13.0 only compiles against API 37.1 or later.
- Backup is switched off (`allowBackup="false"`) and both backup rule files exclude every domain, until the app has data to decide about.

## Dependencies and licences

Read from each artefact's published POM on 30 November 2026.

| Scope | Dependency | Licence |
|---|---|---|
| Shipped in the app | Jetpack Compose (BOM 2026.11.01, Material 3 1.5.0), AndroidX Activity Compose 1.13.0 and what they bring in: 100 artefacts on the release runtime classpath, all AndroidX, Kotlin and kotlinx libraries apart from JSpecify, JetBrains annotations and Guava's ListenableFuture | Apache 2.0 for all 100. 99 state it in their own POM; `com.google.guava:listenablefuture:1.0` states none and inherits it from `guava-parent` |
| Tests only | JUnit 4.13.2 | Eclipse Public License 1.0 |
| Tests only | Hamcrest core 1.3, brought in by JUnit | New BSD, stated in `hamcrest-parent` |
| Tests only | AndroidX Test runner 1.7.0 for the `media` module's instrumented tests, and what it brings in: AndroidX Test monitor 1.8.0, AndroidX Test services storage 1.6.0, AndroidX Tracing 1.1.0 | Apache 2.0, stated in each POM |
| Build | Android Gradle plugin 9.5.3 | Apache 2.0 |
| Build | Kotlin Gradle plugin and Compose compiler plugin 2.4.21 | Apache 2.0 |
| Build | Spotless Gradle plugin 8.12.0, ktfmt 0.64 | Apache 2.0 |

The build plugins' own dependencies were not surveyed; they run on the build machine and are not part of the app. To list what ships:

```sh
./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath
```
