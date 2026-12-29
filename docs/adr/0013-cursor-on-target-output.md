# 0013. Send the vehicle's position as Cursor on Target XML over unicast UDP

- Status: Accepted
- Date: 2026-12-24
- Issue: #234

## Context

v0.7 shows the active vehicle in a TAK client (ATAK-CIV) on the same network. It is the app's first outgoing traffic
that is not for the vehicle, and the first that sends a location off the device (`docs/security.md`, N-4 and V-2).

The format is MITRE's Cursor on Target (CoT) 2.0, whose public schemas are in the TAK Product Center's
[ATAK-CIV repository](https://github.com/TAK-Product-Center/atak-civ/tree/5.5.1.10/takcot/mitre). What ATAK does with
an event was read in that code (5.5.1.10) and measured on a phone with ATAK-CIV 5.6.0.12 and hand-written events:

- XML in one datagram to UDP port 4242, open by default (`CotService.java`), shows the marker and moves it.
- **ATAK does not compare `stale` with its clock.** It greys a marker 1.5 × (`stale` − `start`) after the last event
  arrived, checking every 2 s (`MarkerImporter.java`, `CotMarkerRefresher.java`), and deletes it 5 min later by
  default. With 15 s of validity it was blue 16.7 s after the last event and grey at 23.7 s; a sender one minute behind
  or ahead showed as live.
- `hae` is height above the WGS 84 ellipsoid, and ATAK shows it converted to MSL: 620 m read 1,970 ft (600 m) in
  Canberra. The unknown value, 9999999.0, reads "-- ft MSL".
- With a `track`, ATAK shows its speed and course; without one it estimates them.

GLOBAL_POSITION_INT has only the MSL height. GPS_RAW_INT has both, and ArduPilot sends `alt_ellipsoid` 0 when the
receiver does not give it (`AP_GPS.cpp`). GLOBAL_POSITION_INT also keeps coming, frozen, once the vehicle loses its
position (REQ-029).

## Decision

We send CoT 2.0 XML, one event per UDP datagram, to one unicast IPv4 address and port that the operator sets (4242 by
default). A host name, 0.x.x.x, multicast (224 to 239), 240 to 255 and a port outside 1 to 65535 are refused when set.
A subnet's own broadcast address cannot be told from the address alone, so the socket has broadcast turned off and the
system refuses it (seen on the API 36 emulator, #235). The vehicle's own address with its MAVLink port is refused too,
since ArduPilot's UDP server could then answer the output's port instead of the app's: it is compared with the
vehicle's route when the output is turned on, and again before each event, as a saved destination can become the
vehicle's later. If it does, the output stops, says why and stays stopped until it is turned off and on or the app
restarts (#236). The same address with another port is accepted: a TAK client may run on the PC that forwards the
vehicle. The output is off until the operator turns it on, and that choice is kept across restarts. The UUID, the
destination and the callsign are left out of backups, and no log names the destination, the callsign or a position.

**The event**

| Field | Value |
|---|---|
| `uid` | `gcs-<random UUID>-<sysid>`; the UUID is made once per installation and comes from no device identifier |
| `type` | `a-f-A-M-H-Q`, friendly rotary-wing drone ([type list](https://github.com/dB-SPL/cot-types)) |
| `how` | `m-f`, machine generated and fused: the position is the EKF's |
| `time` | the device's clock, read once per event, in UTC |
| `start`, `stale` | `time` less the position's age on the monotonic clock, and 3 s after `start` |
| `lat`, `lon` | GLOBAL_POSITION_INT |
| `hae` | GLOBAL_POSITION_INT `alt` + (GPS_RAW_INT `alt_ellipsoid` − `alt`); unknown if `alt_ellipsoid` is 0 |
| `ce`, `le` | 9999999.0, unknown: GPS_RAW_INT's accuracies are the receiver's, not the EKF's |
| `track` | `course` from `vx` and `vy`, from true north; `speed` from `vx`, `vy` and `vz` in m/s, as the schema asks. `course` is from 0 to below 360, and 0 when not moving |
| `contact` | the callsign the operator sets, XML-escaped, at most 32 characters and no control ones; `GCS-<sysid>` if empty |

**When it is sent:** once a second, and only the active live vehicle, while it is CONNECTED and its position is fresh
(under 1 s, REQ-026) and verified (REQ-029). All of it is judged again right before each send, on the monotonic clock
(`LinkLossRule.isLost`, `StalenessRule`). In any other case nothing is sent, and no event deletes the marker.

| Case | Output |
|---|---|
| LOST, or a stale or unverified position | None: ATAK greys the marker at most 6.5 s after the last event |
| Output turned off, link closed or app killed | None: the marker greys in the same way |
| Vehicle reboot | None until its position is verified again; 0°, 0° is never sent |
| Another system ID | None: only the active vehicle, whose `uid` carries its own sysid |
| Replay | None |
| App in the background | Goes on while the background link runs (ADR 0009); the output never opens the link nor keeps it open |
| Active signing key | Only verified frames reach the vehicle's state, so only they are sent |
| No key, or one waiting | Sent: it is what the app shows, and as open to forgery (ADR 0012) |
| Key not read yet, or that cannot be read | None: no frame is accepted. With a new one waiting, only what verifies with it |

The 6.5 s are 1.5 × 3 s of validity and ATAK's 2 s check, before the network's delay. The last event's position can be
1 s old, so the marker greys at most 7.5 s after the last position, or 8.5 s after the last GPS report if only those
stop. Three datagrams lost in a row leave a gap of 4 s, under the 4.5 s; four can grey a live marker for a moment. Sent
once a second, this event stayed blue on the phone.

**Where:** a new `:data:cot` module, allowed to depend on `:core:domain` and `:core:transport` only, holds the encoder
and the sender. It has its own send-only socket, on a port the system picks and never read: a failure there never
touches the vehicle's link, and an unexpected error ends this output alone, never the app. It reads the vehicle through
`:core:domain`, which gains the GPS's ellipsoid height.

## Alternatives considered

### TAK Protocol (protobuf)
- Pros: smaller datagrams; what TAK clients use among themselves.
- Cons: a new dependency or a second hand-written codec, and events that cannot be read in a capture.
- Why not: ATAK takes the XML, and one event a second needs no saving.

### The multicast group
- Pros: nothing to set up; every TAK client on the network sees the drone.
- Cons: gives the location to whoever listens; Wi-Fi networks often filter it.
- Why not: N-4 asks for the configured destination only.

### Send `alt` (MSL) as `hae`
- Pros: one message is enough.
- Cons: wrong by the geoid's height, tens of metres in many places.
- Why not: a wrong height is worse than an unknown one.

### Put it in `:data:vehicle`
- Pros: no new module.
- Cons: the one module that talks to the vehicle would also talk to third parties.
- Why not: the module graph can prove that the CoT output cannot reach the codec.

## Consequences

- Positive: the app sends only a position it holds as fresh and verified, and ATAK greys the marker by itself when the
  events stop.
- Negative / costs we accept:
  - CoT over UDP is neither encrypted nor authenticated: whoever can read the network reads the position and, as the
    `uid` never changes, can link every flight of one installation; an event captured and sent again shows as live in
    ATAK; and a UDP send never says that ATAK got it;
  - a position frozen while the GPS keeps its fix is sent as live (REQ-029's limit), and so are signed frames held back
    and delivered in order (ADR 0012);
  - an output left on sends again after a restart, also on another network, to whoever has that address there: the
    flight screen says that it is on (on a phone, under the telemetry, maybe only after a scroll), but nothing says so
    while the app is in the background;
  - the base schema has required an `access` attribute since May 2023 and this event has none: ATAK shows it all the same;
  - the vehicle's address is compared with the ones the app keeps: the pinned one and the two others heard most
    recently, not every one of the session, and only its HEARTBEATs' addresses, never another vehicle's;
  - without an active signing key, a forged HEARTBEAT sent from the destination's address and port stops the output, and
    that destination is refused until the link session ends (an app restart does it): it fails to the side that sends
    nothing, and the flight screen says so;
  - the output cannot be turned off while a vehicle is armed, since the settings are closed then (ADR 0007);
  - `hae` is wrong, by the geoid's height, on a vehicle set to use the ellipsoid height as its MSL one (a `GPS_DRV_OPTIONS`
    bit, off by default), which these messages do not tell;
  - a destination outside the local network is not refused, and the position would then cross it in clear;
  - SITL's GPS sends the same value for both heights, so in SITL ATAK shows the vehicle lower than the app does, by the
    geoid's height (19 m in Canberra);
  - ATAK keeps the grey marker, with its last speed, for minutes;
  - the type comes from a military symbol set: the list's civil branch has a fixed-wing drone and no rotary-wing one.
- Follow-ups: encode and send (#235), the operator's setup (#236), end to end with ATAK (#237).
