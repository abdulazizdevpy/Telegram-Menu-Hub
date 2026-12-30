# المكتبة الصوتية — دليل الإعداد والتشغيل الكامل

تطبيق أندرويد خفيف وسريع (للقراءة فقط وبدون تسجيل دخول) متزامن لحظياً مع بوت تيليجرام خارجي عبر **Firebase Firestore (`bot/data`)**، مع مشغّل صوتي فوري يدعم التخزين المؤقت المحلي والتحميل المسبق لبداية الملفات الصوتية والتنزيل المباشر.

---

## نظرة سريعة على البنية المعمارية

1. **مشروع Firebase (Firestore):**
   - يحفظ البوت جميع القوائم والأقسام الفرعية والمنشورات داخل مستند واحد: `bot/data`.
   - التطبيق يقرأ من `bot/data` فقط (قواعد أمان صارمة للقراءة فقط)، بينما يكتب البوت باستخدام صلاحيات `firebase-admin`.
2. **سيرفر البوت الخارجي (`bot_server/`):**
   - يعمل بلغة Python (`python-telegram-bot` + `firebase-admin`) لإضافة وتعديل القوائم والأقسام والملفات الصوتية والوسائط مباشرة من تيليجرام.
3. **تطبيق الأندرويد (`app/`):**
   - واجهة عربية داكنة بتجربة تصفح شجرية سريعة وبحث فوري، وبث مباشر للملفات الصوتية والوسائط من خوادم تيليجرام عبر `BOT_TOKEN`.

---

## أولاً: إنشاء وتكوين بوت تيليجرام

1. افتح تيليجرام وابحث عن **@BotFather**.
2. أرسل الأمر `/newbot` واتبع الخطوات لاختيار اسم ومعرّف للبوت.
3. انسخ **توكن البوت (`BOT_TOKEN`)** واحتفظ به في مكان آمن (لا تنشره داخل الكود العام).
4. لمعرفة **معرّف المشرف (`PRIMARY_ADMIN`)**: افتح **@userinfobot** أو **@raw_data_bot** وانسخ رقم الـ `ID` الخاص بحسابك.

---

## ثانياً: إعداد مشروع Firebase وقاعدة Firestore

1. افتح [Firebase Console](https://console.firebase.google.com/) وأنشئ مشروعاً جديداً (أو استخدم مشروعك الحالي).
2. **تفعيل Firestore Database:**
   - من القائمة الجانبية اختر **Build → Firestore Database → Create database**.
   - اختر قاعدة البيانات المطلوبة واحفظ **معرّف قاعدة البيانات (`FIRESTORE_DATABASE_ID`)** (يكون `(default)` لقاعدة البيانات الافتراضية أو الاسم المخصص الذي أنشأته).
3. **تطبيق قواعد الأمان (`firestore.rules`):**
   - من تبويب **Rules** في Firestore الصق القواعد التالية ثم اضغط **Publish**:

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

4. **إضافة تطبيق الأندرويد وتحميل `google-services.json`:**
   - من **Project Settings → General → Your apps** اضغط **Add app → Android**.
   - أدخل اسم الحزمة (Package name) بدقة:
     ```text
     com.aistudio.telegrammenuhub.qwrtxz
     ```
   - نزّل ملف **`google-services.json`** (ستحتاجه لبناء التطبيق).
5. **إنشاء مفتاح حساب الخدمة للبوت (`firebase_key.json`):**
   - من **Project Settings → Service accounts** اضغط **Generate new private key**.
   - احفظ الملف باسم `firebase_key.json` (يُستخدم فقط في سيرفر البوت الخارجي — **لا تضعه أبداً في `GOOGLE_SERVICES_JSON`** ولا ترفعه إلى مستودع عام).

---

## ثالثاً: إعداد وتشغيل بوت تيليجرام على السيرفر (`bot_server/`)

### الطريقة 1: التشغيل على خادم Linux / VPS

```bash
cd bot_server
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env
```

افتح ملف `bot_server/.env` وعدّل القيم التالية:

```env
BOT_TOKEN=YOUR_TELEGRAM_BOT_TOKEN
PRIMARY_ADMIN=YOUR_TELEGRAM_ADMIN_ID
FIRESTORE_DATABASE_ID=YOUR_FIRESTORE_DATABASE_ID
FIREBASE_KEY_PATH=firebase_key.json
```

ضع ملف `firebase_key.json` داخل المجلد `bot_server/` ثم شغّل البوت:

```bash
python bot.py
```

*(يُنصح بتشغيله كخدمة مستمرة عبر `systemd` أو `tmux`/`screen` ليبقى يعمل في الخلفية).*

### الطريقة 2: التشغيل على Railway / Render / Fly.io / Docker

- الملفان `bot_server/Dockerfile` و `bot_server/Procfile` جاهزان للنشر المباشر.
- اضبط مجلد الجذر على `bot_server` وأضف متغيرات البيئة التالية في لوحة الاستضافة:

| المتغير | المطلوب / الوصف |
|---|---|
| `BOT_TOKEN` | توكن البوت من `@BotFather`. |
| `PRIMARY_ADMIN` | رقم معرّف حسابك في تيليجرام (المشرف الرئيسي). |
| `FIRESTORE_DATABASE_ID` | معرّف قاعدة بيانات Firestore (أو اتركه `(default)` للافتراضية). |
| `FIREBASE_KEY_JSON` | محتوى ملف `firebase_key.json` بالكامل في سطر/نص JSON واحد *(بدلاً من رفع الملف)*. |

---

## رابعاً: إعداد وبناء تطبيق الأندرويد (APK) عبر GitHub Actions

لبناء ملف `app-debug.apk` تلقائياً بتوقيع ثابت عند كل تحديث:

1. افتح مستودعك على GitHub وانتقل إلى:
   **Settings → Secrets and variables → Actions → New repository secret**.
2. أضف الأسرار (Secrets) التالية:

| اسم السر (Secret) | القيمة المطلوبة |
|---|---|
| `BOT_TOKEN` | توكن بوت تيليجرام نفسه (لجلب روابط بث وتنزيل الملفات الصوتية والوسائط). |
| `GOOGLE_SERVICES_JSON` | محتوى ملف **`google-services.json`** بالكامل الخاص بتطبيق الأندرويد (`com.aistudio.telegrammenuhub.qwrtxz`). |
| `FIRESTORE_DATABASE_ID` | معرّف قاعدة بيانات Firestore نفسها التي يكتب فيها البوت. |
| `DEBUG_KEYSTORE_BASE64` *(موصى به لثبات التوقيع)* | محتوى ملف `debug.keystore.base64` من جذر المشروع لضمان ثبات توقيع ملف APK دائماً وإمكانية التحديث فوق النسخة المثبتة دون حذفها. |
| `PRIMARY_ADMIN` *(اختياري)* | رقم معرّف المشرف. |

3. انتقل إلى تبويب **Actions** في GitHub، اختر **Build Android APK** ثم اضغط **Run workflow**.
4. بعد اكتمال البناء بنجاح، نزّل ملف التطبيق من قسم **Artifacts** باسم **`audio-library-apk`** وفك الضغط لتثبيت `app-debug.apk` على جهازك.

---

## خامساً: البناء المحلي عبر Android Studio (اختياري)

1. انسخ `.env.example` إلى `.env` في جذر المشروع وضع قيمة `BOT_TOKEN` الحقيقية.
2. ضع ملف `google-services.json` داخل المجلد `app/`.
3. تأكد من تطابق قيمة `firestore_database_id` داخل `app/src/main/res/values/firebase_applet_config.xml`.
4. لفك ترميز مفتاح التوقيع الثابت محلياً (إن لم يكن موجوداً):
   ```bash
   base64 -d debug.keystore.base64 > debug.keystore
   ```
5. شغّل أمر البناء:
   ```bash
   ./gradlew :app:assembleDebug
   ```
   سيتم إنتاج الملف في: `app/build/outputs/apk/debug/app-debug.apk`.

---

## ملاحظات أمان مهمة

- **لا ترفع أبداً** ملفات `.env` أو `firebase_key.json` أو `debug.keystore` إلى مستودع GitHub عام (تم إدراجها بالفعل في `.gitignore`).
- تأكد دائماً أن `GOOGLE_SERVICES_JSON` يحتوي على ملف تطبيق الأندرويد (`google-services.json`) وليس مفتاح حساب الخدمة (`firebase_key.json`).
- تأكد من تطابق `FIRESTORE_DATABASE_ID` بين سيرفر البوت وإعدادات التطبيق لتظهر التعديلات فورياً.
