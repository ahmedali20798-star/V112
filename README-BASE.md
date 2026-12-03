# CanonMultiCamPro v4.0.0 — Hardened Release (Dark Studio Pro)

نسخة الإنتاج المحصّنة والنهائية لتطبيق **CanonMultiCamPro**، تم بناؤها بعد مراجعة هندسية شاملة لكافة الإصدارات السابقة (`CineMonitor v2.9 / v3.0`، `MultiCam V13–V14`، `MultiCam V19–V21`، و `v3.0.0 Clean Architecture`) ودمج جميع الإصلاحات الحرجة في بنية واحدة متكاملة.

## أبرز التحصينات في v4.0.0 Hardened
1. **دمج محرك البروتوكولات الرباعي (Quad-Protocol Engine):**
   - **Canon CCAPI (v1.0 حتى v1.4.0f):** دعم تلقائي لأحدث إصدارات الكاميرات (`EOS R1`, `R5 Mark II`, `R6 Mark III`, `R6 Mark II`, `R5C Photo`, `R8`, `R6`, `R7`).
   - **Canon XC Control Protocol (`/-wvhttp-01-/`):** دعم وضع السينما لكاميرا **EOS R5 C** و **C200/C300** مع مصادقة **RFC 2617 HTTP Digest** متكاملة (تضمين Query String، عداد `nc` متصاعد لمنع حلقات `401`، وإغلاق الجلسة عبر `NonCancellable`).
   - **USB-C OTG PTP (`0x04A9`):** إعادة دمج محرك USB المباشر مع التحقق الصارم من `Transaction ID` وكود الاستجابة `0x2001`، معالجة حزم `ZLP` على حدود 512/1024 بايت، وأولوية المقاطعة الفورية (`Priority Preemption`) لأوامر `REC ALL` و `Touch AF`.
2. **عزل شبكة الكاميرا (`NetworkBinder`):** ربط مقابس الشبكة وـ OkHttp بشبكة الـ Wi-Fi حصراً لمنع نظام أندرويد من توجيه اتصال الكاميرا (`192.168.x.x`) عبر بيانات الهاتف 4G/5G.
3. **مشرف الجلسات وسياسة إعادة الاتصال الزمنية (`CameraSessionActor` + `ReconnectPolicy`):**
   - منع تكرار نفس الكاميرا في أكثر من قناة (`claimIdentity`).
   - استبدال عداد الأخطاء الثابت بمراقبة زمنية (`1.5s` رصد تجمد البث، `4.0s` بدء إعادة الاتصال، نافذة `120s` للـ Wi-Fi مع Exponential Backoff + Jitter).
4. **حماية البث في موقع التصوير (Field Safety Suite):**
   - **Monotonic Frame Watchdog:** كشف تجمد الإطارات حتى لو استمرت استجابة الأوامر.
   - **Unexpected REC-Drop Alarm:** تنبيه بصري واهتزازي فوري إذا توقف التسجيل في أي كاميرا فجأة.
   - **Thermal & WakeLock Guard:** منع سكون المعالج ومتابعة حرارة الجهاز.
   - **Take Logger + CSV Export:** تسجيل اللقطات وتصدير ملف Markers متوافق مع **Adobe Premiere Pro** و **DaVinci Resolve**.

## طريقة الرفع إلى GitHub وبناء APK
1. فك الضغط عن `CanonMultiCamPro-v4.0.0-Hardened.zip`.
2. شغّل **`PUSH_TO_GITHUB.bat`** (ويندوز) أو **`./push_to_github.sh`** (ماك/لينكس) وألصق رابط المستودع؛ سيتم رفع كافة الملفات بما فيها `.github/workflows/build_apk.yml`.
3. افتح تبويب **Actions** في GitHub وحمّل ملف APK الجاهز من **`CanonMultiCamPro-v4.0.0-Hardened-debug-apk`**.
