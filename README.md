# Telegram Menu Hub (Android App + External Bot Server)

تطبيق أندرويد خفيف للقراءة فقط بدون تسجيل دخول، مربوط مباشرة بقوائم ومنشورات بوت تيليجرام الذي يعمل على سيرفرك الخارجي عبر **Firebase Firestore (`bot/data`)**.

---

## البنية المعمارية (Architecture)

1. **السيرفر الخارجي (`bot_server/`)**:
   - يشغّل بوت تيليجرام (`bot.py`) باستخدام `firebase-admin` ويكتب القوائم والأزرار والمنشورات تلقائياً في مستند Firestore `bot/data`.
2. **تطبيق الأندرويد (`app/`)**:
   - يفتح مباشرة بدون تسجيل دخول بحساب Google.
   - يقرأ القوائم والمنشورات لحظياً من `bot/data` فقط (للقراءة فقط)، ويبث/ينزّل وسائط تيليجرام مباشرة عبر `BOT_TOKEN`.

---

## 1) تشغيل البوت على السيرفر الخارجي (`bot_server/`)

### على VPS (Linux)
```bash
cd bot_server
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env
# ضع BOT_TOKEN و PRIMARY_ADMIN داخل .env وضع ملف firebase_key.json بجانب bot.py
python bot.py
```

### على Railway / Render / Fly.io / Docker
- استخدم المجلد `bot_server/` (`Dockerfile` و `Procfile` جاهزان).
- أضف متغيرات البيئة التالية في لوحة الاستضافة:
  - `BOT_TOKEN`: توكن البوت من `@BotFather`.
  - `PRIMARY_ADMIN`: رقم معرّف تيليجرام للمشرف.
  - `FIREBASE_KEY_JSON`: محتوى ملف `firebase_key.json` بالكامل (أو ارفع الملف واستخدم `FIREBASE_KEY_PATH=firebase_key.json`).
  - `FIRESTORE_DATABASE_ID` *(اختياري)*: اتركه فارغاً لقاعدة البيانات الافتراضية `(default)`.

---

## 2) ربط التطبيق وبناء ملف APK عبر GitHub Actions

تأكد من إضافة الـ Secrets التالية في **Settings → Secrets and variables → Actions** بمستودع GitHub:

| Secret | الوصف |
|---|---|
| `GOOGLE_SERVICES_JSON` | محتوى ملف `google-services.json` الخاص بنفس مشروع Firebase المربوط به البوت الخارجي (`package_name`: `com.aistudio.telegrammenuhub.qwrtxz`). |
| `BOT_TOKEN` | نفس توكن البوت (لتشغيل بث الصوت والفيديو وتنزيل الملفات مباشرة من خوادم تيليجرام). |
| `TELEGRAM_BOT_USERNAME` *(اختياري)* | اسم مستخدم البوت بدون `@` لزر "فتح البوت في تيليجرام" داخل الإعدادات. |
| `FIRESTORE_DATABASE_ID` *(اختياري)* | يضبط تلقائياً على `(default)` عند إضافة `GOOGLE_SERVICES_JSON` ليتطابق مع `firestore.client()` في البوت الخارجي. |

بعد إضافة الأسرار، شغّل الـ workflow **Build Android APK** (أو ادفع أي تحديث على GitHub) لتحصل على ملف `app-debug.apk` جاهز للتثبيت من قسم **Artifacts**.

---

## 3) قواعد أمان Firestore لمشروعك

في Firebase Console لمشروع البوت، ضع القواعد التالية (تسمح للتطبيق بقراءة `bot/data` فقط بينما يكتب البوت الخارجي بصلاحيات Admin SDK):

```javascript
rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    match /{document=**} {
      allow read, write: if false;
    }
    match /bot/{docId} {
      allow get: if docId == 'data';
      allow list, create, update, delete: if false;
    }
  }
}
```
