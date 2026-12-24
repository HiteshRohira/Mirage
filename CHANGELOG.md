# Changelog

## [1.3.3] — 2026-12-24

- Animations are back, and you choose how much of them you want: Control Center → Launcher settings → Animations. Smooth is the full slides and fades, Quick plays them in half the time, and Instant turns them off.

## [1.3.2] — 2026-12-24

- Everything answers in the next picture on the screen: moving between apps, All apps, Control Center and Bluetooth no longer slide or fade into place.
- Control Center opens over any app at once, and the app keeps playing underneath. This uses Mirage's Settings button service; without it, Control Center opens as before.
- The phone remote stays on your phone and opens ready to use, even before the TV has answered. It refreshes itself after an update of Mirage.
- The phone remote no longer waits when the browser holds spare connections open.
- Home's own background shows while Mirage starts, instead of a black screen, and Home follows sooner.
- AirPlay fixes: Apple devices that failed to pair now and then connect; mirroring starts over cleanly when the sender sets it up again; music cover art, names and volume no longer stick after playback ends; and damaged or unexpected data no longer ends a session.

## [1.3.1] — released with 1.3.2

- Home fills in sooner after a restart: app names are remembered instead of being read from every app again.
- Moving between apps is lighter: each app's background colour is ready before you reach it.
- The glass behind menus and side sheets appears sooner, and Bluetooth opens faster.
- The phone remote responds at once, also when you pick it up after a long break. Opening Control Center and sending text from it are faster too.
- With a picture wallpaper, Home starts sooner.

## [1.3.0] — released with 1.3.2

- Phone remote redesigned: a cleaner direction pad and volume rocker, labelled buttons, and clear 10-second skips. Settings → Arrange buttons swaps any of the six keys and adds Previous, Next, Subtitles, Menu, Control Center and Power.
- The phone remote can open Control Center over any app.
- Calmer glass, with one set of spacing, corners and type sizes across Home, menus and every side sheet.
- Choose which remote button opens Control Center, and whether to tap or hold it: Launcher settings → Settings trigger.
- AirPlay recovers from sessions that stayed black, silent or stuck.
- Bluetooth shows connecting and failed states correctly.
- Home no longer stays dimmed after closing Hide apps or Button shortcuts.

## [1.2.0] — 2026-11-06

- Mirage now stores its local debugging key under its own name. After updating, approve the debugging prompt on your TV once to keep using the phone remote.

## [1.1.16] — 2026-11-06

- Glass materials across the launcher and side sheets.
- Phone remote simplified to a direction pad.
- AirPlay HLS fixes for playlists, playback state and timeline updates.
- Licence texts and third-party notices bundled in the app.

## [1.1.13] — 2026-10-29

- Fixed an AirPlay connection bug affecting Safari.
- Improved mirroring decoder cleanup.
- Remote Settings button opens Control Center over any app.
- Wi-Fi and Inputs sheets in Control Center.

## [1.1.10] — 2026-10-28

- Smoother All apps, Control Center and Bluetooth panels.
- Separate APKs for 32-bit and 64-bit ARM.

## [1.1.9] — 2026-10-27

- Downloads are more than a third smaller on both ARM builds.
- Hardened AirPlay input handling and pairing.
- The app is now called Mirage, with the application ID `tv.mirage.launcher`.

## [1.1.7] — 2026-10-26

- Per-phone pairing for the phone remote, with rotating codes, limits and revocation.
- Reworked mirroring queues and audio handling.
- Your app order is kept across updates.

## [1.1.6] — 2026-10-24

- Built-in AirPlay receiver, with no separate app needed.
- TV-hosted phone remote.
- New Control Center and Appearance interface.
