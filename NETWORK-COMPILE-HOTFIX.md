# v4.2.4 — Network compilation hotfix

The preceding GitHub Actions excerpt omitted the compiler's original diagnostic lines. Source review nevertheless identified a reproducible Kotlin error in NetworkBinder.kt: OkHttp 4.12.0 defines `Dns` as an ordinary Kotlin interface, not a `fun interface`. The lambda passed to `.dns` cannot be converted to that interface.

Fix: explicitly implement `okhttp3.Dns.lookup(hostname: String): List<InetAddress>` and continue using the existing Wi-Fi DNS resolver. No changes to protocol selection, socket binding retry, camera commands, USB engine, or floating UI behavior. The displayed version and Gradle version are 4.2.4 / 424.

CI: retained assembly, unit tests, Android Lint and quality report upload. Added a failure step to print compiler diagnostics from the Gradle log. Workflow path: `.github/workflows/build_apk.yml`.

Verification: reproduced the previous type mismatch with a local Kotlin harness using the actual Dns interface signature, compiled the corrected NetworkBinder against simulated Android/OkHttp APIs, and ran six harness checks (DNS, lazy Wi-Fi request, ENONET refresh, route preference, no cellular fallback, shutdown). These are not Android integration tests or a full APK build. Android SDK and real camera are unavailable in this environment. GitHub Actions must still verify the complete project. Wi-Fi connectivity has not yet been verified.

Use the whole ZIP as the source tree, or replace only NetworkBinder.kt to correct the confirmed error in the existing project. The original 4.2.3 archive is unchanged.
