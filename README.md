<img src="docs/icon.png" width="96" alt="Flowi icon">

# Flowi

Personal budget planner for Android. Income is split across categories by rule, every expense is tracked against its category, and all data stays on the device.

**Stack:** Kotlin · Jetpack Compose · Material 3 · Room · WorkManager · only Android/Jetpack libraries, no third-party code · Android 8.0+ (API 26)
**Version:** 1.0.0 (what is in it and why: [docs/PLAN.md](docs/PLAN.md))

## Moving from 0.9.7

1.0.0 is a separate app for Android (`app.flowi`), so it does not replace 0.9.7 and cannot see its data. Export the data in 0.9.7, import the file in 1.0.0, check the report, and only then remove the old app.

## Functions

**Budget**
- Money you have now (the balances of your accounts, in your main currency), plus income, expenses and balance for the chosen period
- Categories with three allocation modes: percent of income, fixed monthly amount, fixed annual amount
- Percent categories share what is left after fixed ones and are capped at 100% in total
- Category types: spending or savings/fund
- Optional overdraft per category, with warnings when a category runs low
- Unallocated bucket for money not assigned to any category
- Every category has a line icon: picked by its name in all six languages, or chosen by you
- Long-press drag to reorder categories
- Subcategories (one level): an expense can go to a subcategory, the budget rule stays on the category above it
- Deleting a category that has expenses archives it: its expenses stay in history and stats

**Planning**
- Money left in a category at the end of a budget month can start fresh, carry over, or move to a savings category; overspending can carry over too. Carried amounts are stored per month, so past months stay as they were
- Safe to spend per day: what is left this month in spending categories and Unallocated, divided by the days left including today
- Forecast for the month, in total and per category: spent so far, the daily average for the days left, and recurring expenses still to come
- Savings goals with a target, an optional date, progress and the amount needed per month
- Debts and loans with partial repayments, an optional account whose balance they change, a due date and a reminder; they are never income or spending

**Accounts and currencies**
- Accounts (bank, card, cash...) with their own currency, icon, colour and starting balance; the balance is the starting balance plus income, minus expenses, plus and minus transfers
- Choose for each account whether it counts in the total; reorder, archive (its entries stay) and restore accounts
- Optional account groups with a subtotal in the main currency; groups can be collapsed
- Transfers between accounts, also between currencies (both amounts and the rate are kept); they are not income or spending
- Main currency: totals, budgets, stats and the AI summary are converted into it, each entry at the exchange rate of its date
- Exchange rates from Frankfurter (central-bank rates, all supported currencies including the hryvnia), downloaded at most once a day and only when an account uses another currency; saved rates work offline; a manual rate can replace them for any pair
- Currency converter
- Amounts are never converted 1:1 when a rate is missing: such accounts or entries are listed and the total is marked incomplete

**Income and expenses**
- One + button on every screen: it opens the choice Expense or Income, then a short window with the amount first; split and transfer are links in it. The small AI button beside it offers typing or speaking, and scanning a receipt
- Add, edit and delete income (source, amount, date) and expenses (category, amount, description, date), each on an account (the last used one by default)
- Undo: a deleted entry or category can be restored from the snackbar for a few seconds
- Split a single expense across several categories
- Date picker with a "today" shortcut
- Recurring income and expenses (daily, weekly, monthly, yearly, every N; until a date or a number of times): added by themselves, or waiting in an inbox for your OK; dates missed while the phone was off are caught up without duplicates
- Favourites: one tap on Home adds an entry you make often
- Tags, notes, a place (typed, or from one approximate position when you ask) and a photo (camera app or picker) on any entry; photos are saved smaller and without location or camera data

**Notifications (optional, each one can be turned on by itself)**
- Reminder before a recurring payment or a debt is due, entries waiting for your OK, and a category that is used up

**Stats and history**
- Charts by category, by day and by month
- Period filter: all time, this month, this year
- Configurable month reset day (the budget month can start on any day)
- Full history of income, expenses and transfers with search (notes, descriptions, places), filters by amount, date, account, category and tag, totals of the result, and saved filters
- Totals per tag
- This budget month against the last one (counted up to the same day), in total and per category, and income and spending of the last 6 months
- Worth knowing, worked out on the phone: the biggest categories, unusually high expenses, recurring payments that went up, the longest time without spending

**AI (optional)**
- Budget analysis by Gemini, ChatGPT or Claude in the app language, in a window of its own: a verdict, this month, what stands out, a forecast and what to do next. Nothing is sent before you press the button there, and the result is not saved
- Type or say an entry ("coffee 3.50 yesterday"): read on the phone without internet, or by the AI provider. You check and correct every entry before it is saved
- Scan a receipt: the AI provider suggests one entry per category; Flowi warns when they do not add up to the total. The picture is made smaller, loses its location and camera data, and is deleted unless you attach it
- Before the first text, the first picture and the first table go to a provider, Flowi says what is sent. With a text or picture go the names of your categories, accounts and tags, with a table only those of your categories; never your balances, budgets or the entries already in Flowi
- The budget analysis does send a summary of your budget: accounts with balances, categories, totals and recent entries
- Uses your own API key, saved with a button and then shown as saved, stored only on the phone and encrypted with an Android Keystore key; nothing is sent without confirmation

**Storage and backup**
- Data is stored in a local Room (SQLite) database; money is kept as exact cents, exchange rates as exact decimals, and every total is computed from the entries
- Nothing goes to Google's cloud backup or device transfer: data leaves the phone only as a file you export
- Export entries as a CSV table (period, columns and number style of your choice; the file is not encrypted, and Flowi says so)
- Import a CSV table from a bank or another app: choose what each column is, check the preview, map texts to categories; entries that already exist are marked and left out unless you add them
- Help for tables that do not fit: your AI provider rewrites a bank export or any other table (up to 1,000 lines) into Flowi's format after you agree to send it. An amount that is not in the original line is never used, lines that were left out are listed, and you check the same preview before anything is saved
- Or prepare the table yourself with the guide and an example, or copy a ready prompt into any other AI and paste its answer
- Export all data to a file, optionally encrypted with a password (AES-256-GCM, key from PBKDF2-SHA256 with 600,000 iterations); import detects encrypted, plain and 0.9.x files
- Full backup (.zip) with the photos of your entries, also encrypted when you set a password; the normal backup has no photos
- Automatic backup weekly or monthly to a folder you choose, keeping the last 3/5/10/20 files, optionally encrypted
- Backups from every earlier version (0.9.x) import correctly; every import is verified before it is saved, and Flowi shows a report of counts, totals and anything it had to correct
- Delete data by period, by category, or everything (settings and keys are kept)

**Security and privacy**
- Optional app lock with a 4–6 digit PIN, asked for on start and after the app was in the background longer than you choose (immediately, 1 minute or 5 minutes)
- Optional fingerprint or face unlock (strong sensors only); the PIN always works, and if the phone's fingerprints or faces change, biometric unlock turns itself off until you turn it on again
- The PIN is never stored: only a salted PBKDF2-SHA256 hash, sealed with a key that never leaves the phone's Keystore; after 5 wrong PINs the waits grow from 30 seconds to an hour, and restarting the app or the phone does not shorten them
- Forgot PIN: the app can be reset to a fresh install (all data deleted, after typing a confirmation word); exported backups stay
- Hide content in recent apps (on Android 12 and older this also blocks screenshots)
- Hide amounts: one tap on the eye in the Budget screen shows every amount in the app as ••••

**Personalisation**
- Settings sorted into four groups: money and budget; look and language; AI, reminders and security; your data
- Languages: English, Ukrainian, German, Slovak, Arabic (right-to-left layout), Chinese; numbers, dates and plural forms follow the language
- First-start pages: language and theme, your money now, starter categories, or restoring a backup
- Home layout: show, hide and reorder the blocks of the Budget screen
- Home-screen widgets: total money, safe to spend, one savings goal, one category, and quick add. They follow the theme and the hidden amounts; with the app lock on they show •••• unless you allow amounts in Settings
- Quick Settings tile "Add expense"
- Currencies: US dollar, euro, hryvnia, pound, zloty, koruna, rupiah (USD, EUR, UAH, GBP, PLN, CZK, IDR)
- Themes: Matcha, Midnight, Sakura, Cruel Angel, Mandarin (each has its own Flowi avatar inside the app); icons, account colours and charts use shades of the theme's own colour

**Accessibility**
- Screen readers hear amounts in words ("12 euros 50 cents") in every language, and every button has a name; swiping and dragging have actions in the TalkBack menu
- Touch targets of at least 48 dp for small buttons (days in calendars are smaller), layouts for large fonts

## Build

Open the folder in Android Studio or IntelliJ IDEA, wait for Gradle sync and run the `app` configuration. From the command line (Gradle runs on JDK 21 and downloads it when it is missing):

```
gradlew assembleDebug
gradlew testDebugUnitTest
gradlew assembleRelease
```

The release is signed with the debug key of the computer it is built on, so it installs over earlier builds from the same computer. Google Play needs a key of its own.

Room schemas are exported to `app/schemas/` and must be committed with every schema change.

## Structure

```
app/src/main/java/app/flowi/
  FlowiApplication.kt   app class and the small manual dependency container
  MainActivity.kt       entry point, startup state
  domain/model/         Money (exact cents), Category, Txn, settings
  domain/budget/        BudgetCalculator, budget periods (pure Kotlin, java.time)
  domain/currency/      currency table, exchange-rate lookups, conversion into the main currency
  data/db/              Room database, entities, DAOs, mappers
  data/repository/      budget, account, transfer, rate, settings and backup repositories
  data/recurring/       daily job for recurring entries
  data/notify/          notification channels and posting
  data/photo/           photos of entries: import, resize, cleanup
  data/place/           one approximate position and its name
  data/fx/              Frankfurter client and the daily exchange-rate job
  data/backup/          backup file format, automatic backup worker
  data/crypto/          Keystore secrets, encrypted backup files
  data/security/        app lock: PIN hashing, wrong-PIN waits, fingerprint key, reset
  data/legacy/          0.9.x import: parsing, planning, verification report
  data/ai/              AI providers: requests, answers, reading entries, preparing tables
  domain/smart/         entries from text without internet, checks of AI answers
  domain/insight/       month comparison, trend, unusual expenses, streaks
  domain/csv/           CSV reading, import checks and export (pure Kotlin)
  ui/csv/               CSV export and import screens, AI help for tables
  ui/onboarding/        first-start pages
  ui/widget/            home-screen widgets, their setup screen, Quick Settings tile
  ui/smart/             type, say or scan an entry and the review list
  domain/recurring/     recurring dates and rules (pure Kotlin)
  domain/plan/          savings goals, debts, carry-over, forecast
  domain/notify/        which notifications are due
  domain/search/        history filters
  ui/lock/              lock screen, PIN keypad and dialogs, fingerprint prompt
  ui/accounts/          accounts card, account, group and transfer dialogs
  ui/icons/             the line icons of the app, icon badges and the icon picker
  ui/entry/             the window for a new entry, category picker, tags, note, place, photo
  ui/plan/              savings goals, debts and the forecast
  ui/recurring/         recurring entries and the inbox
  ui/favourites/        one-tap entries on Home
  ui/tags/              managing tags
  ui/rates/             exchange rates in Settings, manual rates, converter
  ui/                   root app, theme, strings, components, dialogs and the
                        budget, stats, history and settings screens with their ViewModels
```
