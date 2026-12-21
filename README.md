<img src="docs/icon.png" width="96" alt="Flowi icon">

# Flowi

Personal budget planner for Android. Income is split across categories by rule, every expense is tracked against its category, and all data stays on the device.

**Stack:** Kotlin · Jetpack Compose · Material 3 · Room · WorkManager · only Android/Jetpack libraries, no third-party code · Android 8.0+ (API 26)
**Version:** 1.0.0-alpha09 (in development, see [docs/PLAN.md](docs/PLAN.md))

## Functions

**Budget**
- Money you have now (the balances of your accounts, in your main currency), plus income, expenses and balance for the chosen period
- Categories with three allocation modes: percent of income, fixed monthly amount, fixed annual amount
- Percent categories share what is left after fixed ones and are capped at 100% in total
- Category types: spending or savings/fund
- Optional overdraft per category, with warnings when a category runs low
- Unallocated bucket for money not assigned to any category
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
- Sends a summary of the budget to Gemini, ChatGPT or Claude and shows the analysis in the app language
- Type or say an entry ("coffee 3.50 yesterday"): read on the phone without internet, or by the AI provider. You check and correct every entry before it is saved
- Scan a receipt: the AI provider suggests one entry per category; Flowi warns when they do not add up to the total. The picture is made smaller, loses its location and camera data, and is deleted unless you attach it
- Before the first text and the first picture go to a provider, Flowi says what is sent: the text or picture and the names of your categories, accounts and tags, but no balances, amounts or history
- Uses your own API key, stored only on the phone and encrypted with an Android Keystore key; nothing is sent without confirmation

**Storage and backup**
- Data is stored in a local Room (SQLite) database; money is kept as exact cents, exchange rates as exact decimals, and every total is computed from the entries
- Nothing goes to Google's cloud backup or device transfer: data leaves the phone only as a file you export
- Export entries as a CSV table (period, columns and number style of your choice; the file is not encrypted, and Flowi says so)
- Import a CSV table from a bank or another app: choose what each column is, check the preview, map texts to categories; entries that already exist are marked and left out unless you add them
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
- Languages: English, Ukrainian, German, Slovak, Arabic (right-to-left layout), Chinese; numbers, dates and plural forms follow the language
- First-start pages: language and theme, your money now, starter categories, or restoring a backup
- Home layout: show, hide and reorder the blocks of the Budget screen
- Home-screen widgets: total money, safe to spend, one savings goal, one category, and quick add. They follow the theme and the hidden amounts; with the app lock on they show •••• unless you allow amounts in Settings
- Quick Settings tile "Add expense"
- Currencies: US dollar, euro, hryvnia, pound, zloty, koruna, rupiah (USD, EUR, UAH, GBP, PLN, CZK, IDR)
- Themes: Matcha, Midnight, Sakura, Cruel Angel, Mandarin (the app icon follows the theme)

**Accessibility**
- Screen readers hear amounts in words ("12 euros 50 cents") in every language, and every button has a name; swiping and dragging have actions in the TalkBack menu
- Touch targets of at least 48 dp for small buttons (days in calendars are smaller), layouts for large fonts

## Build

Open the folder in Android Studio or IntelliJ IDEA, wait for Gradle sync and run the `app` configuration. From the command line:

```
gradlew assembleDebug
gradlew testDebugUnitTest
```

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
  data/ai/              AI providers: requests, answers, reading entries
  domain/smart/         entries from text without internet, checks of AI answers
  domain/insight/       month comparison, trend, unusual expenses, streaks
  domain/csv/           CSV reading, import checks and export (pure Kotlin)
  ui/csv/               CSV export and import screens
  ui/onboarding/        first-start pages
  ui/widget/            home-screen widgets, their setup screen, Quick Settings tile
  ui/smart/             type, say or scan an entry and the review list
  domain/recurring/     recurring dates and rules (pure Kotlin)
  domain/search/        history filters
  ui/lock/              lock screen, PIN keypad and dialogs, fingerprint prompt
  ui/accounts/          accounts card, account, group and transfer dialogs
  ui/rates/             exchange rates in Settings, manual rates, converter
  ui/                   root app, theme, strings, components, dialogs and the
                        budget, stats, history and settings screens with their ViewModels
```
