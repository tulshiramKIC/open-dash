# RE app protocol findings (v10.1.27)

Static decompile (jadx) of `com.royalenfield.reprime` **10.1.27(06)**, pulled from my phone
on 2026-12-04. The decompile lives outside the repo at `../re-app-analysis/src/sources`.
Everything below was **read in the code**. Nothing here was captured on the bike. "Inferred"
marks guesses.

## Where things live

| Role | Class |
|---|---|
| UDP control socket (port 2000) | `bluconnect/i0d` |
| Receive loop: routes `0B xx` to the firmware code, everything else as hex to the parser | `bluconnect/xfm.k()` / `run()` |
| Incoming parser ("UdpReceiverPayloadExtract") | `bluconnect/yfm` |
| Packet constants (settings, acks, joystick) | `bluconnect/g0d` |
| Firmware version / FOTA | `bluconnect/f47`, `p18` |
| AES for `0F xx` | `bluconnect/uyg`: `AES/CBC/PKCS7Padding`, IV = first 16 bytes (same as ours) |

## 1. What the dash sends

**There is no live ride telemetry** (speed, fuel, odometer, RPM) in the RE app's parser. The
dash sends three kinds of data:

### `0F xx`: bike identity (encrypted, sent after auth) — `yfm.o0`

| TLV | Field (RE app setter) |
|---|---|
| 0F 01 | Chassis number / VIN (`setChassisNo`) |
| 0F 02 | Serial number |
| 0F 03 | (decrypted, not stored) |
| 0F 04 | Status flag `AA`/`55` → listeners `f2(false/true)` |
| 0F 05 | BSSID |
| 0F 06 | Manufacturing date |
| 0F 07 | Hardware version |
| 0F 08 | Part number (+ variant) |
| 0F 09 | Region |
| **0F 0A** | **Firmware ("FOTA") version**: UTF-8 text, drop the first 4 characters, split into pairs, join with `.` |
| 0F 0B | Variant (trailing `00` stripped) |

The RE app only parses these once a packet contains all of `0F01…0F0A` (`yfm.B`).

### `03 xx`: the dash's current settings — `yfm.m0` and friends
The RE app compares each one with the phone's settings and resends its own if they differ.

| TLV | Setting | Values |
|---|---|---|
| 03 03 | Temperature unit | `55` °C · `AA` °F |
| 03 04 | Speed / distance unit | `55` km · `AA` miles |
| 03 05 | Theme | `55` Auto · `AA` Dark |
| 03 06 | Fuel economy unit | `10` km/L · `20` L/100 km · `30` mpg UK · `40` mpg US |
| 03 08 | Clock format | `55` / `AA` (12 h / 24 h; which is which isn't confirmed) |
| 03 09 | Language | `01` EN · `02` IT · `03` PT · `04` ES · `05` DE · `06` FR |
| 03 0A / 03 0B | Notification / POI category masks (`AA…` / `55…`) | inferred |

### `0B 02`: software-version reply (only when asked) — `f47`
- **Request:** `001D000200000000020100054B314720000A020008AA55000000000000`, i.e. TLV `0A 02`
  with value `AA55 000000000000`.
- **Reply:** `0B 02`, value[0] = `AA` for OK (`55` = refused/pending). Then 8-byte partition
  entries start at value[2]. Each entry has ASCII digits at offsets 3,4 (major) and 6,7 (minor).
  **Entry #1 is the app firmware** (`f47.u0`, bytes 25,26 / 28,29 of the packet).

## 2. Settings the app can write
The same `03 xx` TLVs with the values above, sent phone → dash. Each has a matching
`051B/054C 0001 xx` pair and a `0680 0001 xx` packet in `g0d` (inferred: confirmations).

## 3. Joystick (`09 00 0001 xx`) — `yfm.c0/d0/D/E/F/u`, actions in `REForeGroundService`

| Code | RE app action |
|---|---|
| 05 | Play / pause |
| 06 | Volume up |
| 07 | Volume down |
| 09 | Skip track (inferred: next) |
| 0A | Skip track (inferred: previous) |
| 22 | Nav / compass (`c.P(true)`) |

OpenDash's aliases already match these (`DashViewModel.decodeDir`).

## 4. Firmware-dependent behaviour
- `InfotainmentActivity.P3`: firmware **older than 1.53** takes a different reconnect path
  during FOTA ("reconnect automatically"). Nothing else branches on version.
- `NavigationRootFragmentViewModel.t3`: plain version compare for "update available".
- **No protocol differences by firmware** were found in this app version. Same packets for all.

## 5. Used by OpenDash now
- `0F 0A` → firmware version shown in Settings (no request needed).
- `0A 02` request / `0B 02` reply as a second source.

## Needs an on-bike check
- The exact `0F 0A` plaintext (does `drop(4)` really give `11.63`?).
- Which `03 08` value is 12 h vs 24 h.
- `09`/`0A` next vs previous.
