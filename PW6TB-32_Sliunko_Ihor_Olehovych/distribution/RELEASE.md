# Збірка та підпис релізу «Аварійне живлення» 6.0.0

Документ описує, як отримати підписаний релізний пакет застосунку (ПЗ 27) і перевірити його перед публікацією.

## 1. Варіанти збірки

| Варіант | applicationId | Назва | Призначення |
|---|---|---|---|
| `fullRelease` | `ua.kpi.tv32.emergencypower` | Аварійне живлення | Публікація в Google Play |
| `demoRelease` | `ua.kpi.tv32.emergencypower.demo` | Аварійне живлення (демо) | Демонстрація: банер і водяний знак «ДЕМО-ВЕРСІЯ» у PDF |
| `fullDebug` | `ua.kpi.tv32.emergencypower.debug` | Аварійне живлення | Розробка, тести, звіти покриття JaCoCo |

Flavors задано у вимірі `edition` (`app/build.gradle.kts`); прапорець `BuildConfig.DEMO` вмикає обмеження демо-версії. Суфікси `applicationId` дозволяють встановити всі три варіанти на один пристрій одночасно.

## 2. Ключ підпису (keystore)

Ключ створюється один раз і зберігається поза репозиторієм:

```bash
keytool -genkeypair -v -keystore keystore/pw6-release.jks -storetype PKCS12 \
  -alias emergency-power -keyalg RSA -keysize 3072 -validity 10000 \
  -dname "CN=Ihor Sliunko, OU=TV-32, O=Igor Sikorsky Kyiv Polytechnic Institute, L=Kyiv, C=UA"
```

Паролі та шлях до ключа записуються у `keystore.properties` у корені проєкту:

```properties
storeFile=keystore/pw6-release.jks
storePassword=********
keyAlias=emergency-power
keyPassword=********
```

`keystore/`, `*.jks` і `keystore.properties` внесено в `.gitignore`: ключ і паролі не потрапляють у Git. Gradle читає файл через `java.util.Properties` і створює `signingConfigs.release`; якщо файлу немає (наприклад, у CI без секретів), release-збірка лишається непідписаною, а не падає. **Втрата ключа означає неможливість оновити застосунок у Google Play**, тому `.jks` і паролі слід зберігати в резервній копії (менеджер паролів, захищене сховище). Для публікації рекомендовано Play App Signing: Google зберігає ключ підпису застосунку, а цей ключ стає ключем завантаження (upload key).

## 3. Оптимізація та захист коду (R8)

У `buildTypes.release` увімкнено `optimization { enable = true }` (AGP 9): R8 видаляє невикористаний код і ресурси, перейменовує класи (обфускація) й оптимізує байт-код. Правила зберігання — у `app/src/main/keepRules/rules.keep`:

- `-keepattributes SourceFile,LineNumberTable` + `-renamesourcefileattribute SourceFile` — номери рядків у стеку викликів, які відновлюються за `mapping.txt`;
- `-keep class com.github.mikephil.charting.animation.** { *; }` — MPAndroidChart анімує графіки через рефлексію `ObjectAnimator` (сетер `setPhaseY`), без правила анімація в release не працює.

JSON серіалізується `kotlinx.serialization` без рефлексії, тому окремі правила для моделей не потрібні.

Файл `app/build/outputs/mapping/fullRelease/mapping.txt` (≈ 40 МБ) потрібно зберігати для кожної опублікованої версії й завантажувати в Play Console для деобфускації звітів про збої.

## 4. Команди збирання

```bash
./gradlew :app:assembleFullRelease :app:assembleDemoRelease   # підписані APK
./gradlew :app:bundleFullRelease                              # Android App Bundle для Google Play
./gradlew :app:pw6AllTests                                    # модульні, інтеграційні та UI-тести + покриття
```

Перед release-збіркою виконується `lintVital`: під час підготовки релізу він знайшов помилку в `backup_rules.xml` (виключення шляху `reports/`, який і так не входив до резервної копії) — правило виправлено.

## 5. Результати збірки

| Пакет | Розмір | dex | Примітка |
|---|---|---|---|
| `app-full-debug.apk` | 16,4 МБ | 19 файлів, 39,0 МБ | без R8, з налагоджувальною інформацією |
| `app-full-release.apk` | 1,87 МБ | 1 файл, 2,91 МБ | R8, у 8,8 раза менший |
| `app-demo-release.apk` | 1,87 МБ | 1 файл, 2,91 МБ | демо-варіант |
| `app-full-release.aab` | 4,47 МБ | — | Google Play формує з нього APK під кожен пристрій |

Копії підписаних пакетів лежать у `distribution/release/` (`emergency-power-6.0.0-full.apk`, `-demo.apk`, `-full.aab`).

Приклади перейменування з `mapping.txt`: `pw21.domain.BusSimulator -> ok`, `pw24.report.PdfReportWriter -> qj1`, `journal.OutageRecord -> eg1`, `pw27.release.ReleaseProbe -> js1`; клас `ChartAnimator` збережено keep-правилом.

## 6. Перевірка підпису

```text
$ apksigner verify --verbose --print-certs app-full-release.apk
Verifies
Verified using v2 scheme (APK Signature Scheme v2): true
Signer #1 certificate DN: CN=Ihor Sliunko, OU=TV-32, O=Igor Sikorsky Kyiv Polytechnic Institute, L=Kyiv, C=UA
Signer #1 certificate SHA-256 digest: fca5fd8ddcaee0c581758ed53a6c938b58f4376e2997428023d29509ac354bfa
Signer #1 key algorithm: RSA, key size (bits): 3072

$ keytool -printcert -jarfile app-full-release.aab
Owner: CN=Ihor Sliunko, OU=TV-32, O=Igor Sikorsky Kyiv Polytechnic Institute, L=Kyiv, C=UA
SHA256: FC:A5:FD:8D:DC:AE:E0:C5:81:75:8E:D5:3A:6C:93:8B:58:F4:37:6E:29:97:42:80:23:D2:95:09:AC:35:4B:FA
Valid from: Fri Nov 27 2026 until: Tue Apr 14 2054
```

Підпис v1 (JAR) не потрібен: `minSdk = 26`, а схему v2 підтримують усі Android 7.0+.

## 7. Перевірка на пристроях

| Пристрій | Екран | Варіант | Результат |
|---|---|---|---|
| Emulator «Medium Phone», Android 17 (API 37) | 1080×2400, 420 dpi | fullRelease, demoRelease | самоперевірка 8/8 за 628 мс; ручна перевірка ПЗ 21–27, crash-логів застосунку немає |
| Emulator «Tablet PW6», Android 17 (API 37) | 1600×2560, 320 dpi | fullRelease | самоперевірка 8/8 за 1318 мс; дворядкове компонування на планшеті |

Екран ПЗ 27 у встановленому пакеті показує варіант і тип збірки, SHA-256 сертифіката (збігається з `apksigner`), ім'я класу-маркера після R8 і контрольний список готовності до Google Play (6/6), а також запускає самоперевірку ключових функцій: математика АВР, CSV/JSON, класи MPAndroidChart після R8, стиснення фото, генерація PDF і читання PdfRenderer, калькулятор автономності, датчики ресурсів, DataStore.

Демонстраційне відео release-збірки: `distribution/demo/pw6_demo.mp4` (1 хв 51 с).

## 8. Публікація в Google Play

1. Play Console → «Створити застосунок», мова за замовчуванням — українська.
2. Заповнити сторінку з `google-play/uk-UA/listing.md`, додати графіку з `google-play/graphics/` і знімки екрана.
3. Розділ «Безпека даних» і політика конфіденційності — `google-play/privacy-policy.md` (застосунок не збирає даних).
4. Тестування → «Внутрішнє тестування»: завантажити `app-full-release.aab` і `mapping.txt`, додати тестувальників.
5. Після перевірки — «Закрите тестування» (для нових особистих акаунтів Google Play вимагає 12 тестувальників протягом 14 днів), далі «Робоча версія».
6. Для кожного оновлення збільшувати `versionCode` (`app/build.gradle.kts`).
