<div dir="rtl">

# SitakoBuildCreative 🇮🇷

> حالت کریتیو اختصاصی ساخت‌وساز برای سروایول Paper 1.20.1 با جداسازی اینونتوری در SQLite و دفتر ثبت بلوک بدون دراپ

**نسخه:** `1.0.0` · **پلتفرم:** `Paper 1.20+` · **جاوا:** `17+` · **فایل‌های سورس:** `9 اصلی / 1 تست`

---

## نحوه کارکرد پلاگین

به بیلدرها اجازه می‌دهد با `/buildcreative` در سرور سروایول ساخت‌وساز کنند بدون آنکه اقتصاد سرور آسیب ببیند. هنگام ورود به حالت ساخت، اینونتوری سروایول در SQLite ذخیره و ایزوله می‌شود، تمام بلوک‌های گذاشته‌شده در دفترچه بدون-دراپ ثبت می‌شوند تا با کندن آن‌ها آیتمی دراپ نشود و انتقال آیتم به چست‌ها مسدود می‌گردد.

## ویژگی‌های کلیدی

- جداسازی کامل و ایمن اینونتوری سروایول و کریتیو با دیتابیس SQLite.
- ثبت تمام بلوک‌های کریتیو برای جلوگیری از فارم بی‌نهایت آیتم (Zero-Drop Ledger).
- محدودسازی دقیق چست‌ها، دراپ آیتم و بلوک‌های غیرمجاز.

## دستورات (Commands)

| دستور | نحوه استفاده | توضیح |
| :--- | :--- | :--- |
| `/buildcreative` | `/buildcreative [survival|creative|grant|revoke|we|forcesurvival|list|info|reload]` | Toggle between Survival and Building-Only Custom Creative, or manage builder grants & WorldEdit |

## دسترسی‌ها (Permissions)

| نود دسترسی | پیش‌فرض | توضیح |
| :--- | :---: | :--- |
| `sitakobuildcreative.use` | `false` | Allows toggling between Survival and Building-Only Custom Creative |
| `sitakobuildcreative.worldedit` | `false` | Grants safe building-only WorldEdit access while inside Build Creative |
| `sitakobuildcreative.admin` | `op` | Allows granting, revoking, toggling WorldEdit, inspecting, and managing Build Creative players |
| `sitakobuildcreative.bypass` | `false` | Optional full bypass of Build Creative restrictions (not recommended for builders) |

## تنظیمات و پیش‌نیازها

- دیتابیس سبک و سریع **SQLite** (حالت WAL)
- بخش‌های `config.yml`: `prefix`، `actionbar`، `worldedit`، `session`، `block-ledger`، `blocked-items`، `blocked-item-suffixes`، `blocked-break-blocks`، `blocked-commands`

## بیلد و نصب (Build & Install)

</div>

```bash
mvn clean package
```

<div dir="rtl">

1. فایل `.jar` ساخته‌شده را از پوشه `target/` به پوشه `plugins/` سرور خود منتقل کنید.
2. سرور را ری‌استارت کنید تا فایل‌های تنظیمات پیش‌فرض ساخته شوند.

---

ساخته‌شده با ❤️ توسط **saeed1234** 🇮🇷 — توسعه‌دهنده پلاگین‌های اختصاصی ماینکرفت (**TakoMC / Sitako**)

</div>
