# Changelog

The release workflow takes its notes from the section whose heading matches the
version being built (for example `## 0.1.5`). Add a new section at the top
before each release.

## 0.1.5

### Fixes
- Clicks now land exactly under the cursor. The cursor overlay was drawn lower than the real touch point because of the status bar and camera cutout.
- Clicks are instant. Pressing a click button puts a finger down immediately, moving drags live, and releasing lifts it. Before, nothing happened until you let go. Holding now gives a natural long-press.

### Changes
- The project source now lives in this repository and the release workflow builds it directly.

## 0.1.4

### New
- Button mapping: every Joy-Con button can be set to click/drag, double click, long press, Back, Home, Recent apps, Notifications, Quick settings, Screenshot, scroll up/down, precision mode, cursor on/off or next cursor theme. "Reset mapping to defaults" restores the old behavior.
- Precision mode: hold a button to move the cursor slowly.
- Eight new cursor themes (Pointer, Square, Diamond, Star, Heart, Target, Text beam, Laser), 17 in total.
- The cursor changes shape as you use it: it squeezes while pressed, turns into a dot while dragging, becomes a crosshair in precision mode, fades when the Joy-Con is lifted, and ripples on click. This can be switched off.
- Releases are built by GitHub Actions with automatic version numbers and release notes.

## 0.1.3

### New
- KDE Circle cursor theme: a minimal translucent circle in KDE Breeze blue, like the pointer you see when using a phone as a touchpad.

## 0.1.2

### New
- Cursor themes: Classic, Dark, Neon, Fire, Lime, Dot, Ring and Crosshair, with a live preview and a size slider.
- App themes: Light, Dark, AMOLED, Neon Red, Neon Blue and Forest.
- Theme choices are saved.

## 0.1.1

### New
- Cursor on/off switch in the app, so the cursor can be turned off without the Joy-Con.
- The setting is saved across restarts and stays in sync with the Joy-Con's C button.

## 0.1.0

### New
- Connects to a Joy-Con 2 over Bluetooth LE (hold SYNC, tap Scan) and turns its optical mouse sensor into a cursor drawn over every app.
- Tap, long-press and drag/swipe at the cursor (fired when the button is released). The stick scrolls.
- ZR/ZL go Back, Home goes Home, C turns the cursor on and off. Lifting the Joy-Con off the surface pauses movement.
- Sensitivity slider and a step-by-step setup screen (Bluetooth permission, accessibility service, scan).
- Works without root or Shizuku, as an accessibility service.
