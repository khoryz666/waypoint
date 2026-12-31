# Changelog

All notable changes to this project are documented here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Versions 1 to 4 were different apps. Their history is in git.

## [Unreleased]

## [5.0.4] - 2026-12-31

- Use UTF-8 byte length for Google Drive backup uploads and URL-encode file IDs.
- Guard leading tabs and carriage returns against CSV spreadsheet formula injection.

## [5.0.3] - 2026-12-29

- Scrolling keeps counting when an app opens a second page of its own. Before, the time and the nudge stopped there.
- A guessed night no longer covers work you timed while the phone lay still. Work started from the card, a widget or the tile and left on overnight does not start again in the morning.
- A scroll block you edited no longer disappears after a restart.
- The nightly backup comes back after Waypoint was force stopped.
- Restore asks which copy you want when your Drive has backups from more than one phone or install.
- Waypoint no longer stores the names of all your installed apps, only those you picked or switched off and those with time on record. Updating removes the others and keeps your history and choices.
- Scrolling time is caught up for a whole day after Waypoint was stopped, and the phone does less work when you time your nights yourself.

## [5.0.2] - 2026-12-24

- Turning on scrolling time opens usage access first, with Waypoint named on the page. If Android blocks it, Waypoint then opens App info and says what to tap, and comes back to usage access by itself.
- Work 10 min or Sleep on a scroll nudge closes the notifications and the app you were scrolling in.

## [5.0.1] - 2026-12-18

- Installed from an APK file on Android 13 and up, Waypoint first sends you to App info to allow restricted settings, so usage access can be turned on.
- Scrolling apps lists the picked and likely apps first, with the rest behind All apps. Picked apps stand out in green.
- Settings shows the version at the bottom.

## [5.0.0] - 2026-12-17

A new Waypoint, written from scratch. Nothing carries over from version 4.

- Three buttons: Work, Self and Sleep. One runs. Untimed time counts as Self.
- A day runs from waking up to the next waking up, also when you sleep past midnight.
- Scrolling time is counted by itself, in the apps you pick.
- A nudge at 10 minutes of scrolling offers 10 minutes of work. Near bedtime it offers sleep.
- Nights fill themselves in. You confirm or fix them.
- Fix any block: drag its ends, change it, split it or delete it, with Undo.
- Past shows the week, month and year, your labels and your best hours.
- Three widgets, a quick settings tile and a silent card with buttons.
- Nightly backup of the whole history to your own Google Drive.
