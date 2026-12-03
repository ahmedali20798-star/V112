# v5.0.1 — PTP/IP session experiment

Field evidence: the R6 Mark II stored CanonMultiCamPro in Smartphone mode and returned 0x2002 to 0x9114 after PTP OpenSession succeeded. Other attempts timed out. This is not proof of wireless preview.

The unchanged standard path sends SetRemoteMode(1), SetEventMode(1). If and only if SetRemoteMode returns GeneralError, the new path tries SetEventMode(1), polls events, then probes for an existing EVF JPEG. It does not retry authentication or guess remote-mode values. It attempts reversible EVF property setup only when both original values are reported. A real JPEG is still required to mark preview ready. Logs include the startup responses. The fallback is experimental, not verified on R6 Mark II hardware. If rejected, capture CanonConnect logcat and use explicit PTP_IP rather than AUTO. Keep the existing camera pairing profile and use Connect to Smartphone. No USB, recording, CCAPI or floating-control changes.

References (protocol facts, no source copied): https://julianschroden.com/post/2023-05-10-pairing-and-initializing-a-ptp-ip-connection-with-a-canon-eos-camera/ ; https://sources.debian.org/src/libgphoto2/2.5.31-4/camlibs/ptp2/ptp.h
