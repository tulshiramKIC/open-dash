# Android Auto mode

OpenDash has two streaming modes, picked when the app opens (or in Settings → Streaming mode):

| Mode | What the dash shows | Code |
|---|---|---|
| OpenDash map (legacy) | OpenDash's own MapLibre / Google-picture map and route | `dash/video/`, `DashViewModel` frame loop (unchanged) |
| Android Auto | The phone's Android Auto (Google Maps, Waze, music, calls), fitted to the round dash | `aa/` |

Both modes share only the dash link itself (Wi-Fi, auth, heartbeats, RTP). The Android Auto mode
hands its encoded H.264 to the same NAL processor → RTP packetizer the legacy encoder uses.

## Files

| File | Role |
|---|---|
| `aa/AaSettings.kt` | Mode choice (`StreamMode`), "ask on launch", Android Auto options (`AaOptions`) |
| `aa/AaLayout.kt` | Dome geometry: margins, content insets, crop, touch mapping (pure Kotlin, unit-tested) |
| `aa/AaSession.kt` | Head unit protocol session against `127.0.0.1:5277`; sends VideoConfig field 11 |
| `aa/AaTransport.kt`, `aa/Pb.kt` | Android Auto framing + TLS, minimal protobuf |
| `aa/AaVideoPipeline.kt` | Decode 800x480 → GL composite (crop + overlay) → encode 526x300 |
| `aa/AaController.kt` | Connect/retry loop, joystick → dock / keys / zoom, status strip and dock drawing |
| `aa/AaHeadUnitServer.kt` | Is the head unit server listening; open Android Auto's settings to start it |
| `ui/ModeChooserScreen` (`ui/screens/ModeChooserScreen.kt`) | Launch screen: OpenDash map or Android Auto |
| `ui/ModeSwitchTransition.kt` | Launch animation played when the mode changes |
| `ui/androidauto/` | The Android Auto mode's own app: `AndroidAutoApp` (bottom bar), `AaHomeScreen`, `AaDashScreen`, `AaSettingsScreen`, `AaUi` (its Material 3 kit) |

Android Auto mode is a separate app shell: its own Home (OpenDash's bike hero card, full
screen), Dash view (the exact frame sent to the dash) and Settings. It doesn't show Navigate,
Trails, Expenses or Garage, and it doesn't run GPS, ride recording, or OpenDash's now-playing
and call cards; from OpenDash it uses only the dash link (`DashViewModel`: Wi-Fi, pairing,
auth, RTP) and the hero card.

Hooks in existing files are small and marked: `MainActivity` (launch chooser + mode host),
`SettingsScreen` (Streaming mode card), `HomeScreen` (`HeroCard` reusable), `DashViewModel`
(`startStreamContent` branch, joystick routing, teardown, no GPS/recording in Android Auto
mode), `DashSession.idleGlyph`.

The head unit server can't be started by another app (REau does the same): OpenDash checks
port 5277 and opens Android Auto's settings (`DefaultSettingsActivity`, falling back to its
app-info page) so the rider taps ⋮ → Start head unit server.

## Reaching Android Auto

Two ways, chosen in Settings → Connection (Automatic by default):

- **Self mode** (`aa/AaSelfMode.kt`): OpenDash listens on 127.0.0.1:5288 and asks Android Auto to
  project there (its WirelessStartupActivity, the WirelessStartupReceiver broadcast, then the
  START_WIRELESS_PROJECTION broadcast). Android Auto calls in; no developer mode or head unit
  server needed. The technique is the one headunit-revived, open-rider-cfmoto and REau use;
  OpenDash's code is its own (those projects are AGPL).
- **Head unit server**: OpenDash dials 127.0.0.1:5277 (Android Auto's developer head unit server).
  Version request 1.2, sent once (a repeat can wedge the server). If the server accepts but never
  answers, Android has usually frozen Android Auto (battery restricted): Automatic switches to self
  mode; otherwise OpenDash opens Android Auto's screen to wake it.

Automatic remembers the method and setup level that last produced video. The Dash view's
Connection log shows each step (Copy log / Retry now).

## How the round fit works (Full dome layout)

1. The head unit asks for 800x480 with 12 px margins top and bottom, so Android Auto lays out
   800x456: exactly the dash frame's 526:300 shape. The margins are cropped and the rest is scaled
   to 526x300 with no distortion.
2. VideoConfig field 11 (UiConfig) carries `margins` (1), `content_insets` (2),
   `stable_content_insets` (3) and `ui_theme` (4); insets are top/bottom/left/right. The map draws
   across the whole frame; Android Auto keeps its cards and buttons inside the content insets.
3. The content insets are computed from the dash's visible circle (centre 263,257, radius 259 in
   the 526x300 frame, 6 px border): the largest rectangle inside the dome from a chosen top edge.
   Default (Wide, dock shown): safe area x 60–466, y 104–258 on the dash.
4. "Square" makes the safe area narrower and taller, to try for a bottom rail. Android Auto picks
   a horizontal (bottom) rail when the layout is narrower than about 450 dp; the Density choice
   "NNN rail" sets the DPI that crosses it (bigger cards, bottom rail).

Classic layout is WayFindR Dash Bridge's measured setup (DPI 110, margins 240x180, crop beside
the side bar, blurred fill) and sends no field 11.

## Joystick in Android Auto mode

| Gesture | Dock closed | Dock open |
|---|---|---|
| Up / Down | Zoom in / out (taps Maps' buttons if set, else rotary wheel) | Close dock |
| Left / Right | Open dock | Move selection |
| Press | Open dock | Send the item's key (Maps, Music, Play/pause, Phone, Voice) |

Calls keep their existing modal handling (up = answer, down = reject). With "Keep joystick
alive" on, the idle route card shows a "continue" arrow, because the dash only sends map-mode
joystick codes while its turn circle shows a symbol.

## Not verified yet (needs the bike / the beta)

- Whether Android Auto stable honours content insets for its side rail; the beta (Cielo,
  Android Auto 18.3+) draws a floating dock and edge-to-edge map.
- `session_configuration` bits (clock 1, signal 2, battery 4) hiding Android Auto's status icons.
- Rotary zoom in Maps; set button spots with "Save Android Auto frame" if it does nothing.
- Dash decoder limits: defaults are WayFindR's proven 4 fps / 200 kbps.

Test the layout on a PC first with Google's Desktop Head Unit (`margins = 12,12,0,0`,
`contentinsets = 159,64,92,92`, `cropmargins = true`, `dpi = 110`) and the dome outline.
