# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

Kleene Petze (display name; package/`applicationId` stay `io.celox.notifvault`, including the `NotifVaultApp`
/ `NotifVaultTheme` internal names — renaming them would break update-installs, signing and stored data) is
an Android app that permanently and encryptedly archives incoming messaging notifications — like Samsung's
notification history but without the 24h expiry. Its core trick:
WhatsApp sends **no** notification when a message is deleted, so the original notification (already captured
on arrival) survives deletion. Everything is on-device: no cloud, no tracking, backups are disabled
(`allowBackup="false"`). Since v1.10.0 the app holds `INTERNET` for **one** feature only — the opt-in update
check (off by default, see `update/`); captured messages have no code path off the device.

Single Gradle module (`:app`), Kotlin + Jetpack Compose, minSdk 26 / target+compile 35, JDK 17.

## Build & run

```bash
./gradlew assembleDebug        # APK → app/build/outputs/apk/debug/
./gradlew installDebug         # build + install to connected device/emulator
./gradlew lint                 # Android lint
./gradlew testDebugUnitTest    # 251 JVM unit tests (MessageId, Grouping, Deletion, Noise, WatchdogPolicy, ImagePolicy, AttachmentSchema, ExportUtils, ExportNaming, VaultJson, VaultCsv, VaultFormat, VaultTransfer, VaultCodec, VaultBackup, BackupMerge, RetentionPolicy, Format, SearchUtils, LockPolicy, AppVersion, UpdatePolicy, ReleaseSource, AboutLinks, ScreenMotion, JumpNav, FlaggedFilter, Changelog, Localization)
./gradlew testDebugUnitTest --tests "io.celox.notifvault.notif.MessageIdTest"   # single test class
```

There is **no `local.properties`** committed — Android Studio creates it, or copy `local.properties.example`
and set `sdk.dir`. The repo is `github.com/pepperonas/kleene-petze` (public).

## Release

Releases are cut by tag: bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`, add a dated
`## [X.Y.Z] - YYYY-MM-DD` section to `CHANGELOG.md` (`ChangelogTest` fails the build without it — it must
also be the newest section), run `python3 scripts/update-badges.py` (README badges for version / unit
tests / lines of code / test code + `.github/repo-stats.json` for the product page — `ReadmeBadgesTest`
fails when they drift; never type those numbers), commit and push, then `git tag vX.Y.Z && git push origin vX.Y.Z` —
`.github/workflows/release.yml` runs the unit tests, builds the signed APK and publishes it as a GitHub
Release asset (`kleene-petze-vX.Y.Z.apk` + `SHA256SUMS.txt`) with the CHANGELOG section as notes
(`scripts/release-notes.sh`; a tag without a section is a red run). The product page
(`kleene-petze.celox.io`, source in `website/`, built with the product-page kit) mirrors the newest release
every 15 minutes into `latest.json` + `/download`, which the in-app update check reads. Verify the run succeeded
(`gh run watch`/`gh run list`); a "job was not acquired by Runner" failure is a GitHub infra flake →
`gh run rerun`. Local `assembleRelease` signs via the gitignored `keystore.properties` + `release.jks`
(secrets live only in the private `pepperonas/keystore` repo and the Actions secrets — never commit
`*.jks`/`keystore.properties`/`local.properties`; check `git status` before pushing).

## Architecture (data flow)

The whole app is one pipeline: a system notification → a stored, encrypted row → Compose UI reads it back.

1. **`service/NotificationCaptureService`** — a `NotificationListenerService` that receives *every* posted
   notification. Filters by `SettingsStore` (capture-all toggle, else monitored package allowlist; both
   cached in-memory via `stateIn`, not re-collected per notification), hands the `StatusBarNotification`
   to `MessageExtractor`, and inserts the results. Work runs through a **single-consumer `Channel` queue**
   (strictly in post order — a deletion placeholder must never be applied before the insert of the
   original it flags; parallel per-notification coroutines could interleave at suspension points). On
   `onListenerConnected` it snapshots the current shade; on disconnect it calls `requestRebind` because
   Samsung One UI aggressively kills listeners. It applies the extractor's `messages` (insert) and
   `deletions` (`dao.markDeleted`). **Edit detection:** for every row `insertAll` *actually* inserted
   (rowId != −1) it calls `dao.markEditSuperseded(...)` — an edit re-arrives with the same
   conversationKey+sender+messageTime but new text (new content hash → new row), so older siblings get
   flagged `editSuperseded`; a brand-new message matches nothing. A deletion placeholder after an edit
   flags *all* stored versions (intended). **Health:** the companion `listenerConnected` StateFlow feeds
   the Home banner and the Settings status section (UI runs in the same process), and a throttled
   heartbeat (≤ 1 write/min) persists `SettingsStore.lastCaptureAt`. `onCreate` also kicks
   `RetentionPruner.pruneIfDue` and `ListenerWatchdog.sync` (the service runs even when the UI
   never opens).

   **Staying bound (v1.8.0) — `service/ListenerWatchdog.kt`, `BootReceiver.kt`, `WatchdogPolicy.kt`.**
   The listener is bound by the *system*, and Android drops that binding in three ways the service
   cannot observe from the inside, because in all three it is already gone: after an **in-place app
   update** (the system unbinds the old code and sometimes fails to bind the new one — the most
   likely cause of the silent stop after installing 1.7.2), after an **OEM process kill** (Samsung
   "Tiefschlaf" does not disconnect politely, so `onListenerDisconnected` — and the `requestRebind`
   inside it — never runs), and after a **reboot**. The manifest used to claim the system rebinds
   automatically; it does not reliably. Repair therefore comes from outside: a `BootReceiver` on
   `BOOT_COMPLETED`/`QUICKBOOT_POWERON`/**`MY_PACKAGE_REPLACED`** and a **persisted periodic
   `WatchdogJobService`** (15 min = JobScheduler's floor; `setPersisted` needs the new
   `RECEIVE_BOOT_COMPLETED` permission and makes the job outlive a reboot on its own, so the two
   paths deliberately overlap). Both are gated on `SettingsStore.autoStartOnBoot` (**default on**).
   `ListenerWatchdog.schedule` leaves an already-pending job alone — re-scheduling restarts the
   period, so scheduling on every app start would mean a frequently-opened app never reaches its
   own watchdog. The job writes `lastWatchdogAt`, which is the app's only evidence that background
   execution still happens at all: when it stops advancing, `WatchdogPolicy.isWatchdogOverdue`
   turns that into the one diagnosis a rebind cannot fix (the battery manager is freezing the app →
   Settings offers the exemption). Decisions live in the framework-free `WatchdogPolicy`
   (`shouldRequestRebind` — never call `requestRebind` without notification access, it fails, and
   never interrupt a connected listener; `shouldSchedule`; `isWatchdogOverdue`, which treats a
   backwards clock as "just ran" like `RetentionPolicy` does).

2. **`notif/MessageExtractor`** — `extract()` returns an **`ExtractResult(messages, deletions)`**. Skips
   `FLAG_GROUP_SUMMARY` and **non-message notifications** (see noise filter below). **Prefers
   `NotificationCompat.MessagingStyle`** (gives per-message sender + real
   timestamp + bundled back-history); falls back to title/`EXTRA_TEXT_LINES`/`EXTRA_TEXT`. **Derives a stable
   `conversationKey`** for grouping — `notification.shortcutId` → `sbn.tag` → (groups: notification slot) →
   display title — because the title
   (`conversationTitle`) is null for most 1:1 WhatsApp chats and sometimes missing for groups; grouping by
   title mixed distinct chats and split groups per-sender. The title is display-only. Those resolution rules
   live in **`notif/Grouping.kt`** (`stableKeyOf`/`senderNameOf`/`displayTitleOf`/`conversationKeyOf`/
   `slotKeyOf`/`chatIdentityOf`) —
   framework-free so `GroupingTest` can pin them without a `StatusBarNotification`; the extractor only wires
   the notification fields into them. **Group chats without shortcutId/tag (v1.6.2 fix):** `chatIdentityOf`
   resolves the MessagingStyle path's key+title together and **never falls back to the sender for a group**.
   WhatsApp omits `conversationTitle` on some posts/versions; the old title fallback then yielded the *sender*,
   which split the group per sender **and merged those parts into the 1:1 chats with the same people** — so
   affected groups never appeared as their own chat (this is why *some* groups looked untracked). The group
   name is no fallback either (present in one post, missing in the next → the chat would split), so the key
   is `slotKeyOf(pkg, sbn.id)` — the notification slot the messenger re-uses for that chat, exactly as stable
   as the in-place-update mechanism the whole app already relies on. 1:1 chats keep the legacy sender
   fallback (there the sender *is* the chat, and existing vaults stay grouped as they are). Group titles
   resolve `conversationTitle` → `EXTRA_TITLE` → app label.
   **Noise filter (`notif/Noise.kt`, `NoiseTest`):** two independent, narrow filters —
   structural `isNonMessageNotification(ongoing, foregroundService, category, hasProgress)` drops
   `FLAG_ONGOING_EVENT` / `FLAG_FOREGROUND_SERVICE` posts, notifications with a *visible* progress bar, and the
   `service`/`progress`/`transport`/`call`/**`missed_call`**/
   `navigation`/`sys` categories (language-independent; WhatsApp's permanent "Überprüfe auf neue Nachrichten"
   is a foreground-service notification, so the platform flags it), and textual `isNoiseText` matches the
   concrete phrases as a safety net for builds that set neither: `SERVICE_NOISE_MARKERS` (14 languages +
   backup/restore progress), `CALL_NOISE_MARKERS` and `MEDIA_NOISE_MARKERS`, plus a `WHOLE_TEXT_NOISE` set
   matched only against the *entire* text (a bare "Sending…" is a progress update, but as a substring it
   would hit ordinary sentences).
   **Media progress (v1.7.2) + the v1.9.1 regression fix:** WhatsApp posts one continuously-updated
   notification per upload ("Sending video to Alice") — on a real device that had accumulated **2380 rows**
   in a junk chat named after the app. The `hasProgress` idea is the durable fix (a progress bar is never a
   message, in any language) — but the v1.7.2 wiring checked `containsKey(EXTRA_PROGRESS*)`, and
   **`NotificationCompat.Builder` unconditionally stamps `setProgress(0, 0, false)` onto every notification
   it builds** (the platform builder writes all three extras the moment it's called, AOSP
   `Notification.java`), so *every* message from every androidx-built messenger carried the keys → **the app
   captured nothing from v1.7.2 to v1.9.0**, deletion placeholders included (that outage was first
   mis-attributed to the listener-unbind issue v1.8.0 fixed — which was real, but not the cause).
   Since v1.9.1 the extractor passes the *values* into the framework-free **`isActiveProgress(progressMax,
   indeterminate)`** (`Noise.kt`): a real bar is indeterminate or has `max > 0`; `(0, 0, false)` is the
   documented "remove the bar". Never gate on the mere presence of a notification extra — androidx sets
   many of them unconditionally. The same device also revealed that
   WhatsApp words an ongoing call **"Aktiver Sprachanruf"**, which no earlier marker covered. **Calls (v1.6.3):** WhatsApp keeps voice/video calls
   in their own notification, so they became their own vault chat. Incoming/ongoing calls were already
   covered (foreground service + `CATEGORY_CALL`); a **missed** call is a plain notification with
   `CATEGORY_MISSED_CALL` whose entire content is the phrase, hence both the category and the marker list.
   Call markers are `contains`-matched (counted plurals like "2 verpasste Sprachanrufe" exist), so a chat
   message literally containing such a phrase is dropped too — accepted trade-off. A false positive silently
   drops a real message → keep phrases distinctive. **Title, not just text (v1.6.4):** the whole notification
   is dropped when `EXTRA_TITLE` matches, checked before anything else. A missed call carries its wording in
   the *title* and the contact name in the text, so matching only the message text let it through — and since
   the title becomes `conversation`, it surfaced as a chat literally named "Verpasster Sprachanruf". The same
   title-or-text rule applies in `NoiseCleanup` (v2 matched nothing for exactly this reason).
   **Images (v1.9.0), `notif/NotificationImages.kt` + `ImagePolicy.kt`.** A caption is the message
   text and was always stored; the gap was elsewhere. Two changes: the MessagingStyle loop no longer
   drops a message whose text is empty *when it carries an image* (it gets `IMAGE_PLACEHOLDER` so it
   has a content hash to live under — a captionless photo used to vanish entirely), and the image
   itself is now kept. Sources, in order: `MessagingStyle.Message.getDataUri()` (per message, the
   precise one), else `BigPictureStyle`'s `EXTRA_PICTURE` / `EXTRA_PICTURE_ICON` (per notification →
   attached to the newest message). The extractor only *points* at the source via `PendingImage`;
   decoding needs a Context and happens in the service. **It must happen there and then:** a listener
   holds `FLAG_GRANT_READ_URI_PERMISSION` on a notification's Uris only while the notification is
   live, so a stored Uri opened later would fail — nothing is deferred to a worker. What lands in the
   vault is the *preview* the messenger built for the shade, re-compressed to ≤ 1280 px / ≤ 512 KB
   JPEG, never the original file. `ImagePolicy` holds the framework-free maths (`sampleSize`,
   `scaledSize`, the icon/avatar floor, the mime gate — an unknown mime counts as supported because
   WhatsApp does not always declare one and the decoder is the better arbiter).

   **Deletion detection:**
   when a still-unread message is deleted, WhatsApp re-posts the notification with the text replaced by a
   placeholder (`notif/Deletion.isDeletionPlaceholder`, unit-tested) while keeping the original sender +
   timestamp; the extractor emits a `DeletionMark(conversationKey, sender, messageTime)` instead of storing
   it, so the already-stored original is flagged (`deletionSuspected`). This works **only in the
   MessagingStyle path** (the placeholder keeps the original's timestamp, so the stored row can be
   matched); in the title/text fallback only the new post's time is known, which never matches — there
   placeholders are simply skipped. Messages deleted *after* being read produce no notification →
   undetectable (hard platform limit).

3. **De-duplication is the key invariant.** `CapturedMessage.id` is a SHA-256 of
   `"$pkg|$conversationKey|$sender|$text|$messageTime"` — computed by `messageContentId(...)` in
   `notif/MessageId.kt` (extracted as a framework-free, unit-tested seam; see `MessageIdTest`, which pins the
   exact field order/separator with a fixed hash). Inserts use `OnConflictStrategy.IGNORE`, so a message
   re-delivered inside many successive notifications collapses to exactly one row. Don't change the hash
   inputs or conflict strategy — it silently re-duplicates the vault.

4. **`data/`** — Room (`AppDatabase` **v5**: `messages` + `attachments`) over **SQLCipher**.
   **`CapturedAttachment` (v5)** keeps a captured image as a BLOB *inside* the encrypted database
   rather than as a file in app storage — that is what keeps "everything encrypted at rest" true for
   pictures too. Its own table on purpose: a blob column on `messages` would be dragged through the
   overview and chat queries that run constantly; here the bytes are read only for a bubble on
   screen (`attachmentIdsFor` returns ids, `attachment(id)` the blob). Deletes are **paired
   explicitly** — attachments first, messages second — in every path (chat delete, clear, retention
   prune, noise cleanup): `ON DELETE CASCADE` only fires while SQLite has `PRAGMA foreign_keys` on,
   and an orphaned blob is invisible, showing up only as storage that never shrinks. The v4→v5
   migration DDL lives in `AttachmentSchema` as plain strings so **`AttachmentSchemaTest` compares it
   against Room's exported `app/schemas/…/5.json` on every test run** — a mismatch otherwise only
   surfaces as a device refusing to open the vault at all. `DatabaseProvider`
   is a singleton that loads the native `sqlcipher` lib, builds the DB with a 32-byte random passphrase stored
   in `EncryptedSharedPreferences` (AES-256-GCM, Android Keystore). **Destructive migration only from v1**
   (`fallbackToDestructiveMigrationFrom(1)` — intentional clean slate, old rows were grouped by the
   unreliable title); every later bump needs a real `Migration` (v2→3: `MIGRATION_2_3` swaps the index set
   for a composite `conversationKey+packageName+messageTime`; v3→4: `MIGRATION_3_4` adds the
   `editSuperseded` column; v4→5: `MIGRATION_4_5` creates the `attachments` table).
   `exportSchema = true` writes the expected
   schema JSON to `app/schemas/` — hand-written migration DDL must match it exactly (verify index names
   there); since v5 that check is automated, see `AttachmentSchemaTest`. `MessageDao` groups/filters by **`conversationKey`** (the overview's bare columns
   resolve to the `MAX(messageTime)` row → latest title + last message; `SUM(deletionSuspected)` /
   `SUM(editSuperseded)` → `deletedCount`/`editedCount` per chat). `markDeleted(key, sender, time)` flags a
   stored original when a deletion placeholder arrives; `markEditSuperseded(key, pkg, sender, time, newId)`
   flags older versions of an edited message; `flagged()` feeds the global "Aufgedeckt" view;
   `pruneOlderThan` + `RetentionPruner` implement the optional retention policy (default off, throttled to
   one run per day via `lastPruneAt`); `applyDeletedFlags`/`applyEditedFlags` merge flags on backup restore.
   The two decisions that are pure logic live next to them as testable seams: **`RetentionPolicy`**
   (`isDue`/`cutoff`/`OPTIONS` — a `lastPruneAt` in the *future*, i.e. the clock moved back, also counts as
   due so pruning can't stall) and **`BackupMerge.plan(messages, rowIds)`** (which rows were genuinely
   imported vs. which already-present rows need their deleted/edited flags re-applied; a short rowId list
   degrades to "skipped" instead of crashing a restore).
   **`NoiseCleanup.runOnce`** purges rows captured *before* the noise filter recognised them
   (`idsAndTexts()` + `deleteByIds` chunked, matched in Kotlin because SQLite's `LIKE`/`LOWER` are ASCII-only
   and would trip over the umlauts), matching the **chat title as well as the message text**.
   Gated on **`NoiseCleanup.VERSION`**, not a boolean — bumping it
   re-runs the purge once on existing installs, which is how newly added markers reach older rows (v2 added
   the call notifications, v3 the title matching, v4 media progress + "Aktiver Sprachanruf"). The version is claimed only *after* a completed pass:
   the caller wraps this in `runCatching`, so claiming up front would turn one transient failure into
   "never again". `SettingsStore` (DataStore) holds the monitored-package set, capture-all flag,
   biometric-lock flag,
   `lastCaptureAt` heartbeat, `retentionDays` (0 = forever), `lastPruneAt`, `noiseCleanupVersion`,
   `autoStartOnBoot` (default **true**), `captureImages` (default **true**) and `lastWatchdogAt`;
   `KNOWN_MESSENGERS` is the Settings toggle list, `DEFAULT_PACKAGES` the WhatsApp default.

5. **`ui/`** — Compose. `MainActivity` is a **`FragmentActivity`** (required by `BiometricPrompt`); it gates
   the app behind biometric/device-credential unlock when enabled (and **re-locks on `ON_STOP`**).
   **Lock architecture (v1.10.0):** the vault (`AppNav`) stays composed *underneath* an opaque `LockScreen`
   overlay — removing it on lock (the old design) threw away the NavController and every registered
   ActivityResult launcher the moment the SAF picker sent the app to the background, so with the lock on an
   export's result was dropped and an empty file remained. While locked the vault is hidden from
   accessibility (`clearAndSetSemantics`) and back (`BackHandler`), the window is `FLAG_SECURE` whenever the
   lock is on (the recents thumbnail is taken *before* `ON_STOP`), nothing renders until DataStore has
   answered (`biometricLock` collected as `Boolean?`), and the session state lives in `VaultViewModel.
   unlocked` (rotation-safe; `setBiometric(true)` marks the session unlocked so switching the lock on does
   not lock the owner out). `LockPolicy.skipAuthentication` skips the prompt only when authentication is
   *permanently* impossible (none enrolled / no hardware / unsupported). Then a
   `NavHost` routes onboarding → home → chat / flagged → settings. Nav args are the **`conversationKey` +
   package** (not the title; the chat screen derives the title from its latest message), encoded **exactly
   once** with `Uri.encode` — Navigation Uri-decodes route args itself, so there is deliberately no manual
   decode (a second `URLDecoder` pass corrupted keys containing `+` and crashed on `%`).
   `ConversationScreen` renders a chat archive (date separators, sender-run grouping, per-sender colors via
   `Format.identityColor`; deleted bubbles in `errorContainer`, edit-superseded ones in `tertiaryContainer`;
   **long-press** a bubble → copy [sensitive-flagged clipboard on API 33+] / share / details incl.
   `capturedAt`; ⋮ menu exports just this chat). `HomeScreen` shows colored `Avatar`s + search with match
   highlighting, a **capture-health banner** (access revoked → error + button; access ok but listener
   unbound → quiet hint), **per-app `FilterChip`s** (only when ≥ 2 apps have chats) and 🗑/✏️ badges.
   The "listener unbound" banner is an **error with a "Neu verbinden" action** (`ListenerWatchdog.
   requestRebind`), not a quiet hint — the old wording, "verbindet sich meist von selbst neu", was
   exactly the assumption that let capture die silently.
   **Jumping, filter and search in a chat (v1.12.0, edited messages v1.13.0):** `JumpBar` (bottom) steps
   through `marks` — the deleted and edited messages, or the hits while the in-chat search is open. With
   both kinds in the chat, two `FlaggedKind` chips narrow marks *and* filter to one kind (tapping again =
   both). The target maths is the framework-free `JumpNav` (the cursor only counts while it is on screen, otherwise the viewport is the starting point).
   The funnel button swaps in a second list with its **own** `LazyListState`, so leaving the filter returns to
   the old spot; tapping a filtered bubble jumps to it in the full chat. The chat route takes optional
   `?focus=<messageId>&q=<query>` (built only by `messageRoute` in `MainActivity`): search hits and
   "Aufgedeckt" entries open at that message, `q` only when the message *text* matches.
   `FlaggedScreen` ("Aufgedeckt") lists all deleted/edited originals globally, searchable and filterable by
   kind (`FlaggedFilter`). `SettingsScreen` adds a
   Status section (access / listener / last capture / manual reconnect), an **"Autostart &
   Selbstheilung"** section (the `autoStartOnBoot` toggle, last watchdog run, the overdue warning and
   the battery-exemption button), the retention picker, and **encrypted backup/restore**
   via SAF (`CreateDocument`/`OpenDocument` + passphrase dialogs; results in a dialog). Destructive
   actions (delete chat / clear all / retention) require confirmation. `VaultViewModel` (`AndroidViewModel`)
   owns the DAO Flows as `StateFlow`s, the **debounced** search query, and `importBackup` (insert-IGNORE
   merge, plan via `BackupMerge`, flag re-apply chunked at `BackupMerge.FLAG_CHUNK` = 500 ids per UPDATE).
   Since v1.10.0 it also owns the **whole export/import flow** (`TransferUi` state + `beginExport`/
   `onExportTarget`/`onImportPicked`/`confirmImport`, work in `viewModelScope`): the SAF picker backgrounds
   the activity and a rotation recreates it, so screen-local `remember` state was gone when the result
   arrived. A failed/cancelled export deletes the target (`DocumentsContract.deleteDocument`, NonCancellable)
   and `VaultTransfer.export` never closes its writer on failure (closing = GZIP trailer + GCM tag = a
   valid-looking partial archive). **Theme & motion (v1.10.0):** material3 is pinned to `1.5.0-alpha18`
   past the BOM (like Brutus/Flipper) for `MaterialExpressiveTheme` + `MotionScheme.expressive()`; brand
   scheme teal/amber on ink `#0D1528` (the artwork's sky), dynamic color and System/Light/Dark are settings.
   `theme/Motion.kt` keeps the `Motion.spatial()/effects()` call sites but reads them from the theme's
   MotionScheme; `springPressed` (press physics), `springEntrance(index)` (staggered, capped), and
   `ScreenTransitions` (NavHost: child rises, parent settles) — all no-ops under "remove animations".
   Use these specs, not fixed `tween`s. **About / updates:** `ui/about/` (`AboutLinks` incl. PayPal
   `donateUrl`, `AboutSection`, `UpdateSection`, `AppearanceSection`, `SwitchRow`).
   Shared bits: `Components.kt` (`Avatar`, `clickableScale`),
   `Format.kt` (date/time, `identityColor`, `initials`). Theme in `ui/theme/`.

6. **`util/`** — `PermissionUtils` (notification-access check via `enabled_notification_listeners`, battery-
   optimization exemption).
   **Export/Import (v1.7.0)** — one archive, three interchangeable formats, encryption optional:
   **`VaultFormat`** (`ENCRYPTED`/`JSON`/`CSV` + `detect(prefix)`) makes encryption a property of the format
   rather than a second code path, and lets a single "import" button sniff the file instead of asking the
   user to name it. **`VaultJson`** is the canonical plain format: an ordinary JSON envelope but with
   **exactly one message object per line**, so `jq` sees valid JSON while the importer streams it line by
   line. Its parser is hand-rolled for the flat schema — `android.util.JsonReader`/`org.json` are framework
   classes the JVM tests cannot run, and the codebase keeps decision logic testable. **`VaultCsv`** is
   RFC-4180 with all 14 columns; it replaces an export that dropped `id`/`packageName`/`conversationKey`
   *and* rewrote newlines to spaces (a lossy export of an evidence archive is a defect), which is why its
   reader is a character state machine — quoted fields legitimately contain line breaks. **`VaultTransfer`**
   streams both directions: `export` pages the DB via `MessageDao.exportChunk` straight into the
   `OutputStream` (the old path held list + string + gzip + ciphertext at once), `preview` reports
   count/range **before** anything is written, `apply` merges in `CHUNK`-sized batches. Import is
   non-destructive by construction (content-hash ids + insert IGNORE), so re-importing is a no-op.
   **Asymmetry on purpose:** encryption streams out via `VaultBackup.encryptingWriter`
   (`GZIPOutputStream(CipherOutputStream(…))`, GCM tag on close) but decryption stays a single `doFinal` —
   `CipherInputStream` swallows `AEADBadTagException` and reports EOF, so a wrong passphrase would look
   like an empty backup instead of an error. `VaultTransferTest` round-trips all three formats through the
   real engine with a fake DAO, including >2 chunks and the wrong-passphrase case.
   `ExportUtils` builds the same two formats in memory for the *per-chat* export (small enough), so a shared
   chat can be re-imported too; `ShareExport` (serialize-on-IO + FileProvider share-sheet helper, per-chat
   only now — the full archive writes straight to a SAF file rather than sending plaintext through the
   share chain),
   `ExportNaming` (file names for chat exports/backups — a chat title is remote-controlled text, so
   everything but letters/digits/umlauts collapses to `_`: no path separator, no `..`, length-capped),
   `VaultCodec` + `VaultBackup` (**encrypted vault backup**: versioned escaped-TSV payload → gzip →
   AES-256-GCM, key from PBKDF2WithHmacSHA256 [210k iterations]; file layout `"KPV1" | salt(16) | iv(12) |
   ciphertext`, extension `.kpvault`; wrong passphrase/tampering throws via the GCM tag; both framework-free
   and unit-tested — restore is idempotent because ids are content hashes + insert IGNORE), and
   `SearchUtils`: `escapeLike` (escapes LIKE `%`/`_`, paired with `ESCAPE '\'` in `MessageDao.search`) +
   `findMatches` (case-insensitive highlight ranges via `indexOf(ignoreCase)` — never index into a
   `lowercase()` copy, case folding can change string length).

`NotifVaultApp` (Application) warms up `DatabaseProvider` at startup (on a background thread — Keystore
work would delay app start) so the listener can write immediately, then runs `RetentionPruner.pruneIfDue`
and `NoiseCleanup.runOnce`.

## Things to keep in mind

- **Media: the original file can't be captured, the notification's preview can (v1.9.0).** Scoped
  Storage blocks WhatsApp's media folder, so the sent file itself stays out of reach — that part is
  still a hard limit, and no amount of work changes it. What *is* reachable is the preview the
  messenger builds for the shade: `MessagingStyle.Message.getDataUri()` (and `BigPictureStyle`'s
  `EXTRA_PICTURE`). Voice notes and video have no such preview, so those remain text-only.
  **A caption was never the problem** — a caption *is* the message text and has always been stored;
  what was lost were captionless pictures, dropped by the `text.isEmpty()` guard in the extractor.
- **Network: only the opt-in update check, nothing else.** `update/` asks `kleene-petze.celox.io/latest.json`
  (fallback GitHub API) once a day *if* the user switched it on (`UpdateCheckStore`, default **off**);
  off means no WorkManager work is enqueued at all (`UpdatePolicy.scheduleOnStart`, pinned by a test).
  Don't add anything else that talks to the network, and never send captured data anywhere — the
  privacy guarantee is the product. WorkManager's JobScheduler ids are confined to
  `WatchdogPolicy.WORK_MANAGER_MIN_ID..MAX_ID` via `NotifVaultApp : Configuration.Provider` (default
  initializer removed in the manifest) — otherwise it could take the watchdog's job id 8231.
- **Lint:** AGP 8.7.3's lint engine is older than the Compose lint rules in the 2026 BOM (detectors crash
  with `IncompatibleClassChangeError`), so `gradle.properties` sets `android.experimental.lint.version`.
- **Keep decision logic in framework-free seams.** There are no instrumented tests here (no emulator in
  the loop), so anything worth verifying — grouping, dedup, retention, restore-merge, file names, codecs —
  lives in plain Kotlin objects/functions that `src/test` can call directly; the Android class around them
  (service, screen, pruner) just wires values in. New logic follows that split.
- **UI languages (v1.11.0): English is the default (`res/values/strings*.xml`), German the translation
  (`res/values-de/`)** — German devices see German, every other language English; per-app language via
  `res/xml/locales_config.xml`, and `resourceConfigurations = en, de` keeps library texts in the same two
  languages. Every user-visible string is a resource (split per area: `strings.xml` app/update,
  `strings_general.xml` onboarding/lock/about/transfer, `strings_settings.xml`, `strings_chats.xml`);
  **add new texts to both folders** — `LocalizationTest` fails on a key or placeholder that exists in only
  one language. Dates/relative times come from `ui/Format.kt`'s `FormatWords` (GERMAN/ENGLISH, picked by
  `FormatWords.of(locale)` with the same de-else-en rule), framework-free and tested in both languages.
  The noise/deletion marker lists in `notif/` are *detection* data in many languages, not UI — leave them.
  READMEs: `README.md` English, `README.de.md` German — keep both in step.
- **Screenshots** come from `scripts/screenshots.py`: `demo en|de` writes an importable archive of invented
  chats, `strip` frames four 1080×2400 emulator captures (dark mode, SystemUI demo clock 10:15). Never use a
  real archive. Use the release APK — the debug build is painfully slow on a loaded Mac.
- Release builds currently have `isMinifyEnabled = false`; if enabling R8, SQLCipher/Room may need
  `proguard-rules.pro` keep rules.
