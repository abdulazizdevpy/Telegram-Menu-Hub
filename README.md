# Telegram Menu Hub (Android)

تطبيق أندرويد (Kotlin + Jetpack Compose) لتصفح قوائم بوت تيليجرام المخزّنة في Firebase Firestore (`bot/data`) وبث وتنزيل الوسائط (صوت، رسائل صوتية، فيديو، مستندات، صور، ملصقات، صور متحركة) مباشرةً من خوادم تيليجرام.

## البناء التلقائي عبر GitHub Actions (APK)

يتضمن المشروع ملف سير عمل جاهز في `.github/workflows/build.yml` يعمل تلقائيًا عند كل `push` أو يدويًا عبر `workflow_dispatch` ويستخدم Gradle 9.3.1 مباشرةً دون الاعتماد على `gradlew` أو `gradle-wrapper.jar`.

### 1. إضافة المتغيرات السرية في GitHub
من إعدادات المستودع في GitHub: **Settings → Secrets and variables → Actions → New repository secret**، أضف:

- `GOOGLE_SERVICES_JSON`: محتوى ملف `app/google-services.json` الكامل من مشروع Firebase الخاص بك (ضروري لتسجيل الدخول عبر Google والاتصال بـ Firestore في الـ APK المبني على GitHub؛ وعند عدم إضافته ينجح البناء بملف مؤقت تجريبي)
- `BOT_TOKEN`: توكن بوت تيليجرام من `@BotFather`
- `PRIMARY_ADMIN`: رقم معرّف المشرف في تيليجرام (اختياري)
- `TELEGRAM_BOT_USERNAME`: اسم مستخدم البوت بدون `@` لرابط "تعديل في البوت" (اختياري)

### 2. تنزيل ملف APK
بعد اكتمال تشغيل الـ Workflow في تبويب **Actions**، نزّل الملف الجاهز للتثبيت من قسم **Artifacts** باسم:
`telegram-menu-hub-apk` (`app-debug.apk`).

> **تنبيه أمني:** لا تشارك ملف APK الذي يحتوي على `BOT_TOKEN` علنًا مع أشخاص غير موثوقين لأن ملفات APK يمكن فكها لاستخراج المفاتيح المضمنة فيها.
