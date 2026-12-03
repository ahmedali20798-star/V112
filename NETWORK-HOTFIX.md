# v4.2.3 — Network binding hotfix

Observed on v4.2.2: `Binding socket to network 130 failed: ENONET` for CCAPI, PTP/IP and XC. The previous implementation cached a Network and returned its socket factory, which can become invalid after disconnect or network replacement.

Changes:
- Request local Wi-Fi on demand (no Internet capability required), with CHANGE_NETWORK_STATE permission, and release on repository shutdown.
- Resolve a fresh Wi-Fi network for new sockets, preferring a specific route to the camera IPv4 address; reject VPN/cellular fallback. Retry binding up to four times with short bounded delays. No process-wide bind or replay of recording commands.
- Resolve HTTP hostnames on Wi-Fi, and do not use an HTTP proxy for the camera.
- Keep UI and recording/USB drivers unchanged except the version label. Keep v4.2.2 protocol selection and strict CI checks.

Verification: five JVM scenarios with simulated Android networking/OkHttp APIs passed (lazy request/no cellular, stale network replacement, route preference, absent Wi-Fi, shutdown). These are not Android integration tests. APK build, Lint and real hardware connection remain unverified.

Test: disconnect USB, join camera Wi-Fi, accept staying connected without Internet, temporarily disable mobile data/VPN, check current camera IP, use one slot. Choose CCAPI only if the camera's API is enabled, or PTP/IP in EOS Utility pairing mode (experimental; recording not implemented). If ENONET disappears but TCP fails, check router isolation or camera mode/IP. Capture final messages for each protocol.
