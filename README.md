<div dir="rtl">

# SitakoAntiCheat 🇮🇷

> پلاگین آنتی‌چیت پیشرفته و مرحله‌ای برای Paper 1.20.1 سروایول با پیش‌بینی فیزیک و بررسی آماری (از اخطار تا کیک خودکار)

**نسخه:** `1.0.0` · **پلتفرم:** `Paper 1.20+` · **جاوا:** `17+` · **فایل‌های سورس:** `13 اصلی / 1 تست`

---

## نحوه کارکرد پلاگین

حرکت، کامبت و تعامل بازیکنان را به‌صورت لحظه‌ای با سیستم امتیازدهی مرحله‌ای (`0/10` تا `10/10`) بررسی می‌کند. در سطوح پایین فقط گزارش ثبت می‌شود، در سطح `5/10` بازیکن به‌صورت نرم به جای قبلی برگردانده می‌شود (بدون کیک اشتباه در لگ)، و در صورت تکرار تقلب (`10/10`) هشدار به استف ارسال و بازیکن به‌صورت خودکار کیک می‌شود.

## ویژگی‌های کلیدی

- سیستم مرحله‌ای هوشمند (`0/10` ثبت -> `5/10` بازگشت حرکت -> `10/10` کیک خودکار).
- تحلیل فیزیک حرکت و بررسی‌های آماری کامبت با کمترین خطای مثبت (False Positive).
- مدیریت هشدارهای استف و مشاهده تخلفات زنده با دستور `/ac`.

## دستورات (Commands)

| دستور | نحوه استفاده | توضیح |
| :--- | :--- | :--- |
| `/ac` | `/ac [gui|alerts|profile|logs|reset|testmode|reload]` | SitakoAntiCheat admin control panel, alerts, profile & logs |

## دسترسی‌ها (Permissions)

| نود دسترسی | پیش‌فرض | توضیح |
| :--- | :---: | :--- |
| `sitakoac.alerts` | `op` | Receive live anticheat alerts and toggle /ac alerts |
| `sitakoac.profile` | `op` | Inspect player VL profiles and violation logs |
| `sitakoac.admin` | `op` | Open /ac gui, toggle checks, switch enforcement modes, reset VLs, and reload |
| `sitakoac.bypass` | `false` | Optional bypass permission (only active when settings.bypass-permission-enabled is true) |

## تنظیمات و پیش‌نیازها

- دیتابیس سبک و سریع **SQLite** (حالت WAL)
- ادغام‌های اختیاری: `SitakoRanks`، `SitakoModerate`، `SitakoItems`، `SitakoElevator`
- بخش‌های `config.yml`: `settings`، `messages`، `checks`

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
