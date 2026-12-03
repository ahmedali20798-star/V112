# Canon MultiCam Pro v5.0.0 — Discovery DEV

See [V5-DISCOVERY-DEV.md](V5-DISCOVERY-DEV.md) for the new workflow, test instructions and limitations.

---

# v4.2.4 Network compile hotfix

Fixes the custom DNS declaration for OkHttp 4.12.0; preserves network selection and socket retry behavior from v4.2.3. See NETWORK-COMPILE-HOTFIX.md.

# Canon MultiCam Pro v4.2.1 — Floating UI / Lint Hotfix

Complete source project assembled from the Google Drive v4.1 project and the v4.2 Floating UI patch. This is source code, not an APK. Android application ID: `com.canon.multicampro`; versionCode 421.

## Build with GitHub Actions
1. Extract all files into one folder. The root contains `app/`, `.github/`, `gradle/`, and `settings.gradle.kts`. Make sure hidden directories are included.
2. For a new repository, create an empty GitHub repository (no starter README). Open `PUSH_TO_GITHUB.bat` on Windows or `bash push_to_github.sh` on macOS/Linux. Git and credentials must already be configured. The scripts never force-push. For an existing repository, clone it and copy these files into the clone, review the changes, commit and push normally; do not overwrite its `.git` folder.
3. GitHub Actions workflow: `.github/workflows/build_apk.yml`. It installs JDK 17 and Gradle 8.7, assembles a debug APK and runs unit tests and Android lint. Download `CanonMultiCamPro-Diagnostic-Debug-APK` after a successful run.

## Local build
Install Android SDK API 34 and JDK 17, then run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` (Windows: `gradlew.bat`). The original project intentionally uses checksum-verified wrapper JAR download on first run; the JAR is not included in Drive. GitHub Actions uses installed Gradle instead.

## Features and limitations
See `README-UPDATE.md` for v4.2 features and acceptance checks (the patch-only installation steps there are not required for this full package). `README-BASE.md` preserves the original historical README, not a certification of this version. USB, Wi-Fi and recording engine source retained; previous Wi-Fi issues may persist. No APK build or hardware tests have been run for this assembled package. Backup workflow is not needed for the active build.

## v4.2.1 Lint hotfix (2026-12-03)
- The supplied v4.2 hotfix CI log shows Kotlin/Java compilation, APK assembly and unit tests completed, but Android Lint failed with two errors and eight warnings. Only the first error was printed.
- Restore display-cutout mode using explicit platform constants and guard ALWAYS on API 30+. Restore supported system-bar behaviors using explicit constants; deprecated/unknown values fall back to DEFAULT.
- Retain the maxWidth scope fix, floating controls, full-screen preview, exposure commands, and unchanged camera engine.
- Keep Android Lint fatal; print and archive the full text report on failure so every remaining issue is visible. No new lint suppressions or baselines.
- The second Lint error and eight warnings were not detailed in the supplied log; their identities are unverified. Android SDK/Gradle are not available in this review environment, so rerun GitHub Actions to validate the new package.
