# JoyCon Mouse

Android app that turns a **Joy-Con 2's optical mouse sensor** into a system-wide cursor.
No root, no Shizuku, no dependencies. Plain Kotlin and framework APIs.

> Not yet tested on real hardware. It was written from community protocol notes, so expect to tweak things.

## Features

- Cursor drawn over every app, moved by sliding the Joy-Con on its rail on a flat surface (lift it to reposition)
- Live touch: pressing a click button puts a finger down at once, moving drags, releasing lifts
- Button mapping: every Joy-Con button can click, double click, long press, go Back/Home/Recents, open Notifications or Quick settings, take a screenshot, scroll, slow the cursor (precision mode), toggle the cursor or switch cursor theme
- 17 cursor themes plus a size slider, and a cursor that changes shape with state (pressed, dragging, precision, lifted)
- 6 app themes, cursor on/off switch, sensitivity slider

See [CHANGELOG.md](CHANGELOG.md) for what changed in each version.

## Default controls

| Input | Action |
|---|---|
| Slide Joy-Con on a flat surface | Move cursor |
| R / L | Click. Hold = long-press, hold and move = drag |
| ZR / ZL | Back |
| Home | Home |
| C | Cursor on/off |
| Stick | Scroll |

Change any of these under **Button mapping** in the app.

## Use

1. Install the APK from the Releases page and open the app, then **Grant Bluetooth permission**.
2. **Enable the accessibility service** (Settings, Accessibility, JoyCon Mouse). On Android 13+ you may first need App info, the three-dot menu, *Allow restricted settings*.
3. Hold the small **SYNC** button on the Joy-Con until its LEDs sweep, then tap **Scan**.
4. Stand the Joy-Con on its rail and slide it.

You need to press SYNC every time you connect: a Joy-Con only auto-reconnects to the host it was bonded to, and Android can't impersonate that host.

## Building and releasing

Releases are built by GitHub Actions, only when you start them by hand (Actions tab, Run workflow):

- **Build and Release APK** builds the app from this repo and publishes a pre-release with the APK. Leave the version empty to bump the patch number of the latest release. Release notes come from the matching `## <version>` section of `CHANGELOG.md`, so add that section before running it.
- **Backfill early pre-releases** creates the history entries 0.1.0 to 0.1.4 (pre-release, no APK). Run it once, before the first build.

Builds are debug-signed with a fresh key each time, so uninstall the old version before installing a new one.

Locally: open the folder in Android Studio, or use JDK 17, the Android SDK and Gradle 8.9 with `gradle assembleDebug`.

## How it works

- `JoyConBle` scans for Nintendo advertisements (company ID `0x0553`, product ID `0x2066` R / `0x2067` L, SYNC mode), connects over BLE, enables notifications and sends the init commands. Mouse X/Y are int16 running counters in the 63-byte report; movement is the wrapped difference between reports, and a large distance value means the Joy-Con is lifted.
- `CursorService` is an **AccessibilityService**: it draws the cursor in a touch-transparent overlay and injects touches with `dispatchGesture`. A held finger is a chain of short continued strokes.
- `Mapping` holds the button bits and the list of actions, `Themes` the cursor and app themes.

## Known limits

- Right-click does not exist for accessibility gestures, so there is no right-click action.
- One Joy-Con at a time.
- Report offsets disagree between community sources (`0x0E` vs `0x10` for mouse X). This uses `0x10`, measured on hardware by `JoeGeC/joycon2android`.
- Stick scroll sends short swipes and pauses while a click button is held.

## Credits

Protocol knowledge from the community: `ndeadly/switch2_controller_research`, `JoeGeC/joycon2android`, `seitanmen/Joycon2forMac`. No Nintendo code. If you want something that already works, `joycon2android` ships a Joy-Con mouse mode (needs Shizuku).
