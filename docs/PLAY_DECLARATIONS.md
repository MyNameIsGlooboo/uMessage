# Google Play declarations (owner to-do)

Owner decisions (final): keep scheduled messages with exact alarms; keep tap-to-call (`CALL_PHONE`); keep Location. The Google Play build removes the three photo permissions (`READ_MEDIA_IMAGES`,
`READ_MEDIA_VISUAL_USER_SELECTED`, `READ_EXTERNAL_STORAGE`) that the foss build keeps for its recent photos strip, so the Play build
needs no Photo and video form; see section 2. Each sensitive permission below that has a form needs a declaration in
Play Console, App content.
Fill them in before the release goes to review. The texts are honest and short; edit the wording, not the facts.

Sensitive permissions in the manifest: `READ_SMS`, `WRITE_SMS`, `SEND_SMS`, `RECEIVE_SMS`, `RECEIVE_MMS` (SMS and Call
Log form); `SCHEDULE_EXACT_ALARM` (no form expected, see section 3); `FOREGROUND_SERVICE_DATA_SYNC` (Foreground service form); `ACCESS_COARSE_LOCATION`,
`ACCESS_FINE_LOCATION` (Location); `CALL_PHONE` (no form, but a core-feature check). Also requested:
`READ_CONTACTS`, `READ_PHONE_STATE` and `POST_NOTIFICATIONS`.

## 1. SMS and Call Log (App content > Sensitive app permissions)

- Form answers: core functionality **Default SMS handler**. Call Log permissions: none requested (no `READ_CALL_LOG`,
  `WRITE_CALL_LOG`, `PROCESS_OUTGOING_CALLS`).
- Code: whole app; role request in onboarding (`RoleManager.ROLE_SMS`), receivers in `receivers/`, sending in
  `messaging/`.
- Google may ask for: a video of first launch, the "Set as default SMS app" dialog, receiving a message, sending a
  reply, a chat from an unknown sender going to the Spam tab, blocking a chat.
- Storage: every message, spam included, is written to Android's own SMS database (`WRITE_SMS`). Spam is stored there
  marked read and seen; the app only decides whether a chat shows in Messages or in Spam. A spam MMS is downloaded
  like any other (up to 1 MiB, not while roaming), because a group MMS cannot be told apart before the download.
- Risk: low. A complete default SMS app is the listed core use. Fallback: none needed.

## 2. Photo and video permissions (`READ_MEDIA_IMAGES`, `READ_MEDIA_VISUAL_USER_SELECTED`; foss build only, no form for Google Play)

- Form answers: be honest that this is a convenience, not the core function: select the closest use ("Other") and
  describe the recent photos strip. Do not claim gallery or file-manager status.
- Code: `ui/thread/RecentPhotosAccess.kt` (which permission, which access level), `ui/thread/RecentPhotos.kt` (the row
  of thumbnails), shown from `ui/thread/AttachSheet.kt`; the permission is requested through the row's Allow button.
  The row appears fully only after the user allows it, a picture is read only when tapped, and the system Photo picker
  (`PickVisualMedia` in `ThreadActivity`) works without any permission.
- Google may ask for: a video of the attach menu, the permission prompt, the strip showing, a tap attaching a picture.
- Risk: **real**. Google restricts these permissions to apps whose core function needs persistent media access and
  tells apps that pick pictures occasionally to use the photo picker. An SMS app's recent photos strip may be refused.
- Override, now in place: the Play (gplay) build does not request these permissions, so no Photo and video form is
  needed for it. `app/src/gplay/AndroidManifest.xml` removes `READ_MEDIA_IMAGES`, `READ_MEDIA_VISUAL_USER_SELECTED` and
  `READ_EXTERNAL_STORAGE` (`tools:node="remove"`), `RecentPhotosFlavor.AVAILABLE` is false in the gplay source set, so
  `RecentPhotosRow` returns early and never asks, and the system photo picker stays. The foss build keeps the row.
  `checkPlayManifestGplayRelease` (build.gradle.kts, run before `bundleGplayRelease`, `assembleGplayRelease` and
  `check`) fails the build if the merged gplay manifest has INTERNET, ACCESS_NETWORK_STATE, READ_MEDIA_IMAGES or READ_MEDIA_VISUAL_USER_SELECTED. The check does not
  look for `READ_EXTERNAL_STORAGE`.
  If this form is no longer needed, leave it unanswered or declare "no photo permission" in Play Console.

## 3. Exact alarms (`SCHEDULE_EXACT_ALARM`)

- Form answers: a user-facing feature that needs a message at an exact time: scheduled send and message reminders,
  both set by the user for a time they pick. It is not an alarm clock, timer or calendar app, so say plainly that it
  is user-scheduled messaging. `USE_EXACT_ALARM` is not declared.
- Code: `messaging/ScheduledMessage.kt` (`scheduleMessage`), `messaging/MessageReminders.kt` (`armReminder`),
  `receivers/ScheduledMessageReceiver.kt` and `receivers/RescheduleAlarmsReceiver.kt` (re-arming after boot),
  `ui/thread/ThreadScheduleUi.kt` (asks once for "Alarms & reminders"), `ui/setup/SetupRows.kt` and
  `ui/setup/SetupPage.kt` (the optional Setup row), `helpers/NotificationHelper.kt`
  (`ACTION_REQUEST_SCHEDULE_EXACT_ALARM`). Without the permission the code already uses `setAndAllowWhileIdle`.
- Setup row: the "Setup and permissions" page shows an optional "Alarms & reminders" row on Android 12+. It is never
  a warning and opens the same system setting; scheduled messages still send, possibly late.
- Google may ask for: a video of scheduling a message for a given time, the exact-alarm setting, the message sending at
  that time.
- Risk: low. Only `SCHEDULE_EXACT_ALARM` is declared (not `USE_EXACT_ALARM`); the user grants it and Android 14 and
  newer deny it by default. No exact-alarm form is expected: verify in Play Console that none is asked, and keep the
  text above in case a reviewer asks.
- Fallback: remove `SCHEDULE_EXACT_ALARM` from the Play build; scheduled messages and reminders then go out a few
  minutes late (inexact alarms). The code supports this: it checks `canScheduleExactAlarms` everywhere.

## 4. Foreground service (`FOREGROUND_SERVICE_DATA_SYNC`)

- Form answers: type **Data sync**; the user starts it (Export or Restore); it ends when the transfer ends or the user
  presses Stop.
- Code: `services/BackupService.kt` (`startForeground`, Stop action `ACTION_CANCEL`); manifest entry
  `.services.BackupService` with `foregroundServiceType="dataSync"`.
- Google may ask for: a video of Settings > Backup > start an export, leave the app, see the notification, return.
- Risk: low to medium. Data sync is accepted for user-started transfers; the Stop button and visible progress
  notification help. Fallback: run export and restore only while the app is open.

## 5. Location (`ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`)

- Form answers: foreground location only, no background location. Used only to put a map link into the message field
  when the user taps Location in the attach menu: one fix, approximate accepted, nothing stored, nothing sent by the
  app (Data safety: read on tap, not collected).
- Code: `helpers/LocationSharer.kt` (`LocationManagerCompat.getCurrentLocation`), driven by
  `ui/thread/ThreadLocationController.kt`; permission request from `ThreadActivity`.
- Google may ask for: a video of tapping Location, the permission prompt, the link appearing in the message field.
- Risk: low to medium. Foreground, user-triggered location is normally accepted, but it must be a visible feature and
  the privacy policy must name it (it does).
- Fallback: remove both permissions and the Location entry, or hand the user to the system map app to pick a place.

## 6. Tap to call (`CALL_PHONE`)

- Form answers: no special form, and it is not a Call Log permission. It must serve a core feature: tapping a phone
  number in a chat, contact card or conversation details calls it. It is asked at the moment of the tap; if refused,
  the dialer opens with the number filled in.
- Code: `extensions/Activity.kt` (`dialNumber`: checks the number, requests `PERMISSION_CALL_PHONE`, then
  `ACTION_CALL`, else `ACTION_DIAL`), `extensions/DialIntent.kt` (`callIntent`, `isDialableNumber`: only digit-style
  numbers become an intent). Callers: `ThreadConversationActions.kt`, `ConversationDetailsActivity.kt`,
  `MainRoutes.kt`, `VCardViewerActivity.kt`.
- Google may ask for: nothing in the console; a review may ask where the call button is. A short video of tapping a
  number and the call starting covers it.
- Risk: low to medium. Play expects calling only where it is a core feature; for a messaging app that is a stretch
  but common. One stray tap on a scam number can place a call at once, which is the cost of this choice.
- Fallback: delete `CALL_PHONE` and always use `ACTION_DIAL` (the number is filled in and the user presses call).

## 7. Texts to paste

<details>
<summary>Plain texts for the console (click to open, then copy)</summary>

```text
=== SMS: core functionality (Default SMS handler) ===
uMessage is a complete SMS and MMS messaging app. It asks to become the default SMS app during first launch (Android
role dialog) and works only while it holds that role. It receives, stores, shows and sends text and picture messages,
group messages and threads, and sorts the chats of unknown and blocked senders into a Spam tab. Every message, spam
included, is stored in the phone's own SMS database, so the user loses nothing when switching to another SMS app.
SMS permissions are used only for these functions. Nothing is sent to any server. The app does not request call log
permissions.

=== Photo and video permissions: foss build only, NOT used for Google Play (the Play build has none) ===
In a conversation, the attach menu shows a row of the user's most recent pictures so a picture can be attached with
one tap. The app asks for the permission only when the user taps the Allow button in that row. A picture is read only
when the user taps it; by default location and camera details are removed from the copy that is sent. The system
photo picker is always available without this permission. Nothing leaves the phone except the message the user sends.

=== Exact alarms (SCHEDULE_EXACT_ALARM; only if Play Console asks) ===
The user can schedule a text message to be sent at a time they choose, and set a reminder on a message. These are
user-scheduled events: a message sent late (for example a birthday wish at midnight, or a meeting reminder) fails its
purpose. The app asks the user to allow "Alarms & reminders" only when they schedule something. The "Setup and
permissions" page also shows an optional row for the same setting. If it is not allowed, the app uses approximate
alarms and still sends. There is no other use of exact alarms.

=== Foreground service (FOREGROUND_SERVICE_DATA_SYNC) ===
uMessage is an SMS app. When the user chooses to export all messages to a file, or restore messages from a backup
file, the work can take minutes on large inboxes. The app runs it in a foreground service (BackupService, type
dataSync) with a visible progress notification and a Stop button, so the transfer keeps going if the user leaves the
app. It starts only after the user taps Export or Restore, and ends when the transfer finishes or is stopped. Nothing
is sent over a network.

=== Location (ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION) ===
Used only when the user taps Location in the attach menu of a conversation: the app reads the position once while it is
open (no background location), approximate is accepted, and puts a map link into the message field. The user presses
Send. The position is not stored and not sent anywhere by the app.

=== CALL_PHONE (if asked) ===
When the user taps a phone number in a conversation, contact card or conversation details, the app calls that number.
The permission is asked at the moment of the tap. If the user refuses, the dialer opens with the number filled in.
The app does not read, write or intercept the call log.
```

</details>

Video notes: one short screen recording per form is enough (portrait, no personal messages visible; use the emulator
or a test SIM with sample numbers). Do not show real names or numbers.

## 8. Foreground service text (saved copy)

Copied from the review notes (F9, item PL-FGS):

> uMessage is an SMS app. When the user chooses to export all messages to a file, or restore messages from a backup
> file, the work can take minutes on large inboxes. The app runs it in a foreground service (BackupService, type
> dataSync) with a visible progress notification and a Stop button, so the transfer keeps going if the user leaves the
> app. It starts only after the user taps Export or Restore, and ends when the transfer finishes or is stopped.
> Nothing is sent over a network.

Video: Settings, Backup, start an export, leave the app, see the notification, open it again.

## 9. Message forwarding (optional feature)

On 8 Nov 2026 a human Google Play Developer Support reviewer confirmed in writing:

> Optional, user-configured, on-device SMS forwarding to numbers the user enters is allowed for the default SMS
> handler. It needs no extra declaration and no Data safety collection entry. The in-app privacy policy and the Play
> Store description must accurately and prominently disclose the feature (optional, runs locally on the device, sends
> by SMS using the user's own carrier plan).

What the app does: off by default; the user creates a rule in Settings > Forwarding; matching incoming messages are sent
as normal SMS to up to three numbers the user typed, from the user's own number, on the user's own plan. Only texts that
land in Messages are forwarded; texts in Spam, including those from blocked senders, never are; verification codes only
if that rule's switch is on; a daily limit and an hourly cap per rule exist. Nothing goes through a server, there is no
INTERNET permission, and no SMS permission was added (SEND_SMS, READ_SMS and RECEIVE_SMS are already declared for the
default SMS handler).

Disclosure places: PRIVACY.md (section "Forwarding messages (optional)"), the full description in every language, and
the Forwarding screens in the app (they say each forward is a paid SMS).
