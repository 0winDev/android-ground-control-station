# 0013. Send the vehicle's position as Cursor on Target XML over unicast UDP

- Status: Proposed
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
default). A host name, a multicast and a broadcast address are refused. The output is off by default.

**The event**

| Field | Value |
|---|---|
| `uid` | `gcs-<random UUID>-<sysid>`; the UUID is made once per installation and comes from no device identifier |
| `type` | `a-f-A-M-H-Q`, friendly rotary-wing drone |
| `how` | `m-f`, machine generated and fused: the position is the EKF's |
| `time` | now, in UTC |
| `start`, `stale` | when the position arrived, and 3 s after that |
| `lat`, `lon` | GLOBAL_POSITION_INT |
| `hae` | GLOBAL_POSITION_INT `alt` + (GPS_RAW_INT `alt_ellipsoid` − `alt`); unknown if `alt_ellipsoid` is 0 |
| `ce`, `le` | 9999999.0, unknown: GPS_RAW_INT's accuracies are the receiver's, not the EKF's |
| `track` | `course` from `vx` and `vy`, from true north; `speed` from `vx`, `vy` and `vz` in m/s, as the schema asks |
| `contact` | the callsign the operator sets |

**When it is sent:** once a second, and only the active live vehicle, while it is CONNECTED and its position is fresh
(under 1 s, REQ-026) and verified (REQ-029). In any other case nothing is sent, never a last known position, and no
event deletes the marker.

| Case | Output |
|---|---|
| LOST, or a stale or unverified position | None: ATAK greys the marker at most 6.5 s after the last event |
| Replay | None |
| App in the background | Goes on while the background link runs (ADR 0009); the output never keeps the link open by itself |
| Active signing key | Only verified frames reach the vehicle's state, so only they are sent |
| No key, or one waiting | Sent: it is what the app shows, and as open to forgery (ADR 0012) |
| Key that cannot be read | None: no frame is accepted |

3 s of validity turns into 4.5 s in ATAK, so three lost datagrams in a row can grey a live marker for a moment, and two
cannot. Sent once a second, this event stayed blue on the phone.

**Where:** a new `:data:cot` module, allowed to depend on `:core:domain` and `:core:transport` only, holds the encoder
and the sender. It has its own socket: a failure there never touches the vehicle's link. It reads the vehicle through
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
- Cons: wrong by the geoid's height, some 20 m in Canberra and 50 m in Spain.
- Why not: a wrong height is worse than an unknown one.

### Put it in `:data:vehicle`
- Pros: no new module.
- Cons: the one module that talks to the vehicle would also talk to third parties.
- Why not: the module graph can prove that the CoT output cannot reach the codec.

## Consequences

- Positive: ATAK shows the vehicle only while this app has a fresh and verified position for it.
- Negative / costs we accept:
  - CoT over UDP is neither encrypted nor authenticated: whoever can read the network reads the position, and a UDP
    send never says that ATAK got it;
  - a destination outside the local network is not refused, and the position would then cross it in clear;
  - SITL's GPS sends the same value for both heights, so in SITL ATAK shows the vehicle lower than the app does, by the
    geoid's height (19 m in Canberra);
  - ATAK keeps the grey marker, with its last speed, for minutes;
  - the type comes from a military symbol set: the civil branch has no rotary-wing drone.
- Follow-ups: encode and send (#235), the operator's setup (#236), end to end with ATAK (#237).
