# 0012. Sign the link with one key and accept nothing unverified once it is active

- Status: Proposed
- Date: 2026-12-16
- Issue: #205

## Context

MAVLink packets on UDP are not authenticated: whoever reaches the port can forge what the operator sees and the
answers to commands (`docs/security.md`, N-1 and N-2). MAVLink 2 signing adds a link ID, a timestamp and the first 48
bits of a SHA-256 over the key and the frame ([signing guide](https://mavlink.io/en/guide/message_signing.html)). It
leaves the policy to each system.

**The attacker** is on the same network and can send, capture, replay, delay and drop packets. They do not have the
key, the device or the vehicle's USB port. **Signing gives** proof that a key holder wrote a frame, and that it is
newer than the last one. **It does not give** secrecy (telemetry stays readable), availability (frames can still be
dropped or flooded), proof that a frame is recent, or proof of the sender's address: genuine frames can be passed on
from another one, so REQ-051 stays.

What ArduPilot does (`GCS_Signing.cpp`, `AP_RTC.cpp`, Copter-4.7.3; `mavlink_helpers.h`, pymavlink master), checked in
SITL (ArduCopter 4.8.0-dev, git `fce586fa`):

- With a key it ignores unsigned and wrongly signed frames, radio status aside, on every channel but the first (USB, TCP
  5760 in SITL).
- It keeps one replay table of 16 (system, component, link ID) streams for all channels, until it reboots.
- **Its signing clock is per channel and does not run by itself.** It moves 10 µs per frame sent, to a newer signed
  frame heard on that channel, and when the RTC is set, which the GPS no longer does while armed. With GPS and nothing
  heard it fell up to 128 s behind on the ground and 157 s in flight. A station that opens then rejects it: the guide
  refuses a new stream more than one minute old. pymavlink took every frame at 52 s and none from 62 s.

## Decision

**The key.** The app makes a random text of at least 256 bits: 52 characters in 13 groups of 4 joined by hyphens, typed
exactly as shown. The key is its SHA-256, as QGroundControl 5.0.8 and Mission Planner derive theirs. The operator enters
the text in Mission Planner with the vehicle on USB. By its code, QGroundControl 5.0.8 does not sign on a link it takes
as secure (direct USB, or TCP and UDP on a computer on Ethernet), and "Send to Vehicle" there sends an all-zero key,
which turns signing off; it is not advised until tried on real USB.
The app never sends SETUP_SIGNING: the guide allows it only over a secure link, and UDP would show the key to the whole
network. One key serves the link, not one per system ID, which is a number the sender writes.

Keystore cannot sign for the app, since the signature is a plain SHA-256 and not an HMAC: the active and the waiting
key are stored together in one file, encrypted with AES-GCM under a Keystore key. A file that cannot be opened, or that
is missing while its Keystore key is still there, is a key that cannot be read. So is one that Keystore does not answer
for after three attempts, with no file either: a device whose Keystore is broken has no link, rather than one that may
take unsigned frames.

A key is never made, changed or removed while a live vehicle is armed. With no verified HEARTBEAT the app cannot tell:
the slide says so and asks the operator to confirm that the vehicle is on the ground.

**What is accepted and sent:**

| Key | Accepted | Sent |
|---|---|---|
| Not read yet, at the start | Nothing | Nothing |
| None | Everything, as in v0.5; signed frames are said to be not verified | Unsigned |
| Waiting for the vehicle | Everything, until the active vehicle signs with it | Unsigned, which a vehicle that has the key ignores |
| Active | Only what verifies, with no exception by message | Signed |
| Active, a new one waiting | Only what verifies with the active one, until the active vehicle signs with the new one | Signed with the active one |
| Unreadable | Nothing | Nothing |
| Unreadable, a new one waiting | Only what verifies with the new one | Nothing, until it is active |

- **There is no automatic way back to unsigned.** Only the operator removes a key.
- **A waiting key becomes active on the active vehicle's first valid signature, even on a frame too old,** which is
  still dropped: the signature proves that the vehicle has the key. Asking for a recent one too would leave a vehicle
  without GPS waiting for ever. An old frame replayed can therefore only make the app stricter: at most it loses a
  vehicle that no longer signs, or signs with the previous key again, a failure of availability.
- **A key that becomes active and cannot be stored is in use all the same,** and is stored on a later try. If the app
  restarts before that, it waits for the vehicle's next signature: the one way back to waiting without the operator.
- **With no active vehicle yet,** the first autopilot (component 1) whose frame carries a valid signature made with the
  waiting key becomes the active vehicle. Otherwise an app restarted during a key change would never see it.
- **When a key becomes active, what was accepted before is dropped:** the state, the address and the acknowledgements: a
  new link session starts, on the same socket and .tlog. A forged frame taken while waiting must not outlive it. Only the
  vehicle itself stays on screen, as LOST, until a HEARTBEAT of its own verifies: were it gone, the background link
  would end and a replay could start. Another system that signs with the waiting key is reported.
- **What does not verify** (unsigned, bad signature, replayed, too old, or of a new stream past the 16 remembered) is
  dropped before the vehicle pin, the state, a command's answer and the .tlog, and counted by reason.
  This closes ADR 0006's open point: a .tlog holds no signatures, so a forged frame written there would replay as
  genuine.

**A vehicle whose clock is behind.** To a frame with a valid signature and an old timestamp the app answers one signed
PARAM_REQUEST_READ of `BATT_MONITOR`, and nothing else:

- only with an active key, only to the address that sent the frame, and at most one every 5 s in total, not per
  address;
- only for a stream not heard before that is more than one minute behind, from the autopilot (component 1) of a system
  other than 255; never for a replay;
- reading it changes no setting on the vehicle, and the app already asks for it on each connection (#101);
- **it is the only thing the app sends to a vehicle that is not CONNECTED.** Without it neither side would move: the
  app sends nothing until it hears the vehicle, and the vehicle's clock waits for a signed frame. An app reopened in
  flight after a minute would stay locked out. In SITL one read brought the clock from 79 s behind to 3.5 s, and the
  next frames verified;
- **it is never a HEARTBEAT,** which would hold off the vehicle's GCS failsafe while the app shows nothing. ArduCopter
  feeds that failsafe from HEARTBEAT, RC_CHANNELS_OVERRIDE and MANUAL_CONTROL only. In SITL, with a read every 5 s and
  `FS_GCS_ENABLE` 1, it still acted about 5 s after the last HEARTBEAT.

Until a newer frame verifies the app shows no data from the vehicle and sends no command: the transmitter has control,
and the vehicle's GCS failsafe acts if it is enabled (ArduCopter's default is 0, disabled), it has heard a ground
station since it started, and no other one's HEARTBEAT holds it off.

**This GCS's link ID is 100, fixed.** QGroundControl is also 255/190 and uses its channel number (0 to 15). With the
same link ID the vehicle ignored whichever was behind; with 100 it answered both. Mission Planner picks one at random,
so 1 in 256 still meets it. One that changed on each start would fill the 16 streams.

**This GCS's clock** is the highest of the device's clock, the last timestamp sent plus one, the last one stored plus a
minute, and the highest verified. It is stored ahead, from half a minute after the last time, so that every timestamp
sent is less than a minute after the stored one and a restart never uses one again. A jump waits for the disk 250 ms at
most: if the disk refuses or is slower, the app signs and sends all the same, since a disk must not cost the operator
RTL, and tries again with a later frame once that write has ended. A jump heard while a frame is leaving is stored with
the next one. In those cases a timestamp is used twice only if the app restarts with a clock behind it, the device's own
put back or a vehicle's ahead not yet heard again. With an active key, a frame with this GCS's own system, component and
link ID is always dropped: it is one of its own, sent back.

**A key that cannot be read** is its own state, never "no key", also while a new one waits. On the ground the operator
makes another and enters it by USB. In flight the app sends nothing and the vehicle goes LOST: the transmitter and the
vehicle's failsafe remain.

## Alternatives considered

### Send SETUP_SIGNING from the app
- Pros: no second ground station.
- Cons: shows the key to the attacker of this ADR.
- Why not: it defeats signing at its first step.

### Accept unsigned frames again when signed ones stop
- Pros: a vehicle that lost its key comes back by itself.
- Cons: the attacker only has to drop the signed ones.
- Why not: signing would protect nothing.

### Send nothing to a vehicle whose clock is behind
- Pros: no exception to "nothing to a vehicle that is not CONNECTED".
- Cons: the app does not see a healthy vehicle, on the ground for over a minute and in flight until something else
  signs on its channel.
- Why not: the operator would lose RTL and land in normal use.

### Answer it with a HEARTBEAT
- Pros: the message a ground station sends anyway.
- Cons: holds off the GCS failsafe while the app shows nothing.
- Why not: it silences the protection that this very case needs.

### Store the last time verified from each stream
- Pros: an app reopened in flight accepts the vehicle without sending.
- Cons: solves neither the first contact nor a change of channel, and what was captured since the last save could be
  replayed.
- Why not: not enough alone; a possible later improvement.

## Consequences

- Positive: with an active key a forged or replayed frame changes nothing on screen and answers no command.
- Negative / costs we accept:
  - whoever replays a captured frame gets a signed read every 5 s at most, which can only be passed on to the vehicle
    as a harmless read;
  - a few old frames, well timed, can use up that one read every 5 s and keep a vehicle that is behind locked out;
  - signing proves order, not age: frames held back and delivered in order still verify, so old telemetry can look
    current, and a signed command that was held still works until the vehicle hears a newer frame from this GCS. The
    guide's one-minute limit on every frame is not applied, since a healthy vehicle's clock can be further behind;
  - until a stream is first heard, its frames from about the last minute of this GCS's clock can pass as new;
  - if only the uplink fails, a reopened app shows nothing from a vehicle that it can hear;
  - a device clock set far ahead moves the vehicle's for good;
  - another ground station without the key is rejected here, and the vehicle ignores it outside USB.
- Follow-ups: the codec (#206, #207), the log (#208), the stored key (#209), sending and rejecting (#210, #211), what
  the operator sees (#212, #213).
