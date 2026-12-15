# Known-data logger: spec, revision 6 (2026-11-08)

Revision 2 folded in an independent review (2026-11-08). Revision 3 matches version 0.1.0 as built. Revision 4 added the plan for version 0.2; revision 5 matched 0.2.0; revision 6 adds 0.3.0. API claims below were checked
against the Android SDK 36 stubs where marked "(stubs)".

A small app installed on a test device. The researcher records each action as they do it.
The app exports a machine-readable log that sits in `documentation/` beside the extraction,
and that can be checked against LEAPP output.

Decided: native Kotlin, Android only for version 1, sideloaded APK, repository
abrignoni/known-data-logger, built and signed locally.

## Why, and what exists

Known data today is a hand-kept document. Joshua Hickman's published images (Pixel3_A11,
Pixel3_A12) use a PDF: phone information, OS version information, accounts, then
per app the name, version, install date and time, username, a note, and a table of actions
(date, time to the minute, action). Another test phone's log is a spreadsheet with free-form blocks
side by side. Both read well, but no script can read them, times are minute precision and typed
by hand, and the time zone is a sentence in the header.

Prior work found (web search, 2026-11-08) automates the phone instead of logging a person:
Puma (Android scripted interaction), Demmel, Gobel, Goncalves, Baier (2024, recorded GUI
playbooks), AutoPodMobile (iOS data population), TraceGen (2021, activity emulation). None is a
manual logger. This app covers what automation does badly: real calls, camera with location,
cross-device messaging, travel, power and SIM events. The playbook format has not been read;
compatibility with it is an open question, not a feature.

## Screens (version 1)

1. **Scenario and device.** Scenario id (shared by every phone in one test) and a device label
   ("phone A"). Device profile filled from the APIs (Build.FINGERPRINT, VERSION.RELEASE,
   VERSION.INCREMENTAL, VERSION.SECURITY_PATCH, model, kernel, baseband), carrier and notes typed.
   Refresh adds a new profile snapshot after an OS update; it never overwrites.
2. **Apps under test.** Pick from launcher apps; records package, version name, version code and
   install time from PackageManager. Account handle typed.
3. **Log an action.** Pick app and action (template or free text), then content, counterpart,
   direction, conversation and note. Timestamp taken at the tap. Fast-sequence support:
   "stamp now, describe later" with a visible queue of unfilled entries, and a repeat-last button.
   Calls and recordings get Start and Done taps that make one entry with a window.
4. **Timeline.** List, edit, annotate. Edits are revisions, never overwrites.
5. **Export.** Manual export to a folder picked with the system file picker (SAF).

## Time model

Each entry stores:

- `utc_ms`: the device's own wall clock, epoch ms. Deliberately the device clock, because that is
  what the parsers report. The independent references below show how far off it was.
- `tz_id`, `tz_offset_min`: read fresh at each tap (ZoneId.systemDefault() on every call).
- `elapsed_ms`: `SystemClock.elapsedRealtime()`, includes deep sleep, monotonic within a boot.
- `boot_count`: `Settings.Global.BOOT_COUNT` (stubs: constant "boot_count"; API 24; read without a
  permission per the Settings.Global page). A `boot_count` setting is present in
  `settings_global.xml` on the Pixel3_A11 image (read with an XML parser). Android 12+
  images store that file as binary XML and were not checked. Ordering key is (boot_count,
  elapsed_ms, seq).
- `boot_wall_ms` = utc_ms minus elapsed_ms. Within one boot_count it is constant unless the clock
  was set; a jump between two entries is a clock change between them, detected with no receiver.
- `network_time_ms`: `SystemClock.currentNetworkTimeClock()` (stubs; API 33): last network time
  sync held by the system, no network traffic from the logger. Null when unavailable.
- `gnss_time_ms`: `SystemClock.currentGnssTimeClock()` (stubs; API 29). Null when unavailable.
- `time_quality`: exact, after, before or approximate, and `window_s` when the act spans time.

There is no network time check and no INTERNET permission.

Clock and time zone changes done as test steps are logged as actions by the researcher. The app
also logs a detected change as its own row and shows a short message; it does not ask for a note.

Checker tolerance defaults, written into every manifest so a checker does not have to guess:
120 s for `exact`, 300 s for `before` and `after`, 900 s for `approximate`, and the window for
windowed entries. These are chosen defaults, not measured values.

Detected changes are logged as their own rows before the entry that revealed them: a boot count
change (`system_event`, action `boot_detected`), a boot_wall_ms jump over 2 s within one boot, or
a time zone change (`clock_change`, action `clock_change_detected`).

## Footprint on the device under test

- Permissions: none. Manifest declares a `<queries>` element for MAIN/LAUNCHER intents, needed
  on Android 11+ to list launcher apps (package visibility), without QUERY_ALL_PACKAGES.
- `android:allowBackup="false"` plus dataExtractionRules excluding everything, so the log never
  goes to Google backup.
- SQLite in journal_mode=DELETE, so an extracted database has no live -wal.
- No receivers, services, notifications, analytics or crash reporting libraries.
- Fixed, documented package name so examiners can filter the logger out of usagestats, recent
  tasks and similar artifacts.
- Every entry is also appended to a JSONL file in the app-specific external files directory
  (no permission, no MediaStore rows, reachable with `adb pull`). This survives an app crash; it
  does not survive a factory reset.
- Logging a factory-reset action shows a reminder, logs the entry, then opens the Export tab. A manual export to Downloads creates
  MediaStore rows; each export is logged as its own entry.
- The app's own database is evidence too: schema versioned from day one and documented, so a
  later ALEAPP module can parse it.

## No secrets

No password, passcode or credential field. Exports go beside extractions and get shared.
Passcodes and test-account passwords stay in the private documentation, by hand. The note and
content fields carry a warning saying so.

## Export format, version 1

`manifest.json`: schema version, logger package and version, logger install time, scenario id,
device label, device profile snapshots, apps under test, checker tolerances, export utc_ms and
elapsed_ms, final boot_count, sha256 of actions.jsonl. The logger version is the one installed at
export. `sessions` lists each capture session (start and stop seq and utc_ms) with the
`logger_build` rows written inside it (seq, utc_ms, reason, version_name, version_code,
last_update_ms, commit, dirty, rules_sha256, as strings copied from the row; `unknown` where the
build had no value). Sessions from builds before this row existed have an empty list.

`actions.jsonl`, one object per row:

| field | meaning |
|---|---|
| seq | database autoincrement, unique per device |
| entry_id, revision_n | stable id of the entry; 0 for the original, then 1, 2, ... |
| kind | action, system_event, clock_change, export, note, tombstone |
| scenario_id, device_label, profile_id | which test, which phone, which profile snapshot |
| utc_ms, tz_id, tz_offset_min, elapsed_ms, boot_count, boot_wall_ms | time of the action (fixed across revisions) |
| network_time_ms, gnss_time_ms | independent references, nullable |
| time_quality, window_s | how the tap relates to the act |
| edited_utc_ms | when this revision was written |
| app_package, app_version, account | app under test |
| action | template key or free text |
| content | exact text sent, filename or caption |
| counterpart, direction, conversation_id | other party, in or out, thread label |
| refers_to | entry_id of an earlier entry (a deletion points at what it deleted) |
| expected_artifacts | list of `core:artifact_key`, the `__artifacts_v2__` key, e.g. `aleapp:telegram_messages` (format only; example key not checked) |
| detail | free note |

The current version of an entry is the highest revision_n; a tombstone revision removes it.

`actions.csv`: same rows flattened, columns in reading order: local and UTC time (fixed
millisecond width), what happened, status, screenshot, context, then clock internals and
identifiers. Every revision shows its entry's screenshot, and a label made from a mark shows the
mark's. `actions.jsonl` keeps the screenshot on the original row only.

This format is its own. It is not `sample_data` (per-module row counts) and claims no
compatibility with any other tool.

## Version 0.2: automatic capture and screenshots

Goal: install the app, turn it on, and use the phone normally. Actions are captured as they happen,
with a screenshot at the moments that matter. Manual entry stays for what the screen cannot show.

### Capture

An accessibility service records, with the same time fields as every other entry:

- foreground app and screen title changes (window state events)
- taps, with the tapped element's text, content description and view id
- typed text, recorded once as the field's final value and stamped at its last keystroke, never
  for password fields (`isPassword` or a password input type, including visible and number
  passwords; a field seen once as a password stays withheld for the session), never for the
  logger's own screens. A field showing its hint is recorded as empty (an empty field reports its
  hint as its text). While a password field has focus, taps are recorded without a label.
- taps and screens in System UI, with no special handling
- while locked (KeyguardManager.isKeyguardLocked) no taps, typed text or screens; notifications
  and system rows still are
- screen titles: the first text item of the window event only (System UI puts the whole
  notification shade in the later items)

Capture runs only between Start session and Stop session, both logged. A package allowlist
(apps under test, system UI, Settings) limits what is recorded. Raw rows use the new kind
`auto_event`.

### Marking and labelling

- A floating mark button (accessibility overlay, no extra permission) stamps "this is the
  action" without leaving the app under test. The mark carries the app last seen in the
  foreground.
- Per-app rule files turn raw events into action keys. A rule matches one event type, `tap` or
  `field_cleared`, by package plus view id and/or a label regex. `field_cleared` means one text
  change removed all of a field's text (two or more characters); it is the signal for sends in
  Jetpack Compose apps, which report no tap events (seen with Google Messages on the emulator).
  From 0.5.1 it is also logged when a selection change finds a field empty, or showing its hint,
  while two or more typed characters are still pending for that field; the detail then ends
  with `no text change reported` (seen with Fossify Messages on the emulator).
  Rules are data files, so they can change without a new APK. Shipped rules: Google Messages
  send (field_cleared) and AOSP Camera shutter (tap), each checked on the emulator, and from 0.5.1
  Instagram send (field_cleared), from a rule taught on a Pixel 7a.
- The review list (Timeline, To review) holds marks without a label, auto labels nobody has
  accepted and stamped entries with no action. Raw events are under Everything and can be
  labelled from there. Accepted labels are normal `action` rows with `refers_to` pointing at the
  raw event.

### Screenshots

- Taken by the accessibility service (`AccessibilityService.takeScreenshot`, API 30+): no extra
  permission and no consent prompt (none appeared on the emulator).
  On Android 8 to 10 the feature is off and the app says so. Capture and screenshots resumed
  after a reboot on the emulator with no action in the app.
- Triggers: every tap on the mark button (always), each auto-labelled action (on by default,
  can be turned off), every tap (off by default).
- A `pending` screenshot row is written before each capture and updated with the result, so a
  refused, failed or interrupted capture stays visible. Screens of apps that block screenshots come back black; the entry records
  that the frame was empty rather than claiming a picture of the content.
- Stored as PNG in the app's private folder (no MediaStore rows), named after the entry, with
  sha256 computed at capture time and kept in the database.
- New entry field `screenshot`: file name, sha256, capture status, on the entry's original row
  (revision 0). The export copies the files to `screens/` and lists every file in the manifest
  with its hash at capture, its hash at export and whether they match.
- New entry fields `source` and `reviewed`; schema version 2.

### Footprint added in 0.2

- An enabled accessibility service is recorded in the device's secure settings; it is part of
  the test, and the session start and stop rows say when it was active.
- On Android 13+ a sideloaded app needs a one-time "Allow restricted settings" step before the
  service can be turned on (to be confirmed on a device).
- Some apps change behaviour when an accessibility service is on (mostly banking apps).
- Anything that uses UiAutomation (uiautomator, automation tools) pauses all accessibility
  services while it runs; each pause is logged as a disconnect and reconnect.
- Screenshots take space on the test device and are in any full file system extraction.
- Still no INTERNET permission, no receivers, no backup.

### Continuous video (optional, off the phone)

For sessions that need full video, record from the Mac with `scrcpy --record` over USB. Nothing
is written to the test phone. The logger's network time reference is used to align the video
with the log. Needs USB debugging on. Whether protected screens record as black this way is not
yet verified.

### Documentation output

An off-device script (`tools/make_documentation.py`) reads one or more exports (phone A, phone
B) and writes an `.xlsx`: Scenario (devices, detected changes, hash checks), Apps, one sheet per
app with Date, Time, Action, Content, Counterpart and a link to the screenshot, Needs review and
Captured events. It uses current revisions only, keeps each device's own order, and writes every
value as text so content cannot run as a formula.

## Notification listener (optional)

- `NotificationWatch` (NotificationListenerService, bound with BIND_NOTIFICATION_LISTENER_SERVICE) forwards
  every `onNotificationPosted` to `CaptureService.onPostedNotification`, which applies the session and app
  filters and the same handling as an accessibility notification event (repeat key, masking, package
  rules, category). While `NotificationWatch.connected`, accessibility TYPE_NOTIFICATION_STATE_CHANGED
  events are ignored. The start row's detail ends `notifications=listener|accessibility`
  (`Repo.notificationAccess()`, Android 8.1 and later).

## Notification rules

- When a package has rules with event `notification`, they decide and the category is not used: the first
  rule whose `label_regex` matches the unmasked text logs its action with the notification's (masked) text,
  the title as counterpart, detail `auto rule <id>`, referring to the raw notification row; no match, no
  label. Shipped: `zangi_notification` (".", received_message), `snapchat_notification`
  ("^sent you an? (chat|Snap)", received_message). Otherwise the category decides, except that a
  received_message is not labelled when the text only says someone is typing (`NotificationMap.isTypingOnly`).
- A `message_author` rule with no view id finds author lines by their words (`WatchJudge.authorsByText`):
  a line in the list, all in capitals, matching `label_regex` is this phone's author; one equal to a line
  outside the list in capitals (the chat title) is the other side's. Shipped: `snapchat_author` ("ME").
  With any author rule, a line with no author above it is labelled sent when it holds this phone's recent
  text, and is otherwise not labelled.

- Rules with event `typed_text_appeared`: during a look, a new line in the message list holding text this phone
  typed in the last 2 minutes (the line that is otherwise dropped as its own) is labelled with the rule's
  action, once per line text in 10 minutes. For apps whose message box has no view id, so no `field_cleared`
  rule can name it. Shipped: `wire_send`, `tiktok_send`, `whatsapp_send`, `messenger_send` (".", sent_message).
- The message box's text as it is typed is kept as this phone's own (`WatchJudge.setPendingOwn`, one text,
  replaced as it changes, kept when the box empties); a line equal to it counts as typed text. TikTok reports
  no clear on send, and its sent line shows before the typed text is written. Recorded looks log it as
  `remember` with list `pending`.

## Message text inside a line

- Rules with event `message_text` label nothing and decide no direction. When a line matches the pattern of
  one of the package's `message_text` rules, a received label from the side test, or a sent label from a
  rule with content `line`, carries the pattern's first group (trimmed) as its content instead of the whole
  line; the raw `text_appeared` row, the "own" and "notified" checks and the once-per-message keys still use
  the whole line. No match, or a blank group, keeps the whole line. The rule's action is required by the
  file format and not used. On import the pattern must have a group. Shipped: `messenger_message_text`
  ("^[^,\n]+, ([\s\S]+), double tap to see sent/receive date and time, double tap and hold to react on
  message$"): Messenger 587.0.0.54.96 (Galaxy A16 5G, English) builds each message's line as the name, the
  message and that hint on both sides of a chat, and earlier versions wrote all of it into the content
  (`kdl_check.py` and `kdl_locate.py` cut those rows down to the message). The hint is English; another
  language's line does not match and keeps the whole line.

## Picture descriptions

- Rules with event `description_appeared`: during a look, a view with no text whose content description
  matches one of the package's description rules is read as a line holding the description (leaf, in or
  out of the list as any line). In the side path such a line is labelled by the matching rule, like a
  text_appeared rule (one label per message key in 10 minutes). Shipped: `google_messages_image_sent`
  ("^You sent an? (image|picture|photo|video|GIF)\b.*", sent_message) before
  `google_messages_image_received` ("^.+ sent an? (image|picture|photo|video|GIF)\b.*", received_message).
  Both have no content: a picture has no text, and the description holds the time and, for a received
  picture, the sender. The raw row keeps the description. (0.6.0 shipped them with content `line`, which
  wrote the description into the content; `kdl_check.py` and `kdl_locate.py` clear it from those rows.)

## Recorded looks (testing only)

- Setting `record_screen_looks`, default off, cleared by `stopSession`. The start row's detail ends
  `looks=on|off`. When on, `LookLog` appends JSON lines to `looks-<UTC session start>.jsonl` in the app's
  external files dir (beside `actions-live.jsonl`), written in order on one thread. Never exported, never in
  the manifest or the hash chain; Start over deletes it.
- Every record has `n` (counter, restarts if the service reconnects), `el` (elapsedRealtime, the clock the
  watch's windows use) and `kind`: `reset` (active, mask_codes, shot_auto, all_apps, listed, capture) at
  every `syncSession`; `rules` (every field) after each reset and reload; `remember` (`list` own, notified or
  rule_labelled, `text` as remembered); `look` (package, key, width, at_newest, capped, lines as
  [text, left, top, right, bottom, inList, leaf], authors as [text, top]) just before `ChatWatch.look`;
  `skip` (reason: kdl_in_front, locked, no_window, no_package, not_watched, read_failed) for looks that
  ended before it.
- Lines are unmasked (the watch matches unmasked text).
- `WatchJudge` (pure Kotlin) makes every screen-watch decision; CaptureService reads the screen, feeds it
  each look, each remembered text and each reset, and writes the rows it returns in order (labels refer to
  their text_appeared row by a token). The time windows use the elapsed time given with each call, read
  once per look; before `WatchJudge` it was read again for each line, so a window could close in the
  middle of a look.
- `ReplayTest` replays folders of `looks.jsonl` plus that session's export rows (`tools/replay_folder.py`)
  through `WatchJudge` and requires, in order, every text_appeared row, every label that refers to one,
  and the screen_watch_active and screen_watch_summary rows. A made-up folder in the test resources always
  runs; recorded ones run with `KDL_REPLAY_DIR` set.

## In-app receives (from 0.6.0)

- `typeWindowContentChanged` from apps on the Setup list (not System UI, not while locked, not
  while KDL is in front) schedules one look at the active window 600 ms after the last change.
  While a session runs, KDL also looks every 3 s when no look ran in the last 3 s, clearing the
  node cache first (Android 14 and later), because some app builds send no content change for an
  arriving message.
  The look finds the screen's message list: the largest scrollable node that is not a
  HorizontalScrollView, ViewPager or ViewPager2. With a list, a line outside its subtree is reported
  with `inList` false and logged as `text_appeared` but never labelled. While the list offers
  `ACTION_SCROLL_FORWARD` (it can scroll toward newer items), the look is skipped by `ChatWatch`:
  no lines reported, nothing learned. A left line that is only a clock time, "Today", "Yesterday",
  a weekday, a month and day, "now", "just now" or a short relative time ("5 min", "2h", "12 mins ago")
  (`ChatWatch.isTimeOrDate`) is not labelled `received_message`. When no line seen before has moved
  (no old content outside the frame), a new line with more than two lines seen before entirely below
  it is not reported.
  With no list (Messenger), every line counts as in the list and the look is never skipped.
  A baseline taken while the list could scroll forward is taken again at the first look with
  the list at its end. The screen key is the last screen (package and title) together with the list's view id, else its
  class, else "no list". A left line that `ChatWatch.isStatusOnly` (a passing status such as
  "Downloading") is not labelled, in either labelling path.
- Rules with event `message_author` (shipped: `discord_author`, view `com.discord:id/author_name`)
  replace the side test for their package. Each new line takes the text of the nearest author view
  whose top is at or above its own (`ChatWatch.authorAbove`). Every line is logged as
  `text_appeared`; only a line in the list, from a node with no children, not an author view and
  not `isTimeOrDate` can be labelled. A line holding this phone's text of the last 2 minutes sets
  this phone's author for the package and is labelled `sent_message` ("holds text this phone just
  typed"). Once that author is known, a line under it is `sent_message` ("under this phone's own
  author") and a line under another author gets the rule's action unless a notification of the last
  2 minutes held it. Lines seen before the author is known wait (at most 200) and are labelled, with
  their own time, when it is learned. All of this is forgotten when a session starts or stops.
  The look collects visible view text (not content descriptions, not Button classes, not editable
  or password fields, nothing under a HorizontalScrollView, ViewPager or ViewPager2) with screen
  bounds. `ChatWatch` takes the first look at each screen (the
  last `screen` key) as a baseline. A line is new when its text shows more often than ever before
  on that screen and it is not above every line of old content; old content is text seen before,
  less the frame (text at the same top as at the baseline). Each new line not matching this phone's
  text sent in the last 2 minutes (typed or cleared field) is a `text_appeared` event with detail
  `side left|right|across` (AppWalk's side rule). A line that rule calls across takes a side when its
  left edge matches a line seen clearly on the left of that screen key, or its right edge one seen
  clearly on the right, and not both (Instagram's wide received bubbles). A left line not in a notification of the last 2
  minutes adds an unreviewed `received_message` (detail "auto: text appeared on the left of an open
  screen"), with a screenshot when inferred-action screenshots are on. System events
  `screen_watch_active` (first look of a session) and `screen_watch_summary` (looks, baselines,
  new lines; at session stop). A look where lines of the previous look are gone and every line that
  stayed is still at its baseline place is a jump (a fast scroll): nothing on it is new. Rules with
  event `text_appeared` are matched by `label_regex` against the line; content `line` puts the line
  in the labelled action, and content `line_before_label` puts only the part before the last match
  of the pattern, with the first line of the label added to the detail (`auto rule telegram_send:
  label Sent at 5:34 AM, Not seen`); the raw `text_appeared` row keeps the whole line. A matching rule replaces the side test; an incoming action is skipped
  when a notification of the last 2 minutes held the text. Typed text also counts as this phone's
  own text for 2 minutes; a line holding it is dropped unless a rule labels it outgoing. A rule labels
  a message once in 10 minutes, keyed on the line up to the end of its match, since a line can
  change in place after it came in ("Not seen" to "Seen"). Shipped: `telegram_receive`
  (`\nReceived at \d{1,2}:\d{2}` -> received_message) and `telegram_send`
  (`\nSent at \d{1,2}:\d{2}` -> sent_message), both `line_before_label` (0.6.0 shipped
  them as `line`, which wrote the label into the content; `kdl_check.py` and `kdl_locate.py` remove
  it from those rows). An edited message is not labelled: Telegram 13.2.2 writes its time as "edited
  5:34 AM" or "edited at 5:34 AM" (ChatMessageCell.timeString, PmEditedTodayAt), so the line reads
  "Sent at edited ..." and neither pattern matches. A message labelled before its edit is not labelled
  again, and no `edited_message` is inferred.

## Version 0.3

- Notifications (`typeNotificationStateChanged`) from captured apps are recorded as `notification`
  events with title as counterpart, text as content, direction `in`, and category. Categories
  `msg` and `missed_call` add unreviewed `received_message` and `missed_call`; `call` adds
  `incoming_call` only with `EXTRA_CALL_TYPE` 1 (incoming, API 31+). Notifications are recorded
  while locked. On Android 17 a notification event arriving while locked has no parcelableData
  (no title, text or category; seen on a Pixel 7a); it is recorded with the event's short text,
  detail "notification details withheld by Android while locked", and joins the review list until
  a label refers to it. Toasts are recognised by class name, not by missing data. Toasts (no Notification attached) and group summaries are skipped; the same
  notification within 60 s is logged once; the list resets each session. With "withhold codes"
  on (default), 4 to 8 digit runs in text mentioning a code are replaced in notifications,
  screen titles and tap labels.
- Teach mode: labelling a captured tap or field_cleared event, or a mark whose source event is
  found (the newest tap or cleared field in the same app, same boot, at most 30 s before), can
  save a rule to the local `rules.json`. A tap without a view id is matched on its whole label
  (anchored, case-insensitive); a cleared field needs a view id. Saving refuses when `rules.json`
  exists but does not parse cleanly. Taught and removed rules are logged; the manifest lists every rule in effect with its
  origin (bundled or local).
- `logger_build` records which build of KDL and which rules a session ran under. It is written
  right after every `capture_session_start`, and during a session when the build or the rules in
  effect change: at the first capture reconnect after KDL itself is updated (the update restarts
  the service, and the package receiver below ignores KDL), and after a rule is taught, imported
  or removed. A `rules.json` pushed with adb during a session is read at the next capture
  reconnect, and the row is written then. Its detail is `key=value` pairs joined by `; `: reason (`session_start`,
  `build_changed`, `rules_changed`), version_name, version_code, last_update_ms (the install time
  of this build, which changes on every install even when the name and code do not), commit and
  dirty (the git commit the APK was built from and whether the tree had changes not in it, set by
  Gradle; `unknown` without git), rules_sha256, bundled_rules and local_rules (counts). The rules
  hash is SHA-256 over the merged rules in effect, sorted by id, each written as its fields in the
  order id, package, event, view_id, label_regex, action, content, verified_with, each field as
  name, `:`, its length in UTF-8 bytes, `:`, the value, newline, or name, `:-`, newline when null.
  No build time is embedded: the two values depend only on the tree the APK is built from.
- During a session, a runtime receiver logs `app_installed`, `app_updated`, `app_removed` and
  `app_data_cleared` for captured apps with versions; at session start,
  `app_version_changed_since_last_seen` flags an app whose version differs from the last version
  logged, once.
- Hash chain, schema 3: `prev_hash` and `row_hash` on every row. The hash is SHA-256 over a
  canonical JSON of the row (keys sorted, no spaces, ASCII with \uXXXX escapes, window as whole
  milliseconds, without boot_wall_ms and screenshot) including prev_hash, in seq order from an
  empty first link. The manifest records the row count, last seq, last hash and the first break.
  Rows written before schema 3 are hashed on first use after the upgrade and a
  `hash_chain_backfilled` row says so. Free text is cleaned of unpaired UTF-16 surrogates (to
  U+FFFD) before it is stored and hashed, so the database, the export and both verifiers read the
  same text. The generator checks a noted hash with `--expect-hash` and warns when its chain
  result differs from the app's.

## View tree with screenshots (schema 4)

- With each screenshot the app saves the view tree of the window in front as XML, with the element
  and attribute names `uiautomator dump` writes (`hierarchy`, `node`, `text`, `resource-id`, `class`,
  `package`, `content-desc`, `bounds`, `password` and the state flags).
- Withheld: the text and description of a password field (by flag or input type, and fields seen as
  password fields earlier in the session). Nothing else. The verification-code filter is not
  applied: the tree is a record of the screen's text as shown.
- Saved only for an app under capture, never for System UI, never while the phone is locked.
  Otherwise the row says `not_captured:<why>` and there is no file.
- Files are in the app's private `files/trees/`, named after the entry, hashed at capture. The export
  copies them to `trees/`, lists them in the manifest under `view_trees` (hash at capture, at export,
  match) and puts `view_tree` (file, sha256, status) on the entry's original row beside `screenshot`.
- `capture_files` rows: after a screenshot and its tree are written, a `system_event` row with
  a JSON `detail` naming the entry (`entry_id`) and each file with its sha256 and status. `refers_to`
  is left empty on purpose: a row that refers to a mark counts as the mark's label. The
  row is hashed like any other, so the chain covers the files. The hashed field list of a row is
  unchanged, so exports from schema 3 and from the iOS app verify as before. The iOS app has no view
  tree and writes neither.
- Uses of the tree: the label form offers its text lines (top to bottom, each once, never from a
  password field) for Content and counterpart; `make_documentation.py` writes a Screen text sheet;
  `kdl_locate.py` searches the app's stores for the lines the tester did not log.
- `make_documentation.py` checks each tree against the manifest and each file named in a
  `capture_files` row against the hash in that row.

## Locator and checker (tools)

`tools/kdl_locate.py` finds where an app stored the logged values and times in an extraction;
`tools/kdl_check.py` grades a LEAPP artifact's LAVA output against the same entries. Both read
the export with `make_documentation.py` (sha256 and hash chain checks) and use the manifest's
tolerances. Details and limits are in the README.

## Later

- iOS build: in its own repository, [known-data-logger-ios](https://github.com/abrignoni/known-data-logger-ios),
  with the same export format and hash chain.
- An ALEAPP module for the logger's own database.
- Template packs per app; a look at the Demmel playbook format.

## Not verified yet

- BOOT_COUNT read without a permission on the Android 15 emulator (values 1, then 2 after a
  reboot), and on a Pixel 7a with Android 17 (no reboot tried there). Other versions not tried.
