# Vehicle-state test fixtures

Byte-identical copies of MAVLink 2 HEARTBEAT frames from `core/mavlink/src/test/resources/`, where
their provenance (ArduCopter V4.7.2-beta1 SITL, 2026-10-08), raw bytes and reference decoding
(pymavlink 2.4.50) are documented. Never edit them here: regenerate them there
(`py tools/fixtures/derive_fixtures.py`) and copy them again.

| File | Origin | Sender | Expected (pymavlink + ArduCopter `FLTMODE1` docs) |
|---|---|---|---|
| `heartbeat/disarmed-stabilize.bin` | real | system 1, component 1, quadrotor, ArduPilot | Stabilize, disarmed |
| `heartbeat/disarmed-guided.bin` | real | same | Guided, disarmed |
| `heartbeat/disarmed-loiter.bin` | real | same | Loiter, disarmed |
| `heartbeat/armed-guided.bin` | real | same | Guided, armed |
| `derived/heartbeat-sysid-2.bin` | `disarmed-loiter.bin` re-packed by pymavlink with system ID 2 | system 2, component 1 | Loiter, disarmed |
| `derived/heartbeat-gimbal-component.bin` | `disarmed-stabilize.bin` re-packed by pymavlink from component 154 (`MAV_COMP_ID_GIMBAL`) | system 1, component 154 | not the vehicle |
| `derived/heartbeat-sysid-2-armed.bin` | `armed-guided.bin` re-packed by pymavlink with system ID 2 (#89) | system 2, component 1 | Guided, armed |
| `derived/heartbeat-gimbal-component-armed.bin` | `armed-guided.bin` re-packed by pymavlink from component 154 (#89) | system 1, component 154 | not the vehicle, though its flags say armed |
| `gcs/heartbeat-mission-planner.bin` | real (Mission Planner) | system 255, component 190, `MAV_TYPE_GCS` | not a vehicle |

## Telemetry (#39)

Byte-identical copies of the telemetry fixtures in `core/mavlink/src/test/resources/` (#37, #38), where the
provenance of each one is documented. Decoded again with pymavlink 2.4.50 before copying them; the raw values
below are what it gives, and the mapper tests convert them by hand. The battery bit is
`MAV_SYS_STATUS_SENSOR_BATTERY` (`0x2000000`) in `onboard_control_sensors_enabled` and `_health`.

| File | Origin | Raw values (pymavlink) | Used for |
|---|---|---|---|
| `telemetry/global-position-int.bin` | real | lat -353633514, lon 1491652411, alt 587130, relative_alt -13, vx 1, vy -1, vz 0, hdg 35935 | degE7, mm, cm/s and cdeg converted |
| `derived/global-position-int-edges.bin` | derived | alt -12345, relative_alt -500, vx -300, vy 1234, vz -150, hdg 65535 | negative values; heading unknown |
| `telemetry/attitude.bin` | real | roll -0.0010504957, pitch -0.0012832552, yaw -0.011366294 (rad) | radians to degrees |
| `derived/attitude-edges.bin` | derived | roll 0.5, pitch -0.25, yaw -3.1415927 | yaw near -180° |
| `telemetry/vfr-hud.bin` | real | airspeed 0.023872377, groundspeed 0.023871899, throttle 0 (truncated), climb -0.00015098024 | air data |
| `derived/vfr-hud-edges.bin` | derived | throttle 65, climb -2.5 | throttle and a descent |
| `telemetry/sys-status.bin` | real | voltage_battery 12600, current_battery 0, battery_remaining 100; battery bit enabled and healthy | battery converted |
| `derived/sys-status-edges.bin` | derived | voltage_battery 11100, current_battery 1550, battery_remaining 42; battery bit enabled, not healthy | every reading converted, flagged unhealthy |
| `derived/sys-status-unknown-battery.bin` | derived | voltage_battery 65535, current_battery -1, battery_remaining -1; battery bit enabled, not healthy | every battery reading unknown |
| `derived/sys-status-battery-remaining-min.bin` | derived | battery_remaining -128 | a remaining energy outside 0–100 |
| `truncated/sys_status.bin` | real (boot) | voltage_battery 0, current_battery -1, battery_remaining -1; battery bit enabled, not healthy | a monitor with no reading yet: no voltage, not 0 V |
| `derived/sys-status-battery-zero-volts.bin` | derived (#41) | voltage_battery 0; battery bit enabled and healthy | a healthy monitor reading 0 V |
| `derived/sys-status-no-battery-monitor.bin` | derived (#41) | battery bit not enabled, voltage_battery 0, current_battery -1, battery_remaining -1 | no battery monitor |
| `derived/sys-status-battery-unhealthy.bin` | derived (#41) | battery bit enabled, not healthy; the rest as `telemetry/sys-status.bin` | unhealthy monitor or battery failsafe: the voltage kept |
| `telemetry/gps-raw-int.bin` | real | fix_type 6, eph 121, epv 200, vel 0, cog 0, satellites_visible 10, h_acc 300, v_acc 300, yaw 0 | GPS converted; yaw not provided |
| `derived/gps-raw-int-edges.bin` | derived | fix_type 3, eph 150, epv 250, vel 1234, cog 35999, satellites_visible 12, h_acc 2309737967, v_acc 400, yaw 36000 | uint32 accuracy; yaw north |
| `derived/gps-raw-int-unknown.bin` | derived | fix_type 0, eph, epv, vel, cog 65535, satellites_visible 255, extensions 0 | every GPS reading unknown |

## Out-of-range telemetry (#49)

Byte-identical copies of the out-of-range fixtures in `core/mavlink/src/test/resources/`, where the ranges are
cited and the bytes listed; every field not named below is the real frame's.

| File | Raw values (pymavlink) | Used for |
|---|---|---|
| `derived/global-position-int-hdg-36000.bin` | hdg 36000 | heading past 359.99°: no heading |
| `derived/global-position-int-lat-past-90.bin` | lat 900000001 | latitude past 90°: the frame is dropped |
| `derived/global-position-int-lon-past-180.bin` | lon -1800000001 | longitude past -180°: the frame is dropped |
| `derived/global-position-int-lon-past-180-east.bin` | lon 1800000001 | longitude past 180°: the frame is dropped |
| `derived/global-position-int-lat-int32-min.bin` | lat -2147483648 | INT32_MIN, whose absolute value overflows: the frame is dropped |
| `derived/global-position-int-ends.bin` | lat 900000000, lon -1800000000, hdg 35999 | the ends of every range kept |
| `derived/global-position-int-ends-south-east.bin` | lat -900000000, lon 1800000000 | the other ends kept |
| `derived/gps-raw-int-out-of-range.bin` | cog 40000, yaw 36001 | no course, no GPS yaw |
| `derived/vfr-hud-out-of-range.bin` | airspeed NaN, climb +infinity, throttle 101 | no airspeed, climb rate or throttle; groundspeed kept |
| `derived/vfr-hud-throttle-100.bin` | throttle 100 | the end of the throttle range kept |
| `derived/attitude-out-of-range.bin` | roll NaN, pitch -infinity, yaw 0.5 | no roll or pitch; yaw kept |
| `derived/attitude-past-pi.bin` | roll 3.1415927 (float32 pi), pitch -0.25, yaw 3.1416 | roll at pi kept, yaw past pi dropped |
| `derived/session-stream.bin` | the whole SITL session (see the README in `:core:mavlink`) | no real value dropped: 130 positions and headings, 260 of each ATTITUDE and VFR_HUD value, 325 GPS courses, 0 GPS yaws |

## Home (#69)

Byte-identical copies of the HOME_POSITION fixtures in `core/mavlink/src/test/resources/` (#66, #69); every field
not named below is the real frame's: latitude -353633514, longitude 1491652411, altitude 587130, `q` NaN.

| File | Raw values (pymavlink) | Used for |
|---|---|---|
| `telemetry/home-position.bin` | the real frame | degE7 and mm converted; `q`, `x/y/z` and approach ignored |
| `derived/home-position-moved.bin` | latitude -353624514, longitude 1491663411, altitude 590130 | home set again elsewhere |
| `derived/home-position-lat-past-90.bin` | latitude 900000001 | a home past 90°: the frame is dropped |
| `derived/home-position-lat-int32-min.bin` | latitude -2147483648 | INT32_MIN, whose absolute value overflows: the frame is dropped |
| `derived/home-position-null-island.bin` | latitude 0, longitude 0 | never a home: the frame is dropped |

## Recording (#70)

Byte-identical copies of the frames in `core/mavlink/src/test/resources/` (#37, #70), where their provenance is
documented.

| File | Origin | Used for |
|---|---|---|
| `unknown/scaled-pressure.bin` | real | an unknown message ID, written as received |
| `derived/heartbeat-signed.bin` | `heartbeat/disarmed-stabilize.bin` signed by pymavlink | written unsigned: the real frame |
| `derived/scaled-pressure-signed.bin` | `unknown/scaled-pressure.bin` signed by pymavlink | a signed unknown ID, left out and counted |
| `derived/setup-signing.bin` | SETUP_SIGNING built by pymavlink with the test key | left out and counted |

## Replay (#71)

Byte-identical copy of the QGroundControl log in `core/mavlink/src/test/resources/tlog/` (#68), where its provenance
is documented; decoded with pymavlink 2.4.50.

| File | Origin | Used for |
|---|---|---|
| `replay/qgroundcontrol.tlog` | real, QGroundControl with SITL ArduCopter 4.7.2: vehicle 1/1 (10 HEARTBEATs, 30 GLOBAL_POSITION_INTs) and QGroundControl's own 255/190 frames (10 HEARTBEATs, 3 COMMAND_LONGs, 1 TIMESYNC) | an external log replayed: only vehicle 1 is heard, the ground station's frames are ignored (REQ-020) |

## STATUSTEXT and the pre-arm bit (#100)

Real frames of ArduCopter 4.7.3 SITL (AUTOPILOT_VERSION, git `bf693f31`, Mission Planner's simulator, 2026-11-10),
cut from the relay's `.down.tlog` (what the app received) and a pymavlink session on TCP 5763; decoded with pymavlink
2.4.50. The pre-arm bit is `MAV_SYS_STATUS_PREARM_CHECK` (`0x10000000`).

| File | Origin | Raw values (pymavlink) | Used for |
|---|---|---|---|
| `statustext/prearm-gps-bad-fix.bin` | real, `SIM_GPS1_ENABLE` 0 in LOITER | severity 2, id 0, chunk_seq 0, `PreArm: GPS 1: Bad fix`, LEN 23 | a real pre-arm reason, whole |
| `statustext/prearm-serial-rcin.bin` | real, `SERIAL5_PROTOCOL` and `SERIAL6_PROTOCOL` 23 (RCIN) | severity 2, id 0, chunk_seq 0, `PreArm: Multiple SERIAL ports configured for RC in`, LEN 51 | a pre-arm text over 50 bytes cut by ArduPilot, never chunked |
| `statustext/sys-status-prearm-unhealthy.bin` | real, same session as the SERIAL text | present `0x5371fc2f`, enabled `0x52619c2f`, health `0x47719c2f` | pre-arm bit enabled, not healthy |
| `statustext/sys-status-prearm-healthy.bin` | real, STABILIZE with `SIM_GPS1_ENABLE` 0 | present `0x5371fc2f`, enabled `0x52619c2f`, health `0x57719c2f` | pre-arm bit enabled and healthy |
| `statustext/sys-status-arming-checks-skipped.bin` | real (#102, git `d9c5097c`), `ARMING_SKIPCHK` -1 in LOITER, MAVLink 2, LEN 31 | present `0x5371fc2f`, enabled `0x4261fc2f`, health `0x4771fc2f` | pre-arm bit present, not enabled, not healthy |

## Battery parameters (#101)

Byte-identical copy of `core/mavlink/src/test/resources/derived/param-value-batt-low-volt.bin` (#97), built by pymavlink
2.4.50 in `tools/fixtures/derive_fixtures.py`; decoded again with it before copying.

| File | Origin | Raw values (pymavlink) | Used for |
|---|---|---|---|
| `derived/param-value-batt-low-volt.bin` | real `MOT_THST_HOVER` re-packed as `BATT_LOW_VOLT` | system 1, component 1, `BATT_LOW_VOLT` 10.5, type 9 (REAL32), count 1370, index 65535, LEN 25 | a battery parameter through the link into the store |

Real PARAM_VALUEs of ArduCopter 4.7.3 SITL (AUTOPILOT_VERSION type 128 `FIRMWARE_VERSION_TYPE_BETA`, git `bf693f31`,
Mission Planner's simulator, 2026-11-13), cut from the relay's `.down.tlog`: the app's second round, after a reboot
with `BATT_LOW_VOLT` 10.8 and `BATT_FS_LOW_ACT` 2 set from QGroundControl 5.0.8, and `BATT_LOW_TIMER` from a later round
of the same build once the app asked for it; MAVLink 2, unsigned, decoded with pymavlink 2.4.50. With `BATT_MONITOR` 0 the count fell to 1351: the group leaves the list, yet each name still answers.

| File | Origin | Raw values (pymavlink) | Used for |
|---|---|---|---|
| `param/batt-monitor.bin` | real | `BATT_MONITOR` 4.0, type 2 (INT8), count 1370, index 65535, LEN 25 | a whole round into the store |
| `param/batt-low-volt.bin` | real | `BATT_LOW_VOLT` 10.800000190734863, type 9 (REAL32), count 1370, index 65535, LEN 25 | same |
| `param/batt-crt-volt.bin` | real | `BATT_CRT_VOLT` 0.0, type 9 (REAL32), count 1370, index 65535, LEN 25 | same |
| `param/batt-low-mah.bin` | real | `BATT_LOW_MAH` 0.0, type 9 (REAL32), count 1370, index 65535, LEN 25 | same |
| `param/batt-crt-mah.bin` | real | `BATT_CRT_MAH` 0.0, type 9 (REAL32), count 1370, index 65535, LEN 25 | same |
| `param/batt-low-timer.bin` | real, later round | `BATT_LOW_TIMER` 10.0, type 2 (INT8), count 1370, index 65535, LEN 25 | same |
| `param/batt-capacity.bin` | real | `BATT_CAPACITY` 3000.0, type 6 (INT32), count 1370, index 65535, LEN 25 | same |
| `param/batt-fs-low-act.bin` | real | `BATT_FS_LOW_ACT` 2.0, type 2 (INT8), count 1370, index 65535, LEN 25 | same |
| `param/batt-fs-crt-act.bin` | real | `BATT_FS_CRT_ACT` 0.0, type 2 (INT8), count 1370, index 65535, LEN 25 | same |
| `param/batt-options.bin` | real, ArduCopter 4.7.3 official (`d9c5097c`), the app's first round (#53) | `BATT_OPTIONS` 0.0, type 6 (INT32), count 1370, index 65535, LEN 25 | same |
| `param/batt-options-resting-voltage.bin` | real, same session, announced once set to 64 (#53) | `BATT_OPTIONS` 64.0, type 6 (INT32), count 1370, index 65535, LEN 25 | bit 6 from the wire into the store |
| `param/batt-fs-voltsrc.bin` | real, same round (#53) | `BATT_FS_VOLTSRC` 0.0, type 2 (INT8), count 1370, index 65535, LEN 25 | same |

## Mission read-back (#153)

| File | Origin | What it proves |
|---|---|---|
| `mission/session.tlog` | Byte-identical copy of `core/mavlink/src/test/resources/mission/session.tlog` (#148): QGroundControl 5.0.8 uploading and downloading a mission, SITL 4.8.0-dev `6034266b`; `session.tsv` there is pymavlink's decoding | The download asks as QGroundControl does, home excluded, and reads the same items |
| `mission/read-back-items.bin` | Eight MISSION_ITEM_INT frames from ArduCopter SITL 4.8.0 `e87d40e0`, in the order of `OTHERS` in `tools/sitl/mission_storage.py`, which captured them and printed pymavlink's decoding | What each kind of item comes back as: an RTL with frame 0, a land with and without a position, absolute and terrain altitudes, a command no route has |

## Current item (#155)

| File | Origin | What it proves |
|---|---|---|
| `mission/current-not-started.bin` | Byte-identical copy from `core/mavlink/src/test/resources/` (#149): ArduCopter SITL's MISSION_CURRENT, seq 1, total 4, LEN 5 | The current item and the count the vehicle sends |
| `derived/mission-current-seq-only.bin` | Byte-identical copy (#149): seq 2, every extension zero-filled | `total` 0, not sent, is no count |
| `derived/mission-current-no-mission.bin` | Byte-identical copy (#149): seq 0, total 65535 ("no mission") | 65535 is no count either |
| `mission/current-active.bin` | Byte-identical copy (#149): seq 2, total 4, state 3 (ACTIVE), mode 1 | A mission flown in AUTO runs (#155) |
| `mission/current-complete.bin` | Byte-identical copy (#149): seq 0, total 4, state 5 (COMPLETE), mode 1 | A finished mission does not run (#155) |
| `derived/mission-current-full.bin` | Byte-identical copy (#149): state 4 (PAUSED), mode 2 (suspended) | A paused mission does not run (#155) |

## Route start (#155)

| File | Origin | What it proves |
|---|---|---|
| `derived/mission-start.bin` | pymavlink 2.4.50 packing COMMAND_LONG `MAV_CMD_MISSION_START` (300), sequence 0, from 255/190 to 1/1, confirmation 0, every param 0 (`tools/fixtures/mission_start_fixture.py`) | The start's bytes, `param1` and `param2` 0 included |

## Signed session (#211)

| File | Origin | What it proves |
|---|---|---|
| `signing/session.tlog` | Byte-identical copy of `core/mavlink/src/test/resources/signing/session.tlog` (#206): ArduCopter SITL 4.8.0-dev `fce586fa` with a key, 389 frames signed with the test key and 20 unsigned | The link takes what verifies, once, and nothing else |
