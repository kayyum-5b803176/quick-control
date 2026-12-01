# Quick Controls

A tap-only floating control panel for Android, built on `AccessibilityService`.
Four actions: brightness, volume, torch, screen lock. No sliders, no gestures for values.

## Opening the project

1. Android Studio → **Open** → select this folder.
2. The Gradle wrapper JAR is not included (binary file). Android Studio will offer to
   generate the wrapper on first sync, or run `gradle wrapper --gradle-version 8.9` if you
   have a local Gradle. Everything else — `gradle-wrapper.properties`, both build scripts,
   `settings.gradle.kts` — is present.
3. Versions in `build.gradle.kts` (AGP 8.7.3, Kotlin 2.0.21, compileSdk 35) are a
   known-good set. Bump them to whatever your Studio ships with if it complains.

## What you must grant by hand after installing

None of these can be granted silently or from code. The settings screen links to each one
and shows live status.

| What | Where | Needed for |
|---|---|---|
| **Accessibility service** | Settings → Accessibility → Downloaded apps → Quick Controls | Everything. The overlay, the accessibility button, and screen lock all depend on it. |
| **Modify system settings** (`WRITE_SETTINGS`) | Button in the app, or Settings → Apps → Special access | Brightness only. Volume, torch and lock work without it. |
| **Accessibility button assignment** | Settings → Accessibility → Accessibility button/gesture | Button mode. On some OEM skins you must explicitly pick Quick Controls as the button's target. |

Camera permission is **not** required — see below.

## Two deliberate deviations from the spec

**1. `android.permission.CAMERA` is declared but commented out.**
`CameraManager.setTorchMode()` does not require CAMERA. Any app on a device with a flash
unit can call it. Declaring CAMERA would trigger the Play Console camera-permission
declaration flow, put a "Camera" entry on the store listing, and buy the app nothing.
The line is in `AndroidManifest.xml` with an explanation, ready to uncomment if you ever
add real capture. `<uses-feature android:name="android.hardware.camera.flash"
android:required="false" />` is declared so the app still installs on flashless devices,
where the torch button disables itself.

**2. Sidebar snapping is left/right only.**
The handle drags anywhere, but on release snaps to the nearer vertical edge. A vertical
handle docked to the top or bottom edge collides with the status bar and gesture nav on
most devices. If you want four-edge snapping, `OverlayCoordinator.snapToEdge()` is the one
method to change.

## Architecture

```
QuickControlsService          The AccessibilityService. Thin on purpose: button callback,
                              window/IME events, global lock action, prefs listening.
  └─ OverlayCoordinator       Owns every window. Handle + panel lifecycle, positioning,
                              drag/snap, auto-hide, suppression.
       ├─ BrightnessController   Settings.System.SCREEN_BRIGHTNESS, gated on canWrite()
       ├─ VolumeController       Stream auto-detection + adjustStreamVolume
       └─ TorchController        setTorchMode + TorchCallback state tracking
SettingsActivity              Plain single Activity over SharedPreferences.
  └─ AppPickerActivity        Installed-app list for the per-app hide list.
```

The service never touches view code and the overlay never touches system settings
directly, so making the four actions pluggable later means adding an action interface in
`controls/` and a binder in `OverlayCoordinator.bindPanel()`.

## Notes on specific behaviours

- **Overlay windows** use `TYPE_ACCESSIBILITY_OVERLAY` with `FLAG_NOT_FOCUSABLE` and
  `FLAG_NOT_TOUCH_MODAL`, so the app underneath keeps focus and keeps receiving touches.
  `FLAG_WATCH_OUTSIDE_TOUCH` on the panel is what delivers the tap-outside-to-dismiss
  event to `OutsideTouchFrameLayout`.
- **`SYSTEM_ALERT_WINDOW` is not declared.** The bound accessibility service is the
  authority for these windows. Adding the overlay permission would be redundant and reads
  badly in review.
- **IME detection** enumerates `getWindows()` for `TYPE_INPUT_METHOD`. This needs
  `flagRetrieveInteractiveWindows` plus `canRetrieveWindowContent` in
  `accessibility_service_config.xml`; both are set.
- **Debounce** is 200 ms on window/IME transitions, which kills the flicker when switching
  apps quickly or when the keyboard bounces.
- **Package visibility** for the app picker comes from a `<queries>` block, not
  `QUERY_ALL_PACKAGES`. The latter needs a Play Console justification and would be refused
  for this use case.
- **Auto-brightness** is switched to manual before every brightness write, otherwise the
  sensor immediately overrides the value.
- **Brightness maximum** is assumed to be 255. The platform exposes no public API for the
  per-device maximum. On the rare device where it differs the mapping is still monotonic,
  so stepping still works, but the displayed percentage may be slightly off.
- **Auto-hide** applies to the panel in both modes, not just button mode. In sidebar mode
  the panel collapses back to the handle rather than disappearing entirely.
- **Do Not Disturb**: raising `STREAM_RING` while DND is on throws `SecurityException`
  unless the app holds notification-policy access. `VolumeController` catches it and
  reports the unchanged level rather than crashing.

## Known rough edges

- The foreground-package signal comes from `TYPE_WINDOW_STATE_CHANGED`, which also fires
  for system UI surfaces and some dialogs. It is accurate enough for a hide list; if you
  need precision, cross-check against `getWindows()` for the active
  `TYPE_APPLICATION` window.
- Panel position in sidebar mode is computed from the handle's Y with a fixed offset
  rather than by measuring the panel. It is stable but not pixel-perfect on very short
  screens.
- No multi-display handling. The overlay lands on the default display.

## Mode 3 — Float bubble

A small circular bubble at a fixed, calibrated position. Tap passes through to the app
underneath; hold (~400ms) opens the 4-action panel. There is no drag behaviour at all —
the bubble only ever moves on orientation change, to the other calibrated coordinate pair.

### Calibration

Settings → Float bubble position → "Calibrate portrait position" / "Calibrate landscape
position". Each opens a translucent full-screen overlay locked to that orientation; tap
where you want the bubble, then Save. Positions are stored as fractions of screen
width/height (not raw pixels), so they still land correctly across densities and devices.
Uncalibrated orientations fall back to the right edge, vertically centred.

Minor deviation from spec: tapping places a preview and a Save button confirms it, rather
than the first tap committing immediately. One stray tap would otherwise strand the bubble
somewhere unintended with no undo.

### How tap-through works, and its hard limits

`dispatchGesture()` synthesizes a tap at the same screen coordinates the user touched.
Two things about this are worth understanding before changing the code:

- **The bubble window is made `FLAG_NOT_TOUCHABLE` for the duration of the dispatch.**
  Without that, the synthetic tap lands on the bubble's own overlay window again — it is
  topmost at those coordinates — and re-enters tap-through forever. A timeout restores
  touchability if the gesture callback never arrives, so a dropped callback can't leave
  the bubble permanently dead.
- **Tap-through silently does nothing over `FLAG_SECURE` windows** (password fields,
  banking and DRM screens). The OS refuses synthetic input there by design. This is a
  security boundary, not a bug, and should not be "fixed".

`android:canPerformGestures="true"` is now required in `accessibility_service_config.xml`;
`dispatchGesture` fails silently without it.

### The unavoidable tap delay

Every genuine tap-through is delayed by the hold threshold (400ms), because the system
cannot classify a touch as a tap until the hold window has passed without a release. This
is inherent to tap-vs-hold on the same target, not a tuning problem. Lower
`HOLD_THRESHOLD_MS` in `OverlayCoordinator` for snappier taps at the cost of harder holds.

### Play Store review

Float mode is a heavier review flag than Button or Edge mode, because synthetic gesture
dispatch is a sensitive capability frequently associated with automation and click-fraud
apps. The service description in `strings.xml` has been rewritten to state plainly that
the app only ever replays a tap the user physically made, at the point they made it, and
never automates anything. Keep that disclosure accurate if you extend this mode — if you
ever dispatch a gesture the user did not directly initiate, that description becomes false.
