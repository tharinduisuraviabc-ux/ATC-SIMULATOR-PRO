# ATC Simulator Pro — Native Kotlin Android Studio Project

- **Application ID**: `com.airspacepro.atc`
- **App Name**: `ATC SIMULATOR PRO`
- **Version**: `4.2.0` (`versionCode 42`)
- **Minimum Android**: Android 8.0 Oreo (`minSdk 26`)
- **Target / Compile SDK**: Android 15 (`targetSdk 35`, `compileSdk 35`)
- **Language**: Kotlin `2.0.21` · Android Gradle Plugin `8.7.3` · Gradle `8.9`

## Build Release APK (Android Studio)
1. Unzip this folder and open it in **Android Studio** (Ladybug or newer).
2. Let Gradle sync (JDK 17+ and Android SDK 35 required).
3. Go to **Build → Generate Signed App Bundle / APK… → APK → release**.
4. Create or select your keystore, then finish the build.
5. Output APK: `app/build/outputs/apk/release/app-release.apk`.

## Build Release APK (Command Line)
1. Copy `keystore.properties.example` to `keystore.properties` and enter your keystore credentials (never commit `keystore.properties` or `.jks` files).
2. Run:
   ```bash
   gradle assembleRelease
   ```
   (Or `./gradlew assembleRelease` after generating the Gradle wrapper jar inside Android Studio.)
3. Install the APK located at `app/build/outputs/apk/release/app-release.apk`.

> **Note**: This project bundles the complete offline simulator (`app/src/main/assets/www/index.html`, satellite airport maps, voices, and emblem) served locally via `WebViewAssetLoader`, plus the native Kotlin `AndroidTtsBridge`, Android 8.0+ splash screen, adaptive launcher icon (with Android 13+ monochrome layer), memory trimming (`onTrimMemory`), and battery-saving lifecycle pause/resume.
