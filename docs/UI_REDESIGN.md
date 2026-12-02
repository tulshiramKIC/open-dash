# UI redesign: handoff

Restyling OpenDash after a free, unofficial EV companion app concept (Dribbble style):
light grey background, white cards, near-black cards and pill buttons, one lime accent,
big cut-out vehicle photo, large numbers, floating black pill dock with round buttons.
Copy the **style** only. No Tesla assets, logos or names.

## Rules (from the owner)

- Never use long dashes (em/en dash) anywhere in UI copy. Empty values get real copy
  ("Not logged yet") or the tile is hidden.
- No generic "AI look": icons are Phosphor Light, font is Instrument Sans.
- **Dash view: do not change the round dash circle design.** Font change only. The rest of
  that page can change.
- Lime is only ever a fill with ink text on it. Never lime text on a light surface.
- Sunlight: a lime fill must sit on an ink surface (dock, live bar, dark card) or have an
  ink edge next to it. Lime alone on light grey washes out (about 1.1:1). Decided
  2026-12-01: keep lime; judge outdoors on the phone.
- Reference shots (Dribbble, Tesla-branded) stay local in `.ui-captures/reference/`,
  never committed.
- Skip stock illustration bits from the reference (3D shield, floating avatars).
- No onboarding: no welcome/splash/marketing screens (skip the reference's "Go for a
  ride" and "Manage all features" shots). The app opens straight on Home; permissions
  are asked in context when a feature needs them.
- Work one screen at a time; screenshot each over WiFi ADB after installing.

## Step 1: foundation (done, compiles; commit 8f6e18b)

| File | Change |
|---|---|
| `ui/theme/Color.kt` | Tokens `Lime`, `Ink`, `InkCard`, `InkCardHi`, `OnInk`, `OnInkMuted`, urgency `UrgOk/UrgSoon/UrgDue`. Legacy names (`Gold`, `GoldTint`, `Surf1`...) kept and remapped. |
| `ui/theme/Theme.kt` | New light/dark schemes. Light: primary = Ink (black buttons), primaryContainer = Lime. Dark: primary = Lime. New `ThemeMode.TIME` (dark 19:00 to 06:00), `ThemeMode.short` label, `LocalIsDark`. |
| `ui/theme/Type.kt` | Instrument Sans (bundled, `res/font/instrument_sans_*.ttf`). `GeistFamily`/`GeistMonoFamily` now alias `AppFont`. `StatStyle` for big numbers, tabular figures. |
| `ui/OpenDashIcons.kt` | All icons regenerated from Phosphor Light SVG paths (same property names) plus new ones: Engine, Tire, Steering, Stop, Record, Pause, Play, Phone, PhoneX, Timer, Receipt, Rupee, Wallet, ShieldCheck, CheckCircle, Warning, FileText, Broadcast, CalCheck, CaretDoubleRight, Mountains. |
| `ui/navigation/AppNavigation.kt` | Dock: ink pill, 50dp round buttons, active = lime circle; stronger bottom fade. |
| `ui/screens/SettingsScreen.kt` | Theme chips use `m.short` (exhaustive `when` removed). |
| `NOTICE`, `docs/licenses/`, `.gitignore` | Phosphor (MIT) and Instrument Sans (OFL) credits; ignore `.ui-captures/`. |

First task: `./gradlew :app:assembleDebug`, fix any compile errors, install, screenshot.
Some screens still import Material icons directly (about 9 places); migrate them as each
screen is reworked.

## Next steps (in order)

1. **Home**: bike cut-out bleeding off the right edge with an outlined model-name
   watermark (from the user's garage data, not a baked-in trademark); big number = km to
   next due item (chain lube or service) with a lime progress bar; quick actions
   (Navigate, Record, Log fuel, Lube chain); black live bar ("Navigating to X", "Recording
   trail") with a lime Stop action.
2. **Route preview**: map on top; sheet with "Leave now", start to destination timeline
   (lime to orange line), stats row (time, km, stops), Cancel + **swipe to Send to Dash**.
   Show the resolved place name, ETA and road distance; a failed route must look like a
   warning with Retry, not green "Offline mode".
3. **Garage / Bike health**: side-view bike with callouts on oil, chain, brakes, tyres,
   air filter, coloured by urgency; documents (PUC, insurance, service) as status chips;
   add a chain lube tracker; fix icons; sort parts by due. **Move Expenses inside Garage**
   and cut the dock to 5 tabs (Home, Navigate, Trails, Garage, Settings).
4. **Expenses**: big month total, two tiles (fuel this month, cost per km), monthly
   chart by category, more categories (service, insurance, PUC, gear, tolls, parking).
5. **Settings**: profile-style header, dark vehicle card, pill rows, switches instead of
   ambiguous "Enable" pills, honest wording for call answering.
6. **Dash view page**: keep the circle; restyle the rest (stats row, voice as one
   segmented control, status pill instead of red Connect, back button).
7. **Navigate, Trails, Offline maps, Record trail, Help**: dark map style, map under the
   status bar, bottom sheet with quick chips, record = red, swipe to stop, pause,
   GPS/battery checks, "download along route" for offline maps.

## Also from the screen-by-screen review (fold into the steps above)

- **Help**: the line "Active navigation keeps its existing projection behavior" contradicts
  the off-screen render goal. Verify in code; fix the behaviour or delete the line. Use
  numbered steps, a joystick diagram, line height about 1.4x.
- **Dash view**: gear "N" and fuel bars may be placeholders. Hide them unless the dash
  protocol really supplies them. Next turn (arrow + distance) is the main element of the
  band, destination is secondary; dark band, not olive.
- **Record trail**: one tap to start, name it on stop, readable default name
  ("Ride · 1 Dec, 3:17 PM"). Stop = long press with a stop icon (not X), plus Pause. Big
  stats: distance (1 decimal), time, speed, elevation gain. Locate/layers buttons before
  start.
- **Screen-off test**: lock the phone mid-recording; distance must keep growing (OnePlus /
  Oppo kill background apps aggressively).
- **Offline maps**: estimated size and free storage before download, name prompt,
  progress with cancel, dim outside the frame, taller map, list rows with thumbnail, size,
  date, Update/Delete.
- **Trails**: Record Trail is the primary button, Import GPX secondary; "save a past ride
  as a trail"; trail cards with a route thumbnail, distance, elevation.
- **Expenses**: vehicle switcher; fuel stats (avg km/l, last fill-up, cost per km);
  period as a segmented control; big number follows the period.
- **Route preview**: resolved place name, map fitted to both ends, Car/Bike as a labelled
  segmented control, voice button shows its current mode, alternatives as cards.
- **Dock**: label under the active tab at least.
- **Garage**: right icons per part (oil filter is not a fuel pump; brakes and tyres need
  their own); real Himalayan 450 intervals per part; shorter row copy
  ("9,675 km left · 12 mo"); fix "Odometer · tap to u..." truncation.
- **CLAUDE.md**: document the dash wallpaper feature (up to 5 images/GIF/MP4 at 8 fps).
- Test device on ADB is a OnePlus CPH2729, not the Nothing Phone 3.

## Progress

- 2026-12-01: step 1 foundation compiles and runs (`assembleDebug` clean), installed and
  screenshotted. Dark theme confirmed via `ThemeMode.TIME`; light theme not yet seen.

## Separate bug

Route preview falls back to a straight line ("Offline mode, ~272 km direct") even with
data. Check `dash/nav/Router.kt`, API keys, and logcat.

## Images still needed from the owner

Himalayan 450 side profile cut-out (transparent PNG, 2000px+) and a 3/4 front view, a
straight-on Tripper Dash photo (screen off), a top-down joystick photo, 1 to 3 landscape
riding shots. Cut-outs for the other default bikes at the same angle.

## Owner's Himalayan colour

Not yet answered.
