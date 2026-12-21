# Flowi 1.0.0: implementation plan

Starting point: version 0.9.7, as in `C:\Users\skoty\Documents\Work\Programing\Phone\budget_planner2`. Its source and Gradle files are byte-for-byte the same as `skotytaka/flowi` on GitHub. All work happens in that local folder, on the local branch `v1-dev`, with one local commit per feature. **Nothing is ever pushed.**

## 0. Decisions (20 Dec 2026)

1. applicationId becomes `app.flowi` now. 0.9.7 stays installed side by side as a safety net; data moves by export → import. The `jb_v3` migration code still exists and is tested, and the same code verifies every imported 0.9.7 file.
2. Robolectric is allowed as a test-only dependency.
3. New screens must work in all 5 existing themes. No new dark/light variants.
4. Entries are the source of truth. Cached `spent`/`total_money` are recalculated, and a migration report lists every category and total that changed. No opening-adjustment rows.
5. Expenses of deleted categories go to an archived category with the same name.
6. Library versions: stable only, pinned (see Phase 1a).
7. **minSdk 26.** No custom PBKDF2 and no desugaring: `PBKDF2WithHmacSHA256` and `java.time` are available natively.
8. **PIN hash** = PBKDF2-SHA256(PIN, salt), then HMAC-SHA256 with a non-exportable Keystore key, so a copied hash cannot be brute-forced off the device. **Backup password**: PBKDF2-SHA256 with 600,000 iterations.
9. **Phase 1 is split:** 1a (rename, toolchain, Room, legacy migration, tests), stop for data verification; then 1b (code split, backups, crypto, undo, selective delete, RTL).
10. **Unallocated is a real category row** with `is_unallocated = 1`, never `category_id NULL`.
11. **Category names are unique among non-archived categories only.**
12. Before Phase 3 I propose what the home "total" means once accounts exist.

## Status

| Phase | State | Version |
|---|---|---|
| 1a Foundation, data | Done (local commits up to `8c12121`) | 1.0.0-alpha01 |
| 1b Structure and safety | Done, checked by the owner on the phone | 1.0.0-alpha02 (versionCode 101) |
| 2 Security and privacy | Done, checked by the owner | 1.0.0-alpha03 (versionCode 102) |
| 3 Accounts and multiple currencies | Done, awaiting the owner's manual check | 1.0.0-alpha04 (versionCode 103) |
| 4 Everyday tracking | Done, awaiting the owner's manual check | 1.0.0-alpha05 (versionCode 104) |
| 5 Planning | Done, awaiting the owner's manual check | 1.0.0-alpha06 (versionCode 105) |
| 6 Insights and AI | Done, awaiting the owner's manual check | 1.0.0-alpha07 (versionCode 106) |
| 7 Convenience and polish | Done, awaiting the owner's manual check; Slovak bank presets wait for sample files | 1.0.0-alpha08 (versionCode 107) |
| Full test and fixes | Done (automated tests, lint and a test copy on the phone); AI analysis, typed entries and receipts checked with Claude; fingerprint and voice wait for the owner | 1.0.0-alpha09 (versionCode 108) |
| Release | Built and tested, awaiting the owner's manual check; not committed, at the owner's request | 1.0.0 (versionCode 109) |

**1b notes.** Room schema stays v1 (no migration needed; alpha01 data is kept as is). Item 2's planned "export old data" button is on a screen shown instead of the app when the `jb_v3` move fails; the app no longer runs on the old data in that case. Charts keep a left-to-right axis in Arabic. Amount fields also accept a comma as decimal separator. Desugaring (item 9) was dropped by decision 7.

**3 notes.** Room schema v2 with a hand-written `Migration(1,2)` (tested with `MigrationTestHelper` under Robolectric). The default account is named in the app language ("Main", "Основний", "Hauptkonto"...). Home total = balances of active accounts counted in the total, at the latest rate; archived accounts are not counted (archiving one with a balance warns). Group subtotals count the same accounts as the total. Exchange rates come from Frankfurter's v2 `/rates` endpoint (blend of central banks; ECB has no UAH, the blend includes the National Bank of Ukraine). The daily job sends nothing while every account is in the main currency; "update now" works at most every 10 minutes. History rates are downloaded only for the dates of entries in other currencies. A manual rate wins for its pair (both directions, every date) until cleared. Entries without any rate are left out of budgets and stats with a note, never 1:1. Backup format 3; format 2 and 0.9.x files import into one default account.

**4 notes.** Room schema v3, `Migration(2,3)`; backup format 4. No boot receiver: WorkManager keeps its jobs over a restart, and every app start catches up too. Recurring entries use the unique `(rule_id, occurrence_date)` key; a start date in the past back-fills at once (the dialog says so); resuming a paused rule does not back-fill the pause; an automatic rule whose account or category is archived goes to the inbox. "Category used up" fires at remaining 0 or below, once per category and budget month. Notification settings belong to the phone and are not in backups. An entry with several tags counts in full for each. Subcategories are one level deep, names are unique across all categories. Search runs in memory, not with SQL `LIKE`, because SQLite ignores case only for ASCII letters. Photos are re-encoded (at most 2000 px), kept in app storage under a random name, and deleted a minute after their entry; the `.zip` backup is encrypted in authenticated pieces (`StreamCrypto`) so it never has to fit in memory. The place lookup uses the phone's geocoder, which on most phones asks Google; the app says so before the first use.

**5 notes.** Room schema v4, `Migration(3,4)`; backup format 5. Carrying starts with the budget month after the one it was turned on in. Rows of past months never change; the current month's amount follows entries of the last month and the category's present budget rule. After a change of the reset day this month's rows move to the new month start and are fixed. "Move to savings" moves budget between categories, not money between accounts. Goal progress is what was entered in the savings category (ever) plus "already saved before". The forecast leaves out of the daily average: entries made by recurring rules, and fixed-amount or savings categories paid on a single day. Debts are not income or spending; with an account they change its balance, in that account's currency. Deleting entries by period does not touch debts.

**2 notes.** Lock settings, the PIN record and the wrong-PIN state live in their own SharedPreferences file (`flowi_security`), outside the database, so they are read before anything else and never travel in backups. The PBKDF2 iteration count is measured on the phone when the PIN is set (about 250 ms, between 50,000 and 2,000,000) and stored with it. A fingerprint unlock also clears the wrong-PIN count. While locked, the app's screens are not composed, so their unsaved state (an open dialog) is reset; the open tab is kept since alpha09. The lock timer pause for system screens covers every `ActivityResultLauncher` (via `rememberLockAwareLauncher`) and the biometric prompt; opening the GitHub link in About is not paused. On Android 8.0/8.1 the theme is AppCompat-based because the androidx.biometric fingerprint dialog needs it there. "Hide amounts" does not mask the AI analysis text or amounts being typed into fields.

---

**6 notes.** No schema change. Models: `gemini-3.5-flash-lite` (the old `gemini-2.0-flash` was shut down in June 2026), `gpt-6-luna` (`gpt-4o-mini` ends in January 2027), `claude-haiku-5-5`; still plain HTTP without a library. The JSON schema has no names in it, because providers may keep a schema longer than a message; names are only in the prompt. Every value from a provider is checked against the user's own data: unknown categories, accounts and tags are dropped, an entry without a usable amount is left out. Speech opens the phone's own speech dialog (`ACTION_RECOGNIZE_SPEECH`, offline preferred) instead of `SpeechRecognizer`, which would need the microphone permission. Consent is stored per provider, separately for text and pictures, and is not exported. When the provider cannot be reached, text is read on the phone. Review follows the same overdraft rule as the entry dialogs. The comparison counts both months up to the same day; MAD counts as at least 5 % of the median, minimum history 8 expenses in a year.

**7 notes.** No schema change. New library: `androidx.glance:glance-appwidget` 1.2.0 (stable). CSV import does not apply the overdraft rule to history; text → category choices are not stored, earlier entries with the same description give the suggestion. No bank presets: they wait for sample exports from Tatra banka, Slovenská sporiteľňa and VÚB. Arabic keeps the digits 0-9. The home layout is part of the data and travels in backups; entries waiting for an OK and missing-rate notices are always shown. The first-start pages appear only on an empty install. Widgets only read data; they are redrawn when data, settings, rates or the lock change, by the daily job and after a rate download. With the app lock on they hide amounts unless "Show amounts in widgets" is on (kept with the lock settings, not in backups). The widget progress bar fills from the phone's reading side, which can differ from the app's language. The tile and the widget list use the phone's language until the tile was opened once. Amounts are put into words for screen readers in one place (`ui/components/Speech.kt`), which works on the finished text. Calendar days stay smaller than 48 dp because seven must fit in a row.

**alpha09 notes.** No schema change. One amount may be at most 999,999,999,999.99 (`Money.MAX_MINOR`), in dialogs, CSV files and backups; larger ones used to stop the app at every start. Dialogs keep their buttons above the keyboard and stay open with a message when the amount is missing or invalid. The activity handles rotation and dark mode changes itself, so open dialogs keep their input. "Today" is refreshed while the app is open. Rates are downloaded as soon as an account needs one that is missing. Known and left open: a tag that is typed but not added with its button is not saved with the entry; a new user whose money is only a starting balance (no income yet) has empty percent categories, so expenses there need the overdraft.

**1.0.0 notes.** Room schema v5: `category.icon`, a key of `kPickIcons`, empty = chosen by the name (`IconGuess`). The backup format number stays 5; the icon is an optional field, so older files import and older versions ignore it. Emoji and Material icons are replaced by one set of line icons (`ui/icons`); account icons saved as emoji are mapped to it, and an emoji the owner typed stays. Account and chart colors are ten shades derived from the theme's accent (`AppThemeData.shades`); an account stores only its place in that list. The + menu is shorter: + offers Expense and Income (split and transfer are links in that window), the small AI button beside it offers typing or speaking and a receipt, and the separate Add income button on Home was removed. Settings are in groups (money, look, AI/reminders/security, data, about) with an icon on each section. The API key is saved with a button and shown as saved. A failed analysis can always be tried again: a missing key used to leave the window without a button. The AI analysis asks for a fixed JSON form (`AnalysisProtocol`) and shows it in parts; its first page says what is sent and replaces the confirmation dialog. The summary now also has the comparison with last month and the last 6 months. The release build is signed with the debug key so it can install over alpha09; a Google Play key is still to be made by the owner. Going back to alpha09 after the update is not possible with the same data (schema v5), only through a backup file. CSV import can have a table rewritten by the AI provider (`data/ai/CsvTidy`): batches of 40 lines, at most 1,000, with its own consent per provider; the answer becomes a normal CSV and goes through the same preview. Amounts are checked against the original line, dates and signs are not.

## 1. Current architecture (0.9.7)

| File | Lines | What it does |
|---|---|---|
| `MainActivity.kt` | 290 | `ComponentActivity`. Loads `AppState` from SharedPreferences `jb_v3` key `data`, auto-saves the whole state as JSON with a 300 ms debounce (`snapshotFlow { state.toJson() }`). Animated theme, bottom nav with 4 tabs, quick-add FAB (income, expense, split). |
| `Models.kt` | 464 | Data classes `Category`, `Expense`, `Income`; `AppState` (Compose snapshot state: `mutableStateMapOf`/`mutableStateListOf`); all mutations as extension functions; date helpers; the budget math (`percentBaseFor`, `computeUnallocatedFor`, `remainingFor`, `spendStatus`, `budgetMonthRange`, `filterByPeriod`). |
| `Screens.kt` | 921 | Home (period chips, balance header, category cards with swipe edit/delete and long-press drag reorder, Unallocated card), Stats (donut and bar charts, AI button with confirmation), History (expenses or income, filter chips, edit, delete), Settings (accordion: language, theme, currency, reset day, backup, AI key, about, reset). |
| `Components.kt` | 1001 | Shared UI: animated money counter, category card, history row, accordion, charts, swipe-reveal, drag-and-drop state, date field and calendar picker. |
| `Dialogs.kt` | 702 | Income, category, spend, edit expense, edit income, split expense, confirm. Input parsed with `toDoubleOrNull()`. |
| `Ai.kt` | 301 | Builds a text summary of the budget and calls Gemini, OpenAI or Anthropic with `HttpURLConnection`. Error hints. |
| `Strings.kt` | 586 | `kLanguageNames`, `kCurrencies` (display name → symbol), `kT` map of maps, about 110 keys per language. `t(tr, key)` lookup. |
| `Theme.kt` | 64 | `AppThemeData(bg, fg, cardBg, accent)`, 5 themes (`black` is shown as Midnight), semantic colours. |

There is no ViewModel, no repository, no coroutines outside the UI, and one placeholder unit test. Dependencies are Compose, Material 3, core-ktx, lifecycle and activity only. AGP 9.0.1 (built-in Kotlin), Gradle 9.2.1, Kotlin 2.0.21, compileSdk/targetSdk 35, Java 11.

## 2. Current data model

Stored as one JSON object:

```
total_money: Double            // running sum of incomes (expenses never subtract)
language, theme, currency      // currency is a display NAME: "Dollar", "Euro", "Hryvnia"...
month_reset_day: Int (1..31)
category_order: [String]
ai_provider: String, ai_api_key: String   // key in plain text
categories: { "<name>": { value: Double, mode: "percentage"|"monthly"|"annual"|"unallocated",
                          overdraft: Bool, spent: Double, kind: "spending"|"saving" } }
expenses: [ { category: <name>, amount: Double, description, date: "yyyy-MM-dd", split_id? } ]
incomes:  [ { source, amount: Double, date } ]
```

Facts that matter for the migration:

- Categories are keyed **by name**. Expenses point to categories by name. Renaming rewrites every expense.
- `spent` is a **cached** total stored on the category, updated by every mutation and clamped at 0. It can drift from the real sum of expenses. Deleting a category keeps its expenses (they become orphans that point to a name that no longer exists). Re-creating a category with the same name starts at `spent = 0` while the old expenses still exist.
- `total_money` is also cached. It should equal the sum of incomes, but an imported backup can carry any value.
- `__unallocated__` is a pseudo-category (mode `unallocated`) created on the first expense to Unallocated. Its allocation is computed, not stored.
- Percent values are `Double` (for example `33.5`). Money is `Double` everywhere, rounded only when displayed.
- Old backups may lack `kind` (guessed from the name), have the retired themes `white`/`hacker`, or hand-typed dates (normalised on load).
- The budget math for "all time" uses `total_money` and cached `spent`; for "month"/"year" it filters the lists and sums.

## 3. Risks I see

1. **Changing the applicationId breaks in-place upgrade.** Android treats `app.flowi` as a different app from `com.example.budget_planner`. Installing 1.0.0 will not replace 0.9.7, and the new app **cannot read** the old app's `jb_v3` SharedPreferences. The automatic "migrate jb_v3 on first launch" only works if the applicationId stays the same. With the rename, the real upgrade path is: export JSON in 0.9.7 → import in 1.0.0. See question 1.
2. **Cached `spent` and `total_money` can disagree with the lists.** "Verify counts and totals match" needs a definition of truth. See question 4.
3. **Double → Long cents.** Rounding each stored Double to cents with `HALF_EVEN` (via `BigDecimal(value.toString())`) is safe for amounts typed by a user. Percent values become basis points (`Int`, 33.5% → 3350). The 100% cap becomes exact integer math. Allocations then need a rounding rule: I will hand out the cents remainder so that allocations always sum exactly to the base (largest-remainder method), and test it.
4. ~~PBKDF2 on API 24–25~~: resolved by minSdk 26.
5. ~~`java.time` desugaring~~: resolved by minSdk 26.
6. **Room needs KSP** (`com.google.devtools.ksp`, Google's annotation processor). With AGP 9's built-in Kotlin, KSP must be a recent 2.x version, and Kotlin may need to move from 2.0.21 to a newer 2.x. Risk of a Gradle sync fight in Phase 1; I will pin versions that work together and verify with a build.
7. **Biometric prompt needs `FragmentActivity`.** `MainActivity` must change from `ComponentActivity` to `FragmentActivity` (androidx.fragment, official). Harmless for Compose.
8. **RTL is not applied today.** The app language is chosen in-app, but Compose's layout direction follows the phone's locale, so Arabic on an English phone is laid out left-to-right. I will set `LocalLayoutDirection` from the app language in Phase 1 so every later screen can be checked in RTL.
9. **"Dark and light" themes.** Each theme is a single palette today: Matcha, Sakura and Mandarin are light, Midnight and Cruel Angel are dark. See question 3.
10. **Room migration tests need an Android runtime.** `MigrationTestHelper` runs as an instrumented test (emulator or phone) unless Robolectric is allowed for unit tests. See question 2.
11. **Geocoder (Phase 4) goes online.** On most phones Android's `Geocoder` sends the coordinates to Google's backend. That is a system service, not our code, but it is a third network destination. I will ask before Phase 4.
12. **AI model names age.** `gemini-2.0-flash` and `gpt-4o-mini` may be retired by the time Phase 6 lands. I will check current model ids then, and image support for receipt scans.
13. **Frankfurter coverage.** Checked from your PC on 20 Dec 2026: `GET /v2/rates?base=EUR&quotes=USD,UAH,GBP,PLN,CZK,IDR` returns all six. UAH is not published by the ECB (legacy `/v1` lacks it); the v2 blend takes it from central banks including the National Bank of Ukraine.
14. **Builds and tests run on your PC.** My cloud workspace cannot download the Android SDK. Your project has an SDK configured (`local.properties`), so I will run `gradlew assembleDebug` and `gradlew testDebugUnitTest` on your PC through a Remote Control session after each phase.

## 4. Target structure

```
app.flowi
  data/        db/ (Room: entities, DAOs, FlowiDatabase, migrations), legacy/ (0.9.7 JSON reader),
               backup/, crypto/, prefs/ (settings), repository/ (one repository per area)
  domain/      model/ (Money, Category, Transaction...), budget/ (allocation math, reset-day,
               rollover, forecast), pure Kotlin, no Android imports, fully unit-tested
  ui/          theme/, strings/ (Strings.kt), components/, budget/, stats/, history/,
               settings/, ... each screen with its ViewModel exposing StateFlow
  FlowiApp.kt  Application class, manual dependency wiring (no Hilt/Dagger)
```

Money type: `@JvmInline value class Money(val minor: Long)` plus the ISO currency code where it matters. Dates: `LocalDate`, stored as epoch-day `Long`.

## 5. Database schema (overview)

Created in Phase 1 (schema v1):

- `category(id, name, mode, value_bps NULL, value_minor NULL, overdraft, kind, sort_order, is_unallocated, archived_at)`. Exactly one row has `is_unallocated = 1`. `archived_at = 0` means active; archived rows each get their own non-zero value, so the unique index on `(name, archived_at)` makes names unique among active categories only. `parent_id` arrives with subcategories in Phase 4.
- `txn(id, type [EXPENSE|INCOME], category_id, source, amount_minor, description, date, split_group, seq)`. Every expense has a category (the Unallocated row included); incomes have none. `date` is ISO `yyyy-MM-dd` text, so a malformed date from an old file is kept instead of lost. `seq` keeps insertion order for History.
- `setting(key, value)`. Language, theme, currency, reset day, AI provider, AI key (encrypted in 1b), migration flags.

Added by later phases, each with a schema version bump, an exported schema JSON and a tested `Migration`:

- Phase 3: `account`, `account_group`, `transfer`, `fx_rate`; `txn.account_id` (back-filled with the default account).
- Phase 4: `recurring_rule`, `tag`, `txn_tag`, `quick_template`, `saved_filter`; `txn.note`, `txn.photo_path`, `txn.place`.
- Phase 5: rollover columns on `category`, goal columns on `category`, `rollover_entry`, `debt`, `debt_payment`.

I prefer adding tables when their phase arrives, rather than creating them all now, so every table exists only once its code and tests exist, and every migration is exercised for real. The full design is decided now, so nothing later needs a destructive change.

## 6. Phase plans

### Phase 1a: Foundation, data (done)
Rename to `app.flowi`, minSdk 26, toolchain (AGP 9.5.3, Gradle 9.6.0, Kotlin 2.4.21, KSP 2.3.16, Room 2.8.5, compileSdk 37, Robolectric 4.18.1), Room schema v1 with exported schema, `jb_v3` migration and 0.9.7 file import with verification and migration report, tests. During 1a the UI still uses the 0.9.7 in-memory model; a small bridge (`FlowiStorage`) loads it from Room and saves it back in one verified transaction.

### Phase 1b: Foundation, structure and safety (done)
Items 3, 5, 6, 7, 8 below, plus RTL from the app language and moving the budget math to exact Long cents (the 1a characterisation tests are ported and must still pass).

### Phase 1 item list
1. **Package rename**: `com.example.budget_planner` → `app.flowi` for namespace, applicationId and all Kotlin packages. `rootProject.name = "flowi"`. Version 1.0.0-alpha01 during work, 1.0.0 at the end.
2. **Room**: schema v1 above, `exportSchema = true`, schemas in `app/schemas/`. **Legacy migration** on first launch: read `jb_v3` → parse with the existing 0.9.7 rules (date normalisation, theme mapping, `kind` guess) → convert to cents → insert in one transaction → read back and verify (count of incomes, expenses, categories; sum of incomes; sum of expenses per category; percent sum) → only then clear `jb_v3`. If verification fails, keep `jb_v3`, keep using it read-only, and show an error with an "export old data" button. The same reader powers import of 0.9.7 backup files.
3. **Split the code** into data / domain / ui as in section 4. Repositories expose `Flow`, ViewModels expose `StateFlow<UiState>`. Screens keep their current look; this is a move, not a redesign.
4. **Unit tests** (JVM): allocation modes, 100% cap, fixed before percent, overdraft status, Unallocated, reset day (including day 29–31 in short months, Feb in leap years), split expenses, cents rounding and remainder distribution, legacy JSON parsing (real 0.9.7-shaped fixtures including old variants), verification logic, PBKDF2 vectors, AES-GCM round trip. Room migration tests as instrumented tests (or Robolectric, see question 2).
5. **Backups**: `allowBackup="false"`, backup and data-extraction rules that exclude everything. **Auto-backup**: WorkManager periodic job, weekly or monthly, writes JSON to a folder picked with `OpenDocumentTree` (persisted URI permission), keeps the last N files, optional password encryption (AES-256-GCM, PBKDF2-SHA256 with 600,000 iterations, random salt and IV, versioned file header). The password is kept encrypted with the Keystore so scheduled backups can run. Manual export and import keep working; import detects the 0.9.7 format, the new format and the encrypted format.
6. **API keys**: Keystore AES-GCM key (`flowi_secrets`), keys stored encrypted in `setting`. Existing plain key migrated and wiped. Keys are never written to backups (0.9.7 backups did include them: on import we still read them, encrypt them, and store them).
7. **Undo delete**: delete happens at once; a snackbar with Undo for 5 s re-inserts the same rows (same ids). Covers transactions, incomes and categories (accounts in Phase 3).
8. **Selective delete**: Settings → Data: by period (date range), by category, or everything. Confirmation lists what will go ("23 expenses, 4 incomes, total 1 234,56 €").
9. Also in Phase 1: RTL from app language (risk 8), core library desugaring, README and version.

### Phase 2: Security and privacy (done)
App lock with a `LockManager` observing `ProcessLifecycleOwner`. Background timestamp from `SystemClock.elapsedRealtime()`; lock if elapsed > grace (Immediately / 1 min default / 5 min). Cold start always locks (state is in memory only). A `pauseLock()`/`resumeLock()` pair wraps every `ActivityResultLauncher` we start (SAF, camera, share, speech, biometric) so external screens never trigger a lock. PIN: 4–6 digits, PBKDF2-SHA256 hash with salt, then HMAC-SHA256 with a Keystore key; attempts counter and lockout times (30 s, 1 min, 5 min, 15 min...) stored with `elapsedRealtime` plus boot count so rebooting does not reset the delay. Biometrics: `BiometricPrompt` with `BIOMETRIC_STRONG` and a Keystore key that requires authentication and is invalidated when biometrics change; on `KeyPermanentlyInvalidatedException` fall back to PIN and tell the user. Forgot PIN: explain, suggest export, type a confirm word, then wipe database, prefs, files and keys. Hide in recents: `setRecentsScreenshotEnabled(false)` on API 33+, `FLAG_SECURE` below with an explanation. Hide amounts: a single `AmountMasker` used by every money text.

### Phase 3: Accounts and multiple currencies (done)
Account and group tables, migration creating "Main" account in the current currency and back-filling every transaction. Currency moves from display name to ISO code (Dollar→USD, Euro→EUR, Hryvnia→UAH, Pound→GBP, Zloty→PLN, Koruna→CZK, Rupiah→IDR); a currency table in code with code, symbol and minor digits (from `java.util.Currency`), so adding one is one line. Transfers are their own table, excluded from budgets and stats, storing both amounts and the rate. Frankfurter: one fetch per day (WorkManager, network constraint), cached in `fx_rate` with the date, manual override per pair, "rates updated: date" in Settings. Converter screen. All totals, category budgets, stats and the AI summary go through one `toMain(money, date)` function.

### Phase 4: Everyday tracking (done)
Recurring rules (daily, weekly, monthly on day N with short-month clamping, yearly, every N units; end date or count). A daily WorkManager job plus a boot receiver generate due occurrences idempotently using a unique `(rule_id, occurrence_date)` key, so catch-up never duplicates. Auto-add or "awaiting confirmation" inbox. Notifications with one channel per type; `POST_NOTIFICATIONS` requested only when the first one is turned on. Tags (many-to-many), subcategories (one level, rules stay on the parent), search (SQLite `LIKE` on description and note; FTS only if needed) and filters with saved filters, quick-add favourites with reorder, notes and photos (`TakePicture` into app-private `FileProvider` URI, `PickVisualMedia`, no `CAMERA` permission), "Full backup (.zip)" with photos, place on demand with `ACCESS_COARSE_LOCATION`, one `LocationManager` fix, `Geocoder` or typed text.

### Phase 5: Planning (done)
Rollover per category (carry over, move to a savings category, reset; optional negative carry), computed at each reset-day boundary and stored as `rollover_entry` rows so history is reproducible. Safe to spend per day = remaining ÷ days left to the next reset day (including today). Savings goals with target, deadline, progress and "per month needed". Debts and loans with partial repayments, optional account link and reminder, owed/owe totals in the main currency. Month forecast = spent so far + (average daily spend × days left) + upcoming recurring payments, per category and overall.

### Phase 6: Insights and AI (done)
Natural-language entry (text and `SpeechRecognizer`, on-device on API 31+ when available) → provider via `Ai.kt` with only category, account, currency and tag names, today and main currency → strict JSON schema, validated → review screen, never auto-saved. First-use consent screen naming the provider and data. Local fallback parser (amount, category name match, today/yesterday). Receipt scan: downscale to about 1600 px, re-encode as JPEG (drops EXIF), send only to providers that accept images, draft (possibly split) transactions, delete the temp image unless attached. Month-vs-month comparison and a 6-month trend respecting the reset day. Offline insights: biggest categories, unusual expenses (amount > median + 3 × MAD for that category, with a minimum history), longest no-spend streak, recurring payments whose amount went up.

### Phase 7: Convenience and polish (done)
CSV export (period, columns, unencrypted warning) and a general importer (column mapping, date format, decimal separator, debit/credit columns, preview, duplicate detection by date + amount + description, text → category mapping). **Bank presets: I will stop and ask you for sample exports from Tatra banka, Slovenská sporiteľňa and VÚB first.** Glance widgets (balance, safe-to-spend, goal, category, quick-add) following theme and hide-amounts. Quick Settings tile (unlock first if locked). Home layout editor (show, hide, reorder blocks). Slovak with proper plural forms: I will add a small `plural(key, n)` helper with CLDR-style rules per language (Ukrainian, Arabic and Slovak all need more than two forms), and locale-aware number and date formatting everywhere. Onboarding. Accessibility pass (content descriptions, 48 dp targets, TalkBack money reading such as "12 euros 50 cents").

## 7. How each phase ends
1. `gradlew assembleDebug` and `gradlew testDebugUnitTest` on your PC (and `connectedDebugAndroidTest` when a phone or emulator is connected, for Room migrations).
2. No new warnings from my changes.
3. README and version updated.
4. A short report: what changed, files touched, manual test checklist. Local commits on `v1-dev`, one per feature. **Never pushed.**
5. I wait for your go-ahead.

## 8. Questions before Phase 1 (answered, see section 0)

1. **applicationId rename.** Moving to `app.flowi` means 0.9.7 users (you) must move data with export → import; the automatic `jb_v3` migration would only ever run for someone who still had the old applicationId. Options: (a) rename now and rely on export/import, keeping the `jb_v3` reader for importing files; (b) keep `com.example.budget_planner` for now so the in-place migration works on your phone, and rename only right before Play release. **I recommend (a)**, since the app is not on Play yet and 0.9.7 already has export.
2. **Robolectric for tests?** It is a third-party (Google-maintained) test-only library. It lets Room migration tests run with `gradlew test` and no phone. Without it, those tests are instrumented and need a phone or emulator. **I recommend allowing it as a test-only dependency**; nothing ships in the app.
3. **"Dark and light"** in rule 7: do you want a light and a dark variant of every theme (a new feature), or that new screens work in every existing theme (3 light, 2 dark)? **I recommend the second** for this release.
4. **Source of truth for totals.** If a 0.9.7 file has a cached `spent` or `total_money` that differs from the sum of its entries (for example after deleting and re-creating a category), which wins? **I recommend the entries**, with the migration report listing any category whose number changed and by how much. The alternative is an "opening adjustment" row that keeps the old number exactly.
5. **Deleted categories with old expenses.** 0.9.7 keeps those expenses under a name that no longer exists. I plan to import them under an archived category of that name (hidden from the budget, visible in history and stats). OK?
6. **Kotlin and toolchain upgrades.** Room + KSP will probably require a newer Kotlin and newer AndroidX versions than the current ones. OK to update `libs.versions.toml` as needed?
