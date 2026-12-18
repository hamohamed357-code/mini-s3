# Mini Amazon S3 (Object Storage Service) — Java

مشروع كامل بجافا بس، من غير أي مكتبات خارجية (بيستخدم الـ JDK بس). محتاج **JDK 11 أو أحدث**.

## التشغيل السريع (واجهة Swing)

```
.\run.bat gui       (Windows PowerShell; in cmd use run.bat gui)
./run.sh gui       (Linux / macOS)
```

الأمر ده بيشغّل **السيرفر أوتوماتيك** (على بورت 8080 لو مش شغال) ويفتح **نافذة البرنامج**:

1. اكتبي username و password واضغطي **Create account** (أول مرة) أو **Log in**.
2. **New bucket**: تعملي bucket بالاسم والـ access (private أو public-read).
3. اختاري bucket من القايمة اللي على الشمال، فتظهر الـ objects اللي جواه على اليمين.
4. **Upload...** ترفعي ملف أو أكتر، و**Download...** (أو دبل كليك على الملف) تحمّلي، و**Delete** تمسحي.
5. **Public / Private** تغيّري الـ permission للـ bucket أو الـ object، و**Details** تشوفي الـ metadata كاملة
   (filename, size, content type, upload date, ETag, owner, ID)، و**Copy URL** تنسخي رابط الـ object.
6. **Open by name...** تفتحي bucket بتاع مستخدم تاني (مثلاً public-read) وتشوفي الـ permissions شغالة:
   الـ private هيدّي Access denied، والـ public هتقدري تعرضيه وتحمّليه.

لو السيرفر شغال على جهاز تاني: `java -cp out Gui http://<ip>:8080`.

## التشغيل (السيرفر والعرض التجريبي)

### Windows
```
run.bat demo     ← يشغّل عرض تجريبي أوتوماتيك يجرّب كل الـ features
run.bat          ← يشغّل السيرفر على http://localhost:8080
run.bat 9000     ← نفس الحاجة بس على بورت تاني
```

### Linux / macOS
```
chmod +x run.sh
./run.sh demo
./run.sh
```

### أو يدوي
```
mkdir out
javac -d out *.java
java -cp out Demo      # العرض التجريبي
java -cp out Main      # السيرفر (اختياري: java -cp out Main <port> <dataDir>)
```

البيانات بتتحفظ في فولدر `data/` (الـ metadata في `data/metadata.db` والملفات في `data/storage/`)،
فبتفضل موجودة حتى لو قفلت السيرفر وشغلته تاني.

## هيكل المشروع (الـ Components)

| الملف | الدور |
|---|---|
| `Main.java` | نقطة التشغيل، بتشغّل السيرفر |
| `RestServer.java` | **REST API** + الـ routing + object upload/download service + bucket management |
| `StorageLayer.java` | **File storage layer**: بيخزّن bytes الملفات على الهارد (`data/storage/<bucket>/<id>`) |
| `MetadataDB.java` | **Metadata database**: users / buckets / objects metadata، بيتحفظ في ملف |
| `Models.java` | الـ models: `User`, `Bucket`, `ObjectMeta`, `Acl` |
| `AuthService.java` | **Authentication**: تسجيل، login بـ Bearer token، و HTTP Basic. الباسوردات متشفّرة (PBKDF2 + salt) |
| `PermissionManager.java` | **Authorization / Permission manager**: قواعد private و public-read |
| `Json.java` | كتابة وقراءة JSON بسيطة |
| `ApiException.java` | أخطاء HTTP |
| `Gui.java` | **واجهة Swing** (login، buckets، objects، upload/download، permissions) |
| `S3Client.java` | مكتبة الاتصال بالـ REST API (بتستخدمها الواجهة) |
| `Demo.java` | عرض تجريبي واختبار أوتوماتيك (38 check) |

## الـ Features

- Create / list / delete buckets (الحذف بيترفض لو الـ bucket فيه objects)
- Upload / download / list / delete objects
- Unique object ID (UUID) لكل رفع، وممكن تحدد key بنفسك أو السيرفر يولّده
- Download بالـ key أو بالـ ID
- Metadata لكل object: filename, size, content type, upload date, ETag (MD5), owner, acl
- Authentication: register / login (Bearer token صالح 24 ساعة) أو Basic Auth
- Permissions: `private` و `public-read` على الـ bucket وعلى الـ object

## قواعد الـ Permissions

- صاحب الـ bucket: يعمل أي حاجة.
- أي حد تاني: ممنوع يرفع أو يمسح أو يغيّر permissions.
- Bucket `public-read`: أي حد (حتى من غير login) يقدر يعمل list ويحمّل كل الـ objects.
- Object `public-read`: أي حد يقدر يحمّله حتى لو الـ bucket private.
- بدون login → `401`، ومسجّل بس مش مسموح له → `403`.

## الـ REST API

| Method | Path | الوصف |
|---|---|---|
| POST | `/auth/register` | `{"username","password"}` |
| POST | `/auth/login` | بيرجّع `token` |
| GET | `/buckets` | الـ buckets بتاعتي |
| PUT | `/buckets/{bucket}` | إنشاء bucket (اختياري `?acl=public-read`) |
| DELETE | `/buckets/{bucket}` | حذف bucket فاضي |
| PUT | `/buckets/{bucket}/acl?value=public-read` | تغيير permission الـ bucket |
| GET | `/buckets/{bucket}/objects` | list objects (اختياري `?prefix=`) |
| POST | `/buckets/{bucket}/objects` | رفع object بـ key يتولّد أوتوماتيك |
| PUT | `/buckets/{bucket}/objects/{key}` | رفع object بـ key تحدده (لو موجود بيتبدّل) |
| GET | `/buckets/{bucket}/objects/{keyOrId}` | تحميل |
| GET | `/buckets/{bucket}/objects/{keyOrId}/metadata` | الـ metadata |
| PUT | `/buckets/{bucket}/objects/{keyOrId}/acl?value=private` | تغيير permission الـ object |
| DELETE | `/buckets/{bucket}/objects/{keyOrId}` | حذف object |

الـ Authorization header: `Authorization: Bearer <token>` أو Basic.
وقت الرفع ممكن تبعت: `Content-Type`، `X-Filename` (أو `?filename=`)، `X-Acl` (أو `?acl=`).
الـ body بيكون محتوى الملف نفسه (raw). أقصى حجم 100MB. اسم الـ bucket: حروف صغيرة وأرقام و `-` (3 إلى 63 حرف).

## أمثلة curl (Linux / macOS / Git Bash)

```bash
B=http://localhost:8080

# 1) تسجيل ودخول
curl -X POST $B/auth/register -d '{"username":"alice","password":"secret1"}'
TOKEN=$(curl -s -X POST $B/auth/login -d '{"username":"alice","password":"secret1"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')

# 2) bucket
curl -X PUT  $B/buckets/my-bucket -H "Authorization: Bearer $TOKEN"
curl         $B/buckets            -H "Authorization: Bearer $TOKEN"

# 3) رفع ملف
curl -T report.pdf $B/buckets/my-bucket/objects/report.pdf \
     -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/pdf" -H "X-Filename: report.pdf"

# 4) list + metadata + تحميل
curl $B/buckets/my-bucket/objects                      -H "Authorization: Bearer $TOKEN"
curl $B/buckets/my-bucket/objects/report.pdf/metadata  -H "Authorization: Bearer $TOKEN"
curl -o downloaded.pdf $B/buckets/my-bucket/objects/report.pdf -H "Authorization: Bearer $TOKEN"

# 5) نخلّي الملف public وأي حد يحمّله من غير login
curl -X PUT "$B/buckets/my-bucket/objects/report.pdf/acl?value=public-read" -H "Authorization: Bearer $TOKEN"
curl -O $B/buckets/my-bucket/objects/report.pdf

# 6) حذف
curl -X DELETE $B/buckets/my-bucket/objects/report.pdf -H "Authorization: Bearer $TOKEN"
curl -X DELETE $B/buckets/my-bucket            -H "Authorization: Bearer $TOKEN"
```

على Windows PowerShell استخدم `curl.exe` (مش `curl`) والأسهل تجرّب الـ API من **Postman** أو من `Demo`.
