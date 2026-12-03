# Canon MultiCam Pro 4.2.0 — Floating Monitor UI

Target: existing v4.1.0-Monitor source, package `com.canon.multicampro`. This archive is a drop-in source update, not the full project or an APK. Keep the original project and Git history.

## Install

1. Make a backup or Git branch of v4.1.0-Monitor.
2. Extract the `app/` directory into the root of the existing repository, merging folders. Replace `CameraStudioScreen.kt`, `MonitorTools.kt`, `MonitorMath.kt`, and `app/build.gradle.kts`, and add `FloatingMonitorControls.kt` under the same UI folder. Do not remove other files.
3. Keep the existing `.github/workflows/build_apk.yml`. Commit all five source/build files and push the branch; build with the existing workflow. In a local Android SDK setup use `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` (or `gradlew.bat` on Windows).
4. Verify that the main grid displays `CANON MULTICAM PRO v4.2`, and that Android app info reports `4.2.0-Floating` (versionCode 420).

## Layout and behaviors

- Fullscreen preview: existing immersive mode and Fill/Fit. Fill crops proportionally; Fit preserves the frame. Camera stream is not restarted when changing UI mode.
- Top left: multicam back control, camera label, confirmed REC indicator, connection type, battery/free storage and FPS.
- Right floating rail: circular REC/STOP, CLEAN, MIN/FULL, FILL/FIT. REC calls the same `MultiCamViewModel.setIndividualRecord` command with the current camera recording state. It uses the existing pending-command guard and disables PTP/IP recording as in v4.1; it does not modify camera recording transport.
- Bottom scrollable floating dock: LUT, false color, zebra (cycle existing thresholds), frame guides, rule-of-thirds grid, clean effects option, sync toggle, configuration, advanced controls.
- Left EXP control opens current exposure values. Tap a parameter for a non-modal floating selector. The existing PTP preset values or manual API input can be applied with APPLY; displayed camera telemetry remains authoritative. Do not assume all values are accepted by the lens, mode or protocol. ADV retains the previous dialog as a fallback.
- Double tap the preview in fullscreen to toggle Clean View. Android Back restores controls first, then returns to multicam. CLEAN: RAW hides effects; CLEAN: FX retains them. MIN retains the status and recording rail. No artificial recording state, delay or polling is added.

## Components

`CameraStudioScreen` owns state and ViewModel bindings. `CameraMonitorTile` retains frame decoding, crop mapping, overlays and immersive gesture routing. `FloatingMonitorControls` handles the status capsules, record rail, dock and exposure panel. `MonitorToolbar` keeps existing LUT file picker and effects; `MonitorMath` gains a grid option; grid rendering is a Canvas overlay, not pixel processing.

## Verification / limitations

Kotlin PSI syntax parser reported zero syntax errors in all four .kt files and the Gradle Kotlin script. This is not a complete Android/Compose compilation; Android SDK and a connected camera were not available. Hardware and layout tests remain required. Focus peaking, waveform/histogram, automatic fading, draggable controls and long-press settings are not part of this patch. Advanced connection settings remain a dialog. No USB, Wi-Fi, repository, recording or ViewModel logic is changed. The existing Wi-Fi transport limitations remain.

## Acceptance checks

- USB camera: compare REC/STOP response and confirmed telemetry with v4.1; ensure pressing once sends one command, and clean mode during recording does not stop it.
- Exposure: select ISO/shutter/aperture/WB, APPLY, compare app telemetry to camera display; check camera rejection behavior.
- FILL/FIT and grid: check aspect ratio and crop alignment, not stretched; check screen cutout and landscape controls on both small and large phones.
- CLEAN and MIN: verify no controls in clean mode, effects retained only if chosen, double tap restores, recording is unaffected.
- Cinematic tools: test LUT import and toggle, zebra thresholds, false color, frame ratios and thirds grid. Compare FPS with v4.1; no promise of measured latency until device testing.
- Multicam: test back navigation, synchronized recording and existing configuration dialogs.
