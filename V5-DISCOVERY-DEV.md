# v5.0.0 Discovery development build

Base: v4.2.4 Network Compile Hotfix. This is a hardware-test milestone, not a commercial release.

## What is new
- In CAM A > CFG / CONNECT CAMERA, select FIND CAMERAS. A user-initiated, bounded scan uses Android NSD `_ptp._tcp.` and Canon EOS Utility SSDP search plus passive alive announcements. It never automatically connects to discovered devices; a candidate must be selected and CONNECT pressed. The IP and advertised port are populated automatically (SSDP defaults to 15740).
- PTP/IP initialization is now separated into a command/event pairing helper with validated replies, persistent existing client GUID and name, and camera GUID identity when present. Each stage is displayed in the slot and logged to Android logcat (CanonConnect). The existing PTP EVF implementation is retained; it is still experimental.
- Manual host, protocol, port, username and password settings remain available; CCAPI, AUTO and XC remain unchanged. No new Android runtime permissions or dependencies were added. Existing network binder remains in use.
- FloatingMonitorControls, monitor math/tools, USB driver, CCAPI driver, recording commands and workflow are unchanged. Only the configuration dialog and version label in CameraStudioScreen changed.

## R6 Mark II / Nokia 5.4 test
1. Close Canon Camera Connect, disconnect its active camera session, disconnect USB, disable VPN for the test.
2. On the camera select Connect to EOS Utility > Add a device to connect to, not Connect to smartphone. Join the same Wi-Fi or the camera's own access point from Android Settings. Keep the network even without internet. For first test use the camera access point if available.
3. Launch the app, CAM A > CFG > FIND CAMERAS. If it finds nothing, record the mDNS/SSDP diagnostics, then use the camera's current IP and explicit PTP_IP port 15740. Do not start simultaneous tests in several slots.
4. Select the candidate, then CONNECT. Watch for a confirmation on the camera and accept it. Report the last stage or error and any camera message. If the camera enters error 12 before the scan finishes, restart pairing and retry. A successful command ACK does not prove EVF or recording support.
5. If the scan and manual PTP/IP both fail, the next milestone is capturing the exact camera discovery traffic/behavior (EOS Utility pairing mode) and evaluating any initiator advertisement or camera-specific pairing extensions. Do not assume another port change will solve it.
6. CCAPI remains an independent option; it still requires activation where necessary and an active CCAPI endpoint. Test separately.

## Verification and limits
Six JVM checks ran locally with actual TCP loopback sockets and lightweight local JUnit assertion stand-ins: SSDP request/response/announcement, unrelated advertisements, merging, ACK parsing, rejection/malformed ACK, command/event loopback. The Android discovery source also compiled against local signature stubs. Neither substitutes for Android SDK build, Lint, or real camera tests. GitHub Actions still requires assembleDebug, testDebugUnitTest and lintDebug. No Android SDK is installed here.

This is an incremental discovery/pairing milestone, not a complete replacement of the camera protocol engine. Wi-Fi association remains manual; no Bluetooth pairing, Canon Camera Connect smartphone-protocol emulation, initiator advertising, automatic rediscovery on IP change, or new PTP/IP remote recording/AF implementation. Persistent client GUID and current in-session retry are inherited from v4.2.4. Actual camera support, pairing, EVF and stability are unverified. Existing USB recording should be regression-tested before distribution.

References (protocol facts only, no third-party source code copied into new modules):
- https://cam.start.canon/en/C012/manual/html/UG-07_Network_0050.html
- https://developer.android.com/develop/connectivity/wifi/use-nsd
- https://julianschroden.com/post/2023-05-10-pairing-and-initializing-a-ptp-ip-connection-with-a-canon-eos-camera/
- https://github.com/pulsar-trigger/pulsar-trigger (example of _ptp._tcp browsing, not R6 II verification)
