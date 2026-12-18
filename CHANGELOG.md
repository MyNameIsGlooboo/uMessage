# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.0.5] - 2026-12-18
### Changed
- A contact sent as text now holds the company and all emails as well as the name and numbers

## [1.0.4] - 2026-12-16
### Added
- Sharing a contact from another app to uMessage now also asks how to send it: name and number as text, or the contact file (MMS)

## [1.0.3] - 2026-12-16
### Added
- Attach > Contact now asks how to send the contact: name and number as text you can edit before sending, or a contact file (MMS) as before
### Fixed
- Attaching a contact file without the contacts permission no longer closes the app; it shows an error message instead

## [1.0.2] - 2026-12-01
### Fixed
- With a large address book, receiving a text could take so long that Android reported the app as not responding, and the text arrived late. Reading contact numbers is now much faster
- Setup: on Samsung phones with Android 16 or newer, the battery step no longer stays "not done" when the phone offers nothing to change for the default messaging app

### Added
- Setup: an optional "Alarms & reminders" step for on-time scheduled messages and reminders

## [1.0.1] - 2026-11-30
### Added
- Diagnostics (Settings > About): a log kept on the phone of what the app did and why (receiving, sending, scheduled messages, notifications, spam decisions, forwarding, backups, crashes). It holds no message text, numbers or names. Nothing is sent: you can view, share, save, turn off or clear it
- "Add to report" in a chat: attach one message you choose to the report, with digits hidden unless you choose to show them
### Changed
- The privacy policy now describes the diagnostic log

## [1.0.0] - 2026-11-29
First public release.
### Fixed
- The weekly Spam summary now shows the same 7-day number as the Spam tab
- A chat opened from the recycle bin shows only the messages in the bin. Before, scrolling up also showed other messages of that chat, and Delete forever hid them while they stayed on the phone
### Changed
- The privacy policy now also describes read aloud, voice typing, what the forwarding log holds, and which pictures have location and camera details removed

## [0.5.3] - 2026-11-26
### Fixed
- Recycle bin: a permanent delete now first checks that the message in the phone's store is still the one that was moved to the bin. A different message under the same internal number is left alone, and nothing is deleted when the store cannot be read

## [0.5.2] - 2026-11-25
### Fixed
- If the Spam list cannot be read, the Spam tab now says so and offers Retry instead of showing a spinner forever
- Sharing a long chat and sharing the decision log no longer delete each other's files
- Right-to-left languages (Persian, Arabic, Urdu): the Forward icon points the right way, and phone numbers in the Block confirmation stay in the right order
### Changed
- The two lines about the quiet Spam notification and looking at Spam once a week on the first-run Welcome page are now translated into all 20 other languages (they showed English before)
- The dialog for a label's name opens with the keyboard ready

## [0.5.1] - 2026-11-25
### Added
- The Spam tab shows again how many texts went to Spam in the last 7 days
- Settings > Setup warns when something needs attention (default SMS app, battery, permissions)
### Changed
- Messages, Spam, Forwarded and Archived share one top bar: a search icon and a menu that ends with Settings
- Each Settings page opens at the top instead of keeping the scroll position of the previous page
- Settings > Setup moved below Display
- The two different Spam protection screens are now one page
- The message menu in a chat (when you select a message) is shorter: chat-level actions such as Block and Allow moved out of it, "Select text" is removed because text can be selected in place, and "More" is gone

## [0.5.0] - 2026-11-25
### Added
- Spam is now a list of chats: a sender's whole chat is in Messages or in Spam, never split
- Welcome page: choose to sort unknown senders into Spam or keep everything in Messages, with a switch for a quiet notification for Spam texts (off), a weekly Spam summary (on by default) and a reminder to look at Spam once a week
- Blocking a sender moves the whole chat to Spam, with Undo
- People you wrote to and senders of a verification code stay in Messages; each has its own switch
### Changed
- Spam texts are stored in Android's own SMS store, marked read and silent, so other SMS apps can see them; older spam moves there and the old copies are deleted 30 days later
- One spam filter switch replaces Smart, Strict and Off
- Auto-delete of spam is off by default ("Keep forever")
- Only allow rules you made beat a block
- Rules cover both SIMs: one rule per number
- A picture message in Spam downloads when it is at most 1 MiB and the phone is not roaming
- The "hold numbers from other countries" option is removed
- Updated the phone number library (libphonenumber 9.0.44), so newer mobile ranges are recognised
### Fixed
- Some texts in Messages arrived with no notification or sound

## [0.4.14] - 2026-11-18
### Fixed
- On phones whose SMS store does not keep the archived flag (seen on a Samsung Galaxy S20 FE), archived chats vanished and new archives came back at once; uMessage now checks the write and keeps its own archive list there. Renaming a chat no longer resets its archive state. Restored backups archive through the same checked path
### Changed
- Not spam: every moved message leaves the list at once; the sender page dims its messages and shows a counter and bar for long moves; the Spam list shows a card that turns into the Undo bar
- Messages moved by Not spam keep their order (oldest first), so the chat preview shows the newest message
### Added
- Not spam on a sender name (for example a bank) asks once whether to always allow that name, with a warning that anyone can send texts under a name; one Undo takes back the move and the rule

## [0.4.13] - 2026-11-18
### Added
- Settings > Setup and permissions: one page that shows what uMessage still needs (default SMS app, contacts, SMS, notifications, battery) and opens the right place; a battery banner on Messages; the first-day checklist can be closed after 7 days
- A small picture that shows how texts are sorted (contacts to Messages, unknown senders to Spam, verification codes to Messages): on the welcome page, in the Unknown senders help and in an empty Spam tab
- "Mark all as read" shows a progress bar for long runs
### Changed
- Settings has two block lists: the Android list and the uMessage rules
- The "Block unknown numbers" switch is folded into the Unknown senders mode (Off with the switch on became Strict)
- Old blocked words are moved into rules automatically
- The old blocked words screen is only for viewing, deleting and exporting what is left
- With Smart or Strict, the old "Block unknown numbers" switch is dropped, so choosing Off now really is Off
- 20 languages have the new texts

## [0.4.12] - 2026-11-17
### Fixed
- A first password of 9-10 digits next to a password word (for example "رمز شخصی شما 1234567890") is a code now, so it no longer goes to Spam

## [0.4.11] - 2026-11-16
### Changed
- With two SIMs, every chat on Messages and Archived and every message on Spam names its SIM, not only the one that is not the default SIM

## [0.4.10] - 2026-11-16
### Changed
- The SIM name is the same on Messages, Spam (rows and SIM filter chips) and Archived: your nickname for the SIM, else the carrier, else "SIM n"
- Archived chats show the SIM chip, with the same rule as Messages

## [0.4.9] - 2026-11-16
### Changed
- "Keep forever" replaces "Never" in the choices for deleting old spam
- Login codes that end with the Persian opt-out line (like Taaghche) are no longer held as spam; texts with only that line and no sign of a code still are

## [0.4.8] - 2026-11-14
### Changed
- Back from the chat that "Not spam" opens returns to your Spam list, not to Messages
- The Spam search closes when you switch to another tab and back

## [0.4.7] - 2026-11-12
### Added
- Block messages that link to a website: a new "website link" rule type
- Each rule shows how many messages it blocked and when it last matched; a "Newest first" order in Rules
- "Mark all read" in the inbox menu, with Undo
- Search the Blocked messages from the main search and inside the Blocked screen
- "Always allow" in the "Why was this blocked?" dialog
- Keyword block rules are saved in the settings backup; MMS can be imported from an XML backup
- Codes with letters and digits (like ab12cd) are recognised next to a code word
- The reason a message failed to send is shown on the failed message

### Changed
- Saved contacts are no longer blocked by keyword, pattern, prefix or website rules (blocking a number still works)
- A chat opens even if phone-state permission is denied
- Blocked picture messages are not downloaded above 1 MB, while roaming, or past 100 stored files
- Faster incoming-message notifications
- A warning explains that blocking after a keyword blocks the whole sender
- Many small fixes from a full code review (sending, reminders, lists, search, backup)

## [0.4.6] - 2026-11-11
### Added
- Automatic forwarding is now available in every build, including Google Play
- Phone numbers in messages are tappable: call, copy, share or add to contacts
- A "new message" chip when a message arrives while you are scrolled up in a chat, and Undo after deleting messages in a chat
- Select several messages in a Blocked chat to move them to the inbox or delete them
- "Test on recent messages" in the rule editor
- Search inside a chat also finds older messages that are not loaded yet
- A PIN length hint on the lock screen and when you set a PIN

### Changed
- Deleting whole chats asks first, and left-swipe block asks first for people in your contacts
- A multi-attachment message that failed to send resends only the parts that were not sent
- Exports shared from the app are removed from the cache after 15 minutes
- Faster conversation list and search
- Many small fixes from a full code review

## [0.4.5] - 2026-11-09
### Added
- Tap a notification that holds only a verification code to copy the code (the notification closes; the Open button opens the chat). Turn it off in Settings > Notifications ("Copy the code when I tap the notification")
- A Copy chip under every message that has a code, showing the code itself
- A held (Spam) message with a code now shows the code hidden in its notification, with a Copy code button

### Changed
- The Spam tab shows chats with unread messages in bold
- The message counter in the composer now sits above the emoji button, and only when it is needed
- One rule for what a verification code is, everywhere: notifications, the list and chat chips, the Codes filter, the Spam filter, forwarding and categories. A labelled value such as "password: x7Kq2" counts, and copied codes always use Latin digits
- "Hide codes on the lock screen" now also hides the code in the conversation list, search results, the Spam tab, the Spam notification and "Why held?"
- The app never clears the clipboard by itself any more; copied codes are still marked sensitive

### Fixed
- Searching for a contact now finds them reliably

### Removed
- Two pop-up messages in the composer
- The unused "Recent codes" list and the old "Codes from unknown senders" setting (old backup files still restore)

## [0.4.4] - 2026-11-08
### Added
- Opening a chat at a message from Starred, search or notes briefly tints that message so you can find it
- Choose senders from your contacts when you add forward, allow and block rules

### Changed
- Starred now lists the starred messages themselves, one row per message, instead of one row per chat
- Less explanation text: secondary notes are behind an info icon
- Deleting a saved text has a clearer layout
- The Forwarded tab now shows as soon as you add a forward rule; you can hide it (a quiet "Hide" message appears once after the first rule, and the switch stays in Settings > Forwarding). It is no longer asked first. If you had already chosen to hide it, it stays hidden

### Fixed
- A starred picture message without text no longer shows an empty row

## [0.4.3] - 2026-11-08
### Added
- Optional message forwarding is now also in the Google Play build, the same as in the GitHub and F-Droid builds: off by default, you create the rules, it runs on the phone and sends by SMS on your own plan, and blocked or Spam messages are never forwarded

### Changed
- The privacy policy, the store descriptions (English and Persian), the README and the user guide now describe forwarding in every build
- The Forwarded tab, the Forwarding settings and "Always forward" in a chat are available in the Google Play build too
- The separate no-forwarding behaviour of the Google Play build, its manifest override and its tests are removed

## [0.4.2] - 2026-11-07
### Added
- Chinese (Traditional) and Urdu
- Backup now also covers blocked messages, the recycle bin, drafts, muted and hidden chats, saved texts, scheduled messages, notes, stars, labels and archived chats; backups are checked before saving
- Failed picture messages can be retried
- A picture message that was never downloaded shows "Picture message not downloaded" with a "Tap to download" button in the chat, with progress, a retry after a failure, and "no longer available" once the carrier has dropped it
- "Rate uMessage" (Google Play build) and "Send feedback" rows in Settings, plus an occasional Rate card
- An "Allow all" button on the welcome screen
- Allow keywords now also allow the sender
- A full backup while hidden chats are locked first asks to unlock them or skip them; the summary says how many hidden chats were left out
- "Save to Google Drive" on the Backup and restore screen, and "Restore from Google Drive": the backup is written to one file in the cache and handed to the Google Drive app, which does the upload; uMessage itself still has no network code or internet permission
- Tap the delivery status of a group message to see each person's state

### Changed
- Verification codes now arrive even when the message has a link (Strict still holds them)
- The "Blocked" tab and its screens are now called "Spam" (in all languages)
- Persian uses everyday spoken words (بلاک, لینک, بک‌آپ, اسپم, ...)
- A failed send now notifies loudly or quietly, following the notification sound setting
- Landscape: lists, chats, settings and the welcome screen stay clear of the system bars, and message bubbles are capped in width
- The Restore button is removed from the welcome screen; restore stays in Settings
- A shorter welcome
- Lock-screen notification text is hidden by default
- Search with Persian text or digits is much faster on large inboxes
- Deleted and unsent messages no longer show up in search
- Cache cleanup
- Long texts are no longer turned into picture messages by default; choose in Settings

### Fixed
- Verification codes such as 123-456 now arrive, and phone numbers are no longer treated as codes
- "Delete forever" in the Recycle Bin removes only the binned messages of a chat, not its live ones
- Scheduled messages are sent once; late ones are sent with a notice
- The Archived tab was missing on first launch
- Swiping a chat in the Blocked tab now shows its label ("Move to inbox")
- Backups can no longer end up as an empty 0-byte file
- Many small fixes

## [0.4.1] - 2026-11-07
### Added
- Restore and the language name (in its own language) as small chips on the welcome screen
- The uMessage icon on the welcome screen
- The recycle bin is first in the inbox menu and shows how many items it holds

### Changed
- Shorter welcome steps: an "Allow all" button with a short checklist, and shorter unknown-senders choices

## [0.4.0] - 2026-11-07
### Added
- Private notes on messages: one note per message, shown under the message, kept in backups and exports, searchable, with a mark on chats that have notes
- Sharing into uMessage from another app opens a "Share to" picker that starts with your recent chats (groups included) above the contacts; the search field filters both, and tapping a chat opens it with the shared text and files ready to send
- A switch for delivery reports on the welcome screen

### Changed
- Not spam moves the messages and allows the sender in one step (Undo available); from a blocked chat it opens the normal chat with the keyboard ready, so you can reply at once
- Delivery reports are on by default on new installs (existing installs keep their setting)

### Fixed
- A chat opened and left quickly could stay shown as unread: the chat is marked read even when you leave before it finished loading, a list refresh that started earlier no longer turns it unread again, the list updates when you come back, and its notification is cleared
- New installs now start with the intended defaults (recycle bin on, weekly summary off, delivery reports on); the app did not always recognise a new install.

### Removed
- "Also allow messages like this" and the "Always allow?" question after Not spam

## [0.3.0] - 2026-11-06
### Added
- Google Play build (`gplay` flavor) without automatic forwarding; GitHub and F-Droid builds keep it
- Store texts and changelogs rewritten for Google Play

### Changed
- The modes now differ as described: Smart lets verification codes without a link through, Strict blocks them too. The separate "Allow verification codes" switch is gone
- The old "Block unknown numbers" switch on the Blocked numbers screen no longer overrides Smart; it only makes Off behave like Strict, and its description says so
- Numbers you have texted count as known senders, like contacts
- Adding a rule checks it before the sheet closes: unsafe or catch-all patterns are refused with a message, a failed save keeps your text, and allowed keywords, broad rules and blocks of allowed values ask you to confirm
- Exported rules keep their SIM and note; importing shows a preview first and can be undone
- Blocked keywords keep commas when exported, blank and duplicate keywords are dropped, and the keyword dialog survives rotation
- Blocked-numbers import accepts only phone numbers and says how many entries it skipped

## [0.2.0] - 2026-11-01
### Added
- Bottom navigation with Messages, Blocked and Archived tabs; the Blocked tab shows how many messages were blocked since you last opened it
- New lock screen with dark mode, a wrong-PIN countdown and rotation support
- Emoji picker in the message field
- Undo on every action in the blocked messages and decision log screens
- Dark versions of the Sky and Sunset themes
- Blocked screen: a button that opens the blocking settings, and the current unknown-sender mode with "Change"
- Default SIM setting inside the app: same as phone, SIM 1, SIM 2 or ask every time
- SIM badge on the send button; long-press it to pick a SIM for one message
- Relative date separators in threads (Today, Yesterday, weekday)
- Shared-axis screen transitions and predictive back
- New warm amber launcher icon with a white shield-bubble mark, with a matching splash screen and themed icon

### Changed
- "Allow verification codes" is now on by default for new installs, so login codes from unknown senders are not blocked in Strict mode
- All screens and dialogs rebuilt in Jetpack Compose Material 3 with Pixel-style grouped settings and a large collapsing top bar
- Google Sans Flex and Roboto fonts, Material Symbols icons, filled send icon
- Right-to-left messages and the message field now align and flow right-to-left
- Text keeps its full Material 3 line height, centred, so rows, buttons and chips match the spec and Persian and English lines are the same height
- Persian and Arabic text uses the bundled Vazirmatn font (Android 10 and later) instead of the device's fallback font
- Removed the SIM label from the thread top bar and the "SMS" label from the message field
- Smart is now the default unknown-sender mode for new installs
- The conversation list rebuilds in about 1 second instead of 10, newest threads first
- The app opens straight to the conversation list; the splash screen stays until the list is ready (about 0.4 seconds on a phone)
- Material You is the default theme
- Settings open from a button in the search bar instead of the three-dot menu; the Recycle bin opens from Settings
- Font size and date and time format now follow the system settings
- Message field: no separate gallery button (Photo and Video are under "+"), and the icons are evenly spaced
- The Rules screen hides SIM choices on phones with one SIM

### Fixed
- Scrolling the conversation list no longer swipes or selects rows by accident
- Dialogs now close and release their composition
- Threads no longer show as unread after all their messages are read (seen on Xiaomi phones)
- "Mark unread" now sticks on threads that only contain sent messages

### Security
- App data is no longer included in Android/Google backups or device-to-device transfer: blocked messages, conversations database, decision log and settings (including the app-lock PIN hash) stay on the phone
- The MMS download receiver is no longer exported, so other apps cannot make uMessage read a file or insert a fake MMS
- Main, Archived and Recycle bin screens can no longer be opened directly by other apps
- Removed the unused `READ_SYNC_SETTINGS` permission and a bogus `SMS_RECEIVED` permission entry
- `USE_BIOMETRIC` is declared again, so biometric app unlock does not rely on the deprecated fingerprint permission
- "Allow verification codes" no longer lets a code message with a link through, a common phishing shape; such messages follow the normal Strict or Smart decision. Codes in the standard origin-bound format (last line `@example.com #123456`) are still allowed
- Scheduled messages are re-armed when the exact-alarm permission is granted again
- App can no longer be moved to external storage (it must receive boot broadcasts as the SMS app)

### Build
- CI also builds the minified release APK (unsigned) and lints the release variant on every push; detekt runs as a report
- Release workflow fails instead of publishing an unsigned APK, and passes signing secrets through the environment
- JitPack limited to the groups that need it; `mavenLocal()` removed
- Room schemas are committed under `app/schemas/`
- Gradle build cache, parallel execution and configuration cache enabled; build script cleanups; unused app viewBinding turned off; `androidx.core:core-splashscreen` 1.2.0 added
- Compose BOM 2025.09.01 to 2026.06.01
- Stale lint and detekt baseline entries removed
- Issue templates, CONTRIBUTING and CODEOWNERS now point to this project

## [1.10.2] - 2026-10-21
### Changed
- Updated translations

## [1.10.1] - 2026-10-10
### Changed
- Updated translations

### Fixed
- Fixed startup crash on Android 11 and below

## [1.10.0] - 2026-10-10
### Added
- Added inline audio player for MMS attachments ([#261])

### Changed
- Improved error messages when a message fails to send ([#315])
- Updated translations

### Fixed
- Fixed exposed action receivers for security ([#834])
- Fixed group message creation on Xiaomi devices ([#41])
- Fixed incorrect SMS/MMS deletion from notifications in rare cases
- Fixed MMS images stuck on "Sending" when sent together ([#185])
- Partially fixed MMS image sending failures ([#45])

## [1.9.1] - 2026-07-19
### Changed
- Updated translations

### Fixed
- Fixed missing private contact names in message list and threads ([#829])

## [1.9.0] - 2026-07-12
### Added
- Added a group message format choice on the first group send ([#52])

### Changed
- Updated translations

### Fixed
- Partially fixed issue with sending MMS images ([#45])
- Fixed slow loading of the conversation list ([#234])

## [1.8.1] - 2026-07-09
### Changed
- Updated translations

### Fixed
- Fixed messages being sent to the wrong contact ([#615])
- Fixed incomplete message exports ([#713])
- Fixed crash when viewing older messages
- Other stability improvements

## [1.8.0] - 2026-01-30
### Added
- Added support for custom fonts
- Added "Copy number to clipboard" option inside chat overflow menu ([#651])

### Changed
- Improved multi-message copy formatting with timestamps and sender names
- Updated translations

### Fixed
- Fixed missing notifications in some cases ([#159])
- Fixed incorrect blocking of MMS messages in some rare cases ([#644])
- Fixed issue with importing alphanumeric blocked numbers ([#282])
- Fixed issue where scheduled messages were not sent after a reboot or app updates ([#641])

## [1.7.0] - 2025-12-16
### Added
- Ability to select and copy multiple text messages at once ([#600])

### Changed
- Updated translations

### Deprecated
- Deprecated the recycle bin feature ([#290])

### Fixed
- Fixed new conversation shortcut ([#416])
- Fixed blocking MMS messages from unknown numbers ([#610])

## [1.6.0] - 2025-10-29
### Changed
- Compatibility updates for Android 15 & 16
- Calling now works directly without launching dialpad ([#562])
- Search bar is now pinned to the top when scrolling
- Updated translations

### Fixed
- Fixed freezing when sending messages ([#574])

## [1.5.0] - 2025-10-18
### Added
- Unread badge count for conversations ([#177])

### Changed
- Optimized loading messages in conversations ([#234])
- Updated conversation item design to be more compact ([#376])
- Pin/unpin actions now always show as action buttons in the menu ([#561])
- Updated translations

### Fixed
- Fixed position reset when opening attachments in conversations ([#82])
- Fixed automatic scroll to searched message in conversations ([#350])
- Fixed non-standard text and avatar sizes in list items
- Fixed "Mark as read" not working in some cases ([#264])

## [1.4.0] - 2025-10-12
### Added
- Ability to save multiple attachments ([#75])
- Ability to select numbers that aren't starred when starting a new conversation ([#153])

### Changed
- Reordered menu options throughout the app
- Updated translations

### Fixed
- Fixed keyword blocking for MMS messages ([#99])
- Fixed contact number selection when adding members to a group ([#456])
- Fixed a glitch in pattern lock after incorrect attempts
- Fixed disabled send button when sending images without text ([#165])

## [1.3.0] - 2025-09-09
### Added
- Option to keep conversations archived ([#334])

### Changed
- Updated translations

## [1.2.3] - 2025-08-21
### Changed
- Updated translations

### Fixed
- Fixed stale/missing notification badge on some devices

## [1.2.2] - 2025-08-01
### Changed
- Updated translations

### Fixed
- Fixed inability to view messages when there is no SIM card ([#461])

## [1.2.1] - 2025-06-17
### Changed
- Preference category labels now use sentence case
- Updated translations

## [1.2.0] - 2025-06-04
### Added
- Conversation shortcuts ([#209])

### Changed
- Updated translations

## [1.1.7] - 2025-04-01
### Changed
- Added more translations

### Fixed
- Fixed incorrect cursor position when reopening the app ([#349])
- Fixed scrolling issue on conversation details screen ([#359])

## [1.1.6] - 2025-03-24
### Changed
- Other minor fixes and improvements
- Added more translations

### Removed
- Removed storage permission requirement ([#309])

### Fixed
- Fixed crash when viewing messages
- Fixes incorrect author name in group messages ([#180])

## [1.1.5] - 2025-02-02
### Changed
- Added more translations

### Fixed
- Fixed issue with third party intents ([#294])
- Fixed toast error when receiving MMS messages ([#287])
- Fixed RTL layout issue in threads ([#279])

## [1.1.4] - 2025-01-23
### Changed
- Added more translations

### Fixed
- Fixed issue with forwarding messages ([#288])

## [1.1.3] - 2025-01-05
### Changed
- Added more translations

### Fixed
- Fixed issues with conversation date update ([#225], [#274])

## [1.1.2] - 2025-01-05
### Changed
- Added more translations

### Fixed
- Fixed issues with conversation date update ([#225], [#274])

## [1.1.1] - 2025-01-04
### Changed
- Improved third party SMS/MMS intent parsing ([#217], [#243])
- Modified short code check to exclude emails ([#115])
- Other minor bug fixes and improvements
- Added more translations

### Fixed
- Fixed issue with messages draft deletion ([#13])
- Fixed multiple toast errors for MMS messages ([#70], [#262])
- Fixed some layout issues in message thread ([#135])

## [1.1.0] - 2024-12-27
### Changed
- Replaced checkboxes with switches
- Improved app lock logic and interface
- Other minor bug fixes and improvements
- Added more translations

### Removed
- Removed support for Android 7 and older versions

### Fixed
- Fixed various issues related to importing/exporting messages
- Fixed keyword blocking for MMS messages
- Fixed issue with messages draft deletion

## [1.0.1] - 2024-02-09
### Changed
- Minor bug fixes and improvements
- Added some translations

## [1.0.0] - 2024-01-24
### Added
- Initial release

[#13]: https://github.com/FossifyOrg/Messages/issues/13
[#41]: https://github.com/FossifyOrg/Messages/issues/41
[#45]: https://github.com/FossifyOrg/Messages/issues/45
[#52]: https://github.com/FossifyOrg/Messages/issues/52
[#70]: https://github.com/FossifyOrg/Messages/issues/70
[#75]: https://github.com/FossifyOrg/Messages/issues/75
[#82]: https://github.com/FossifyOrg/Messages/issues/82
[#99]: https://github.com/FossifyOrg/Messages/issues/99
[#115]: https://github.com/FossifyOrg/Messages/issues/115
[#135]: https://github.com/FossifyOrg/Messages/issues/135
[#153]: https://github.com/FossifyOrg/Messages/issues/153
[#159]: https://github.com/FossifyOrg/Messages/issues/159
[#165]: https://github.com/FossifyOrg/Messages/issues/165
[#177]: https://github.com/FossifyOrg/Messages/issues/177
[#180]: https://github.com/FossifyOrg/Messages/issues/180
[#185]: https://github.com/FossifyOrg/Messages/issues/185
[#209]: https://github.com/FossifyOrg/Messages/issues/209
[#217]: https://github.com/FossifyOrg/Messages/issues/217
[#225]: https://github.com/FossifyOrg/Messages/issues/225
[#234]: https://github.com/FossifyOrg/Messages/issues/234
[#243]: https://github.com/FossifyOrg/Messages/issues/243
[#261]: https://github.com/FossifyOrg/Messages/issues/261
[#262]: https://github.com/FossifyOrg/Messages/issues/262
[#264]: https://github.com/FossifyOrg/Messages/issues/264
[#274]: https://github.com/FossifyOrg/Messages/issues/274
[#279]: https://github.com/FossifyOrg/Messages/issues/279
[#282]: https://github.com/FossifyOrg/Messages/issues/282
[#287]: https://github.com/FossifyOrg/Messages/issues/287
[#288]: https://github.com/FossifyOrg/Messages/issues/288
[#290]: https://github.com/FossifyOrg/Messages/issues/290
[#294]: https://github.com/FossifyOrg/Messages/issues/294
[#309]: https://github.com/FossifyOrg/Messages/issues/309
[#315]: https://github.com/FossifyOrg/Messages/issues/315
[#334]: https://github.com/FossifyOrg/Messages/issues/334
[#349]: https://github.com/FossifyOrg/Messages/issues/349
[#350]: https://github.com/FossifyOrg/Messages/issues/350
[#359]: https://github.com/FossifyOrg/Messages/issues/359
[#376]: https://github.com/FossifyOrg/Messages/issues/376
[#416]: https://github.com/FossifyOrg/Messages/issues/416
[#456]: https://github.com/FossifyOrg/Messages/issues/456
[#461]: https://github.com/FossifyOrg/Messages/issues/461
[#561]: https://github.com/FossifyOrg/Messages/issues/561
[#562]: https://github.com/FossifyOrg/Messages/issues/562
[#574]: https://github.com/FossifyOrg/Messages/issues/574
[#600]: https://github.com/FossifyOrg/Messages/issues/600
[#610]: https://github.com/FossifyOrg/Messages/issues/610
[#615]: https://github.com/FossifyOrg/Messages/issues/615
[#641]: https://github.com/FossifyOrg/Messages/issues/641
[#644]: https://github.com/FossifyOrg/Messages/issues/644
[#651]: https://github.com/FossifyOrg/Messages/issues/651
[#713]: https://github.com/FossifyOrg/Messages/issues/713
[#829]: https://github.com/FossifyOrg/Messages/issues/829
[#834]: https://github.com/FossifyOrg/Messages/issues/834

[Unreleased]: https://github.com/MyNameIsGlooboo/uMessage/compare/0.2.0...HEAD
[0.2.0]: https://github.com/MyNameIsGlooboo/uMessage/compare/1.10.2...0.2.0
[1.10.2]: https://github.com/FossifyOrg/Messages/compare/1.10.1...1.10.2
[1.10.1]: https://github.com/FossifyOrg/Messages/compare/1.10.0...1.10.1
[1.10.0]: https://github.com/FossifyOrg/Messages/compare/1.9.1...1.10.0
[1.9.1]: https://github.com/FossifyOrg/Messages/compare/1.9.0...1.9.1
[1.9.0]: https://github.com/FossifyOrg/Messages/compare/1.8.1...1.9.0
[1.8.1]: https://github.com/FossifyOrg/Messages/compare/1.8.0...1.8.1
[1.8.0]: https://github.com/FossifyOrg/Messages/compare/1.7.0...1.8.0
[1.7.0]: https://github.com/FossifyOrg/Messages/compare/1.6.0...1.7.0
[1.6.0]: https://github.com/FossifyOrg/Messages/compare/1.5.0...1.6.0
[1.5.0]: https://github.com/FossifyOrg/Messages/compare/1.4.0...1.5.0
[1.4.0]: https://github.com/FossifyOrg/Messages/compare/1.3.0...1.4.0
[1.3.0]: https://github.com/FossifyOrg/Messages/compare/1.2.3...1.3.0
[1.2.3]: https://github.com/FossifyOrg/Messages/compare/1.2.2...1.2.3
[1.2.2]: https://github.com/FossifyOrg/Messages/compare/1.2.1...1.2.2
[1.2.1]: https://github.com/FossifyOrg/Messages/compare/1.2.0...1.2.1
[1.2.0]: https://github.com/FossifyOrg/Messages/compare/1.1.7...1.2.0
[1.1.7]: https://github.com/FossifyOrg/Messages/compare/1.1.6...1.1.7
[1.1.6]: https://github.com/FossifyOrg/Messages/compare/1.1.5...1.1.6
[1.1.5]: https://github.com/FossifyOrg/Messages/compare/1.1.4...1.1.5
[1.1.4]: https://github.com/FossifyOrg/Messages/compare/1.1.3...1.1.4
[1.1.3]: https://github.com/FossifyOrg/Messages/compare/1.1.2...1.1.3
[1.1.2]: https://github.com/FossifyOrg/Messages/compare/1.1.1...1.1.2
[1.1.1]: https://github.com/FossifyOrg/Messages/compare/1.1.0...1.1.1
[1.1.0]: https://github.com/FossifyOrg/Messages/compare/1.0.1...1.1.0
[1.0.1]: https://github.com/FossifyOrg/Messages/compare/1.0.0...1.0.1
[1.0.0]: https://github.com/FossifyOrg/Messages/releases/tag/1.0.0
