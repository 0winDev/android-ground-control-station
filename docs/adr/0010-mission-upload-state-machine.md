# 0010. Upload a route as a state machine the vehicle drives

- Status: Proposed
- Date: 2026-11-28
- Issue: #151, #165 (the clear), #152 (the sender), #153 (the read-back), #155, #159 (the start)

## Context

v0.5 uploads a validated route (REQ-055) to ArduCopter with the mission protocol
([mavlink.io `services/mission.html`](https://mavlink.io/en/services/mission.html)): the GCS sends MISSION_COUNT, the
vehicle asks for each item and ends with MISSION_ACK. The protocol gives no timeouts and no number of attempts. What
the vehicle does was read in ArduPilot's code (master `6034266b5a`, the version captured in #148):

- **The count.** `handle_mission_count` refuses a count with `MAV_MISSION_NO_SPACE`, `DENIED` (another GCS uploading)
  or a failed allocation **before** touching the mission. Otherwise it calls `truncate(count)` at once, cutting the
  stored mission to `count` items, and asks for item 0. A new count from the same system and component restarts the
  upload (`cancel_upload`), so sending the count again is safe.
- **The requests.** The vehicle asks with MISSION_REQUEST, not MISSION_REQUEST_INT (`GCS_config.h`, #148). It asks
  for the same item again every `1000 + stream_slowdown` ms and gives up 8 s (`upload_timeout_ms`) after the last item
  it received, with MISSION_ACK `OPERATION_CANCELLED` and "Mission upload timeout" (`MissionItemProtocol::update`).
- **The items.** An item other than the one asked for gets MISSION_ACK `INVALID_SEQUENCE` and the upload goes on, so
  a repeated request answered twice draws an error that ends nothing; QGroundControl 5.0.8 ignores it from ArduPilot
  (`PlanManager::_handleMissionAck`). An item the vehicle cannot store gets an error ACK and ends the upload. Each item
  stored replaces or appends at its index, so until the last one the vehicle holds the route's first items, then what
  is left of its previous mission up to `count`.
- **The end.** After the last item, `transfer_is_complete` sends MISSION_ACK `ACCEPTED` once; it is never repeated. A
  MISSION_ACK from the GCS is "not used" (`GCS_Common.cpp`), so a GCS cannot cancel an upload. While an upload runs,
  MISSION_REQUEST_LIST is answered `DENIED`.
- **Item 0 is home.** `AP_Mission::replace_cmd` and `set_item` never write index 0 ("it must be home"). In #148,
  QGroundControl sent item 0 as NAV_WAYPOINT, frame `MAV_FRAME_GLOBAL`, `current` 1, `z` 585.0 m, and the vehicle sent
  its own home back with `z` 587.15 m. On a vehicle whose mission was never written, `add_cmd` stores home first and
  keeps item 0's content at index 1 until item 1 replaces it.

Measured on ArduCopter SITL 4.8.0-dev (git `5b556d3f`, Mission Planner's simulator, #151): a count never answered was
asked for again 0.98 to 1.06 s apart and given up 7.99 s after it with `OPERATION_CANCELLED`; an item sent twice drew
`INVALID_SEQUENCE` and the next request; a new count mid-upload restarted at seq 0; a download meanwhile was
`DENIED`; a 3-item upload cut after item 1, over a 5-item mission, left home, the new take off and the old item 2; a
count of 651 got `NO_SPACE` and left the mission untouched; MISSION_CLEAR_ALL got `ACCEPTED` and left no item, home
included; item 0 sent at 584 m came back as the vehicle's home at 587.15 m.

The clear (#165, master `5b556d3f`): `handle_mission_clear_all` answers MISSION_CLEAR_ALL with one MISSION_ACK carrying
the protocol's `mission_type`: `ACCEPTED`, or `ERROR` when `AP_Mission::clear` refuses (armed with the mission running);
while it receives another system's or component's upload it sends `DENIED` and then `ERROR` (`cancel_upload`), and a
`mission_type` with no protocol gets `UNSUPPORTED`. A clear from the system and component uploading cancels that
upload. `clear` truncates to 0, so a download after it counts 0 items, home included, and `present()` is false:
`ModeAuto::init` refuses AUTO. Each `mission_type` has its own protocol, so a clear of the mission leaves the fence and
the rally points.

The download (#153, read in master `6034266b5a`, to be confirmed in SITL before it is relied on): the vehicle keeps no
state of it. `handle_mission_request_list` answers with MISSION_COUNT and `handle_mission_request_int` each item on its
own, so a read may start at seq 1. While it receives an upload both answer `DENIED`; a seq past the end gets
MISSION_COUNT and then `INVALID_SEQUENCE`. Altitudes are stored in whole cm, cut (`packet.z * 100.0f` into an integer):
2.1 m is stored as 209 cm. Holds are stored in whole seconds. No plan id is sent (#149), and "Flight plan
received" goes only to the channel that uploaded, so another GCS's change is not announced to this one.

QGroundControl waits 1500 ms (`_ackTimeoutMilliseconds`) for each answer and sends the count up to 6 times
(`_maxRetryCount` 5). If the vehicle then goes silent, QGroundControl fails the upload after 1500 ms.

## Decision

The upload is a pure state machine in `:data:vehicle`, driven by the vehicle's messages and by timeouts, with its
states and transitions exactly as drawn:

```mermaid
stateDiagram-v2
    [*] --> SendingCount: send MISSION_COUNT (opaque_id 0)
    SendingCount --> SendingCount: 1.5 s silence, attempt < 3 / send the count again
    SendingCount --> NoAnswer: 9 s silence after attempt 3
    SendingCount --> SendingCount: MISSION_ACK ACCEPTED or INVALID_SEQUENCE / ignore
    SendingCount --> Rejected: MISSION_ACK error to the first count, or OPERATION_CANCELLED
    SendingCount --> Outwaiting: MISSION_ACK error to a later count
    SendingCount --> NotSent: the first count refused by the sender
    SendingCount --> Transferring: request for seq < count / send item seq
    Transferring --> Transferring: request for seq < count / send item seq
    Transferring --> Transferring: MISSION_ACK INVALID_SEQUENCE / ignore, wait 9 s again
    Transferring --> Transferring: MISSION_ACK ACCEPTED before the last item was sent / ignore
    Transferring --> Accepted: MISSION_ACK ACCEPTED after the last item was sent
    Transferring --> Rejected: MISSION_ACK error other than INVALID_SEQUENCE
    Transferring --> NoAnswer: 9 s without a request or MISSION_ACK
    SendingCount --> Outwaiting: request for seq ≥ count or another mission_type (failed)
    Transferring --> Outwaiting: request for seq ≥ count or another mission_type (failed)
    SendingCount --> Outwaiting: a later count refused, or stopped by the sender (no answer)
    Transferring --> Outwaiting: an item refused, or stopped by the sender (no answer)
    SendingCount --> Outwaiting: the upload limit passed (no answer)
    Transferring --> Outwaiting: the upload limit passed (no answer)
    Outwaiting --> Outwaiting: anything but silence / ignore
    Outwaiting --> NoAnswer: 9 s
    Outwaiting --> Failed: 9 s
    Outwaiting --> Rejected: 9 s
    NotSent --> [*]
    Rejected --> [*]: refused before truncate (its previous mission)
    NoAnswer --> Clearing: send MISSION_CLEAR_ALL (mission_type 0)
    Rejected --> Clearing: after truncate / send MISSION_CLEAR_ALL (mission_type 0)
    Failed --> Clearing: send MISSION_CLEAR_ALL (mission_type 0)
    Clearing --> Clearing: 1.5 s silence, attempt < 3, no refusal / send the clear again
    Clearing --> Clearing: any other MISSION_ACK, of another mission_type included, or request / ignore
    Clearing --> Clearing: MISSION_ACK ERROR, DENIED or UNSUPPORTED, mission_type 0 / note the first, keep the wait
    Clearing --> Clearing: stopped by the operator or an upload gate / ignore, keep the wait
    Clearing --> Cleared: MISSION_ACK ACCEPTED, mission_type 0, a refusal noted or not
    Clearing --> ClearRefused: 1.5 s pass after a refusal, or a clear stop after one
    Clearing --> ClearNoAnswer: 1.5 s silence after attempt 3, no refusal
    Clearing --> ClearNotSent: the first clear refused by the sender
    Clearing --> ClearNoAnswer: a later clear refused, or a clear stop, no refusal
    Cleared --> [*]
    ClearRefused --> [*]
    ClearNoAnswer --> [*]
    ClearNotSent --> [*]
    Accepted --> [*]
```

A MISSION_ACK of another `mission_type` and any message that is no part of an upload are ignored in every state,
keeping the running wait.

- **The plan is checked outside the codec, before the machine:** a plan that breaks a rule is not sent. It holds
  home and at least one item; every item has `seq` equal to its index, `mission_type` 0 and `current` and
  `autocontinue` 0 or 1; item 0 is home's placeholder, sent as QGroundControl sends it (NAV_WAYPOINT,
  `MAV_FRAME_GLOBAL`, `current` 1) at the vehicle's home (#152). Its content is stored only on a vehicle whose
  mission was never written, as item 1 until item 1 replaces it (`AP_Mission::add_cmd`). The count goes with
  `opaque_id` 0 ("0 on upload to the vehicle from GCS", `common.xml`). The codec keeps any uint8 and uint32 (#148).
- **The count: 3 attempts**, the first two waiting 1.5 s each as commands do (ADR 0008), the third 9 s: 12 s at
  most. A count that arrived starts the vehicle's 8 s, so after the last one the GCS outwaits it like any silence.
- **The items: never sent unasked.** Every MISSION_REQUEST or MISSION_REQUEST_INT for a seq below the count is
  answered with that MISSION_ITEM_INT, repeated or out of order. The vehicle does the retrying.
- **Silence while transferring: 9 s**, ArduPilot's 8 s plus 1 s for the round trip. The wait restarts only on a
  request or MISSION_ACK the machine takes from this upload's vehicle and route, never on telemetry. Every result
  therefore comes once the vehicle has stopped receiving, so the next upload or a read of the mission (#153) is not
  refused as `DENIED`, and its late `OPERATION_CANCELLED` cannot reach the next upload.
- **A whole upload is bounded**: 12 s for the count (every attempt unanswered), then 3 s per item, home included,
  so 495 s for REQ-055's 160 items. 3 s is three of the vehicle's own requests for an item, which SITL sent 0.98 to
  1.06 s apart: two lost exchanges per item on average, or a round trip 3 s long, as on a slow radio. Past it, the
  upload ends as no answer with what the vehicle may hold, so requests or `INVALID_SEQUENCE` that keep coming,
  unsigned without an active key, never hold it open.
- **Whatever ends while the vehicle may still receive is outwaited.** A refused send or a stop by the sender (#152)
  ends as no answer with its reason, the upload limit as no answer, a bad request as failed, and an error to a later
  count (the count before it may have reached the vehicle) as rejected; each comes 9 s later, with nothing more sent
  or taken meanwhile, since the vehicle's 8 s count from the last item it received, which came before.
- **`INVALID_SEQUENCE` is ignored**, and `ACCEPTED` counts only once the last item was sent: before that it cannot be
  this upload's. While the count is sent, `ACCEPTED` and `INVALID_SEQUENCE` are ignored, and `OPERATION_CANCELLED`
  says a count arrived and its upload timed out; any other error refuses the count before `truncate`.
- **One result per upload**, each failure saying what the vehicle may now hold, never assumed:
  - not sent: nothing left, so its previous mission;
  - rejected while sending the first count: its previous mission, refused before `truncate`; rejected later, or
    `OPERATION_CANCELLED`: its previous mission, cut to `count` items;
  - no answer to the count: its previous mission, cut to `count` items if a count arrived;
  - failed or no answer while transferring, or `OPERATION_CANCELLED`: the route's first items up to the highest one
    asked for (one more if it was sent), then what is left of the previous mission up to `count`; an item refused:
    the items before it only;
  - failed is a request past the count or for another `mission_type`, which is no `MAV_MISSION_RESULT`;
  - each failure also says what its clear did: not needed, cleared (the vehicle then holds no mission, the previous one
    gone too), refused with its `MAV_MISSION_RESULT`, no answer (it may have been cleared), or not sent; unless
    cleared, what the vehicle may hold stays as above.
- **A mission the upload may have changed is cleared (#165).** Every failure that leaves more than the previous
  mission untouched (`PreviousCut` or `Partial`) sends MISSION_CLEAR_ALL to the plan's target once its result is
  decided, so after the outwait, when the vehicle has stopped receiving: the vehicle never meets this GCS's clear and
  upload at once, and no late answer of the upload is taken for the clear's. A failure that left the previous mission
  untouched (not sent, or the first count refused) clears nothing. The clear always names `mission_type` 0, the
  mission: never 255 (all), which would also remove the fence and rally points, and never another plan. It goes
  through the same sender and lock as the upload, behind the link's gates only (#152), and like a command (ADR 0008) up to 3
  times, 1.5 s apart: clearing twice is harmless. Only a MISSION_ACK of `mission_type` 0 answers it: `ACCEPTED` clears
  it; `ERROR`, `DENIED` or `UNSUPPORTED` is noted and the attempt's wait runs on, so an `ACCEPTED` within it still
  wins, and only when it passes does the clear end refused, with the first refusal (`DENIED` before the `ERROR` that
  follows it). The upload's own late answer comes the same way: after a refused item, a copy of it sent again draws
  `ERROR` (`handle_mission_item_int`, `!prot->receiving`) that can reach the GCS before the clear's `ACCEPTED`. Any
  other MISSION_ACK, one of another `mission_type` included, a request or telemetry keeps the running wait. The
  upload's limit does not bound it: its own attempts do, 4.5 s at most.
  `AP_Mission::clear` refuses only while armed with the mission running, and an upload goes only disarmed; an empty
  mission makes `present()` false, so `ModeAuto::init` refuses AUTO. The clear can fail too, over the same link that
  just failed: the start from the app (#153, #155) still refuses a mission on board that is not the validated route.
- **Gates and identity are the sender's (#152).** The machine knows nothing of the link. Under the sender's lock,
  before MISSION_COUNT and before every item: not a replay, the active system ID, not LOST, the route the upload
  started on (REQ-043), the key it was confirmed on (REQ-050), a live HEARTBEAT under 1.5 s old showing the
  vehicle disarmed (an older one says nothing: ArduCopter stays ON_GROUND once armed, so only the HEARTBEAT shows an
  arm). Before the first count only, a fresh ON_GROUND (REQ-052) and the route judged valid again (REQ-055) against a
  fresh home equal in value to the one it was first judged on (home arrives about once a second, so its arrival is
  never compared); before each item and a count sent again, the vehicle's last live home still that value. While it receives a mission,
  ArduCopter slows EXTENDED_SYS_STATE from 4 Hz to about one a second and HOME_POSITION to one in 4 s (measured in
  SITL, #152) while HEARTBEAT keeps 1 Hz. The route is a fixed copy, so only another home can judge it otherwise, and
  a vehicle on the ground can neither leave it nor move its home by arming without a HEARTBEAT showing the arm. Before a
  clear only the first five, the key included: a clear is still worth sending after a route edit, an arm or a take
  off, since it removes a partial mission, but not after a key change, which a stop during the upload can precede. The plan, the gates and the clear all come from one record of the confirmed upload, so
  what is judged is what is sent, to the system ID and address it names.
- **A clear stop.** A stop from the sender ends the upload in every state but the clear, which ends only on a stop
  that makes it unsafe or pointless: the link lost, a replay, the session ending, another active vehicle, the route
  or the key changing. A key change comes with a LOST, a new session or a reboot: a clear sent after it could reach
  another vehicle behind the same address, or come right after a reconnection, before the mission is read back. An
  operator's stop or an upload gate keeps the clear's wait, so a partial mission is never left on board because the
  operator edited the route; one a reboot leaves is caught by the read-back before a start (#153, #155).
- **What reaches the machine.** Only MISSION_REQUEST, MISSION_REQUEST_INT and MISSION_ACK from the active vehicle's
  autopilot (component 1), from the route the upload started on, in this session, addressed to this GCS (255/190):
  another GCS's requests or `ACCEPTED` on a shared link never reach it. They go through an unlimited channel, so the
  receive loop never waits and no MISSION_ACK is dropped; the channel closes only after a stop.
- **One exchange at a time.** No upload starts while a command waits or listens for a late answer, while another
  upload runs, or for 1.5 s (ADR 0008's late window) after a clear left without answer. While an upload runs, its
  outwait and clear included, arm and take off are refused as busy; RTL and land never wait.
- **Clocks.** The runner's waits run on the dispatcher's clock (monotonic, virtual in tests). The validator and the
  telemetry store share the pipeline's clock that home's arrival is marked on, so a verdict's `judgedAt` and home's
  mark compare.

### Reading the mission back (#153)

The read is a second pure machine in `:data:vehicle`, driven by this GCS, since the vehicle only answers:

```mermaid
stateDiagram-v2
    [*] --> AskingCount: send MISSION_REQUEST_LIST (mission_type 0)
    AskingCount --> AskingCount: 1.5 s, attempt < 3 / ask again
    AskingCount --> AskingCount: MISSION_ACK error / note the first, keep the wait
    AskingCount --> AskingCount: MISSION_ITEM_INT / ignore, keep the wait
    AskingCount --> Read: MISSION_COUNT 0 or 1, empty / send MISSION_ACK
    AskingCount --> Read: MISSION_COUNT > 161, too long / send MISSION_ACK
    AskingCount --> AskingItem: MISSION_COUNT 2 to 161 / ask for seq 1
    AskingCount --> Failed: 1.5 s after attempt 3 (refused if an error was noted, else no answer)
    AskingCount --> Failed: a request refused by the sender
    AskingItem --> AskingItem: the item asked for, not the last / ask for the next, attempt 1
    AskingItem --> AskingItem: 1.5 s, attempt < 3 / ask for it again
    AskingItem --> AskingItem: MISSION_COUNT with the same count / ignore, keep the wait
    AskingItem --> AskingItem: MISSION_ITEM_INT of another seq / ignore, keep the wait
    AskingItem --> Read: the last item / send MISSION_ACK
    AskingItem --> Failed: MISSION_COUNT with another count (changed meanwhile)
    AskingItem --> Failed: MISSION_ACK error (refused)
    AskingItem --> Failed: 1.5 s after attempt 3 (no answer)
    AskingItem --> Failed: the read limit passed (no answer)
    AskingItem --> Failed: a request refused by the sender
    Read --> [*]
    Failed --> [*]
```

Any message that matches no arrow of this diagram is ignored and keeps the running wait: one of another
`mission_type`, MISSION_ACK `ACCEPTED`, a MISSION_REQUEST, telemetry.

- **Home is never asked for.** Item 0 is the vehicle's home, which moves with it and is not part of the route, so a
  count of 0 (ArduPilot's clear) and of 1 (home only, #165) are both an empty mission.
- **At most 161 items**, home included, REQ-055's limit: a longer mission cannot be a route of this app, so it is read
  as too long without asking for its items, and a forged count costs no memory.
- **Each request: 3 attempts, 1.5 s each**, as a command (ADR 0008). Only the item asked for starts a new wait.
- **A whole read is bounded**: 4.5 s for the count (every attempt unanswered), then 3 s per item asked for, counted from
  the first request, so 484.5 s for REQ-055's 160 items. 3 s is the upload's share per item: a link slow enough to need
  it that still uploaded the route can also read it back. Attempts alone would allow 4.5 s per item, 724.5 s.
- **An error while asking for the count is only noted**: it can be the late answer of an upload or a clear, so a count
  within the attempts still wins. While asking for items it ends the read: `DENIED` says another upload is changing the
  mission, and the items already read may be gone.
- **The final MISSION_ACK** is the protocol's; ArduPilot does not use it, so the read is complete without it.

When it reads is the repository's:

```mermaid
stateDiagram-v2
    [*] --> Unknown: no key
    Unknown --> Reading: a key / failures = 0
    Reading --> Reading: a new key or readAgain() / drop the read, failures = 0
    Reading --> Read: the mission was read
    Reading --> Retrying: failed, fewer than 5 in a row / failures + 1
    Retrying --> Reading: 10 s
    Retrying --> Reading: a new key or readAgain() / failures = 0
    Reading --> Stopped: the 5th failure in a row on this key
    Stopped --> Reading: a new key or readAgain() / failures = 0
    Read --> Reading: a new key or readAgain() / forget the mission, failures = 0
    Unknown --> Uploading: an upload is admitted
    Reading --> Uploading: an upload is admitted / drop the read
    Retrying --> Uploading: an upload is admitted
    Stopped --> Uploading: an upload is admitted
    Read --> Uploading: an upload is admitted / forget the mission
    Uploading --> Uploading: a new key or readAgain() / read once the upload ends
    Uploading --> Reading: the upload ended, whatever its result / failures = 0
    Reading --> Unknown: no key
    Retrying --> Unknown: no key
    Stopped --> Unknown: no key
    Read --> Unknown: no key
    Uploading --> Unknown: the upload ended, no key
```

- **The mission is known only in `Read`**, for the key it was read on; every other state is "unknown" and never matches.
  A new key comes with each connection, LOST, reboot and live session (REQ-050), and when the operator accepts the
  vehicle's new network address (REQ-051); a replay has none. No upload result or clear says what is on board: only a
  read does.
- **A failed read is asked for again 10 s later, up to 5 reads in a row** on one key. With no answer at all that is
  62.5 s, enough for a short fade or for another GCS's upload to end or time out (8 s). Then it stops, so a vehicle that
  never answers is not asked forever, until `readAgain()`, a new key or the end of an upload. Every new trigger
  (`readAgain()`, a new key, the end of an upload) sets the count of failures to 0; only the 10 s retry keeps it.
- **A read and an upload never interleave.** Once an upload is admitted no request leaves, checked under the sender's
  lock. The upload then waits until 1.5 s after the read's last request (a whole 1.5 s if the read is still running)
  before it listens and sends its count, so that a late MISSION_ACK to the read does not reject it; its gates are
  checked after that wait. A read does not delay any command.
- **Gates.** Every request goes through the sender's lock with the link's gates (REQ-043) and the key the read started
  on; armed or not, since it changes nothing. What reaches the machine is filtered as the upload's is.
- **What is equal.** Items are compared one by one, home excluded: the same kind, position equal in degrees × 10⁷, hold
  equal in whole seconds, and altitude compared in whole cm, the route's cut as ArduPilot cuts it (float32 × 100),
  within ±1 cm. A take off's position and an RTL's fields are not used by ArduCopter and not compared, nor is the RTL's
  frame, which comes back as 0. Any other item whose altitude is not relative to home is a difference, a LAND included:
  the waypoint before it reads its frame (`ModeAuto::set_next_wp`). A LAND with a position flies there first, so it is
  a difference. `param4` is not compared: NaN is sent and comes back as 0, or 1 for LAND.
- **A read is dated when it starts**: a change made after that may not be in it. The start of a route (#155) reads again
  and needs a recent one.

### Starting the route (#155)

Read in ArduCopter's code (master `2def6cfe`, Copter-4.7.3 `d9c5097`), to be confirmed in SITL before it is relied on:

- **`MAV_CMD_MISSION_START`** (`GCS_MAVLink_Copter.cpp`) sets AUTO, then `auto_armed`, and starts or resumes the
  mission. A first or last item other than 0 is DENIED.
- **Armed and landed, a mission without NAV_TAKEOFF first** is FAILED, with "Auto: Missing Takeoff Cmd"
  (`ModeAuto::init`).
- **Disarmed it answers ACCEPTED**, but `update_auto_armed` clears `auto_armed` at once.
- **A mode change to AUTO on the ground never takes off.** `_AutoTakeoff::run` waits for `auto_armed`, which is set
  only by MISSION_START, a raised throttle or `AUTO_OPTIONS` bit 1. The vehicle then disarms after `DISARM_DELAY`, 10 s
  by default (`auto_disarm_check`), as SITL showed in #149.
- **`MIS_RESTART` 0**, the default, resumes (`AP_Mission::start_or_resume`). A disarm always resets the mission
  (`AP_Arming_Copter::disarm`), so after a landing the next resume starts at item 1. But another GCS that sets the
  current item on a stopped mission (MISSION_SET_CURRENT, `MAV_CMD_DO_SET_MISSION_CURRENT`) moves where the resume
  starts.

The start is a command (ADR 0008) with gates of its own:

- **MISSION_START, never a mode change**, with `param1` and `param2` 0, to the active vehicle's autopilot.
- **A read made for the start, from the arm on (#159).** On the ground ArduCopter disarms 10 s after arming, and
  reading 160 items takes 5 s of them, so an accepted arm calls `readAgain()`. The start uses a read on its key
  started at most 10 s before, waits for one still running, and otherwise reads again, without the sender's lock and
  for 10 s at most: about twice the 160-item read measured in SITL (4.86 to 5.10 s, #153). RTL or land during that
  wait supersede the start, so nothing is sent. Under the lock the read must have started at most 10 s before the
  start leaves, on the current key, and must match the route. An older match, a read on another key, or a clear's
  result (`Cleared`) never opens the gate: `MissionRead.Read` never expires, so only its key and age make it a fresh
  sign.
- **Gates, in order, under the sender's lock, right before the command leaves.** A failing gate sends nothing and gives
  its reason, with the route's violations when the new judgement fails:
  1. the link's gates (REQ-043), the key and the pinned address;
  2. a live HEARTBEAT under 1.5 s old showing the vehicle armed;
  3. on the ground, by the take off's rule (ADR 0008, REQ-052): an ON_GROUND landed state under 0.5 s old and a
     position under 0.5 s old at most 1 m above home, moving at most 0.5 m/s vertically; a route is never started in
     flight in v0.5;
  4. the pre-flight verdict Clear, with the acknowledgements the start carries (REQ-048);
  5. the read above, matching;
  6. the route judged valid again against a fresh home (REQ-055), since ArduCopter sets home where it arms unless a
     `MAV_CMD_DO_SET_HOME` locked it (`AP_Arming_Copter::arm`), which SITL confirmed;
  7. a MISSION_CURRENT under 1.5 s old at item 0 or 1, so a mission resumed elsewhere never starts; gates 2 and 6
     already refuse replayed data.
- **While it reads, the start shows as being prepared**, so the operator sees what an RTL or a land would cancel; a key
  already changed ends it before anything is read, and a key that changes during the read ends the wait.
- **The amber items are acknowledged again after the arm**, whoever armed, on the start's own checklist, and again after
  any start that left (#159): a confirmation given for the motors is not one for a flight.
- **MISSION_CURRENT is asked for at 2 Hz, and again once silent for 2 s, at most every 5 s** like every watched stream,
  so one lost message never closes the last gate and one lost request never keeps it closed; SITL sent it at 2.00 Hz.
- **Item 0 or 1, as measured in SITL** (ArduCopter 4.8.0-dev `e14e58d0`): a route never run, one completed and one cut
  at item 3, each landed and disarmed, name item 0; AUTO on the ground stopped by its disarm names item 1; a current
  item set to 3 by another GCS names 3 and the start is refused. `MIS_RESTART` is not read: the gate holds for both
  values.
- **Progress comes from MISSION_CURRENT**, which repeats: a fresh one in `MISSION_STATE_ACTIVE` with `mission_mode` 1
  (ArduCopter sends 1 only in AUTO, `Copter::current_mode_requires_mission`) at an item from 1 up to its total, with a
  HEARTBEAT under 1.5 s showing the vehicle armed; the items before it count as completed. SITL reported item 1 active
  in AUTO on the ground with no start, before and after its disarm, so the mission's state alone is no sign the route
  runs. A finished mission names item 0 in `MISSION_STATE_COMPLETE`, so it shows none. MISSION_ITEM_REACHED is never
  read: a lost one is never sent again.

## Alternatives considered

### QGroundControl's timings (1.5 s for every answer, count sent up to 6 times)
- Pros: the reference GCS.
- Cons: it fails after 1.5 s of silence while the vehicle keeps asking for 8 s; the vehicle is still receiving when the
  operator reads the result, and a read of the mission is refused.
- Why not: the GCS would give up long before the vehicle it talks to.

### Resend the last item on silence
- Pros: the GCS bounds its own retries and ends sooner.
- Cons: it sends items the vehicle did not ask for, which ArduPilot answers with `INVALID_SEQUENCE`; the vehicle asks
  again by itself anyway.
- Why not: the vehicle drives the dialogue.

### Count attempts of 1.5 s each, with #153 retrying a read refused as `DENIED`
- Pros: no answer to the count shows after 4.5 s instead of 12 s.
- Cons: a count that arrived keeps the vehicle receiving for 8 s after it; the read that says what the vehicle holds
  must then tell a `DENIED` for this reason from one for another GCS's upload, and the next upload can meet the late
  `OPERATION_CANCELLED`.
- Why not: ending after the vehicle keeps one rule for every result.

### Take a clear's first refusal as final
- Pros: a refused clear is reported at once, 16 ms after it is sent instead of 1.5 s.
- Cons: a late `ERROR` to an item sent twice reads as the clear's refusal while the vehicle clears; the operator is
  told a partial mission may be on board when there is none.
- Why not: the clear's own `ACCEPTED` must win over any answer that came before it.

### Send the clear again after a refusal, before its last attempt
- Pros: a stale refusal is followed by a fresh exchange; ArduPilot's real refusals (armed with the mission running,
  another system uploading) repeat.
- Cons: a refusal answered at once triples the clears sent, and an `ACCEPTED` of the first one can then answer the
  second, so the attempts no longer say which clear was answered.
- Why not: waiting within the attempt reaches the same answer with one clear.

### Outwait before the clear on every end
- Pros: no late answer of the upload can come once the clear is sent.
- Cons: a refused item or `OPERATION_CANCELLED` ends a vehicle that already stopped receiving, so the outwait adds
  9 s for an `ERROR` that may never come; the race is bounded by the round trip, not by the vehicle's 8 s.
- Why not: the attempt's own wait covers the round trip at no extra cost.

### Treat a partial mission as a known limit only
- Pros: no new protocol code.
- Cons: AUTO selected on the transmitter flies the partial mission, which may end without RTL or LAND and hold items
  of an earlier mission judged against another home.
- Why not: it stays the fallback when the clear fails, not the plan.

### Read the mission again every 30 s while disarmed
- Pros: another GCS's change shows by itself.
- Cons: up to 161 requests each time on a link shared with telemetry and commands, and the mission can still change
  between the last read and the start.
- Why not: only a read close to the start protects it, and `readAgain()` gives that.

### Read the mission only when the start is confirmed
- Pros: another GCS has only the read's own time, 0.25 s for 7 items, to change the mission unseen, not up to 10 s.
- Cons: with 160 items the slide must end within 4.5 s of the arm, the checklist included, or the vehicle disarms during
  the read; a slide confirmed in time then ends as not armed.
- Why not: the operator would be pressed to confirm without reading the checklist. Reading on the arm leaves the slide
  until 9.8 s, whatever the route's length (SITL, #159).

### Set the current item to 1 before the start
- Pros: a mission resumed elsewhere starts at item 1 instead of being refused.
- Cons: one more command before a take off, with its own answer and late window; another GCS can still set the current
  item between the two.
- Why not: a fresh MISSION_CURRENT at item 0 or 1 checked under the lock is the positive sign, and costs no command.

### Read `MIS_RESTART` and start only when it is 1
- Pros: ArduCopter then always starts at item 1.
- Cons: 0 is the default, so most vehicles could never start a route from the app; the parameter can change after it
  is read.
- Why not: the MISSION_CURRENT gate covers both values.

## Consequences

- Positive: every upload ends in one result the operator can read, with what the vehicle may hold; the GCS never
  gives up before the vehicle's own timeout, and by 1 s at most after it.
- Negative / costs we accept: an upload cut by a lost uplink takes 9 s to end, 12 s when no count was answered; a lost
  final `ACCEPTED` ends as no answer while the vehicle holds the whole route, so the mission is read back (#153); a
  stale error ACK from another upload of this GCS can reject a new one; without an active signing key the ACK is
  unsigned (`docs/security.md`, N-2), so a forged one from the pinned route can fake a result; a failed upload also
  removes the previous mission, and the operator is told; a cleared failure takes up to 4.5 s more. The clear's ACK
  names no request either: one answering after the clear's last attempt could reach the next upload, as an `ERROR` that
  rejects it or as an `ACCEPTED` of `mission_type` 0 that, arriving after its last item, reads as its success. No upload
  starts for 1.5 s after a clear without answer, and an `ACCEPTED` before the last item is sent is never taken; a later
  one is covered only because the mission is read back before a flight (#153, #155).
- Costs of the read-back: another GCS's change is not seen until the next read; one made between two requests, by a
  whole upload or a partial write, that leaves at least the items still to be asked for is not seen either and leaves a
  read mixed from both missions, since the vehicle sends a new count only for a seq past its end. Asking for the count
  again after the last item would only see a growth, and was left out because the mission is read again at most 10 s
  before a start (#155, #159). An altitude under 2 cm from the route's can read as equal (the cut, then ±1 cm); MISSION_COUNT and
  MISSION_ITEM_INT are unsigned without an active key, so forged ones can fake a match.
- Costs of the start: **a mission another GCS changes between the read and the start, up to 10 s, is started and shown
  as the route** (#159, SITL: QGroundControl 5.0.8 changed an altitude from 20 to 25 m after the arm, and the vehicle
  flew it). MISSION_CURRENT has a `mission_id` for this, but ArduPilot does not fill it (`send_mission_current`;
  absent from all 1 660 captured from 4.8.0-dev), and its `total` only shows a change of length. The gates hold when
  the command leaves, so another GCS can also change the mission or the current item during its round trip; a start
  without answer may have worked, and the HEARTBEAT's mode says so (ADR 0008); a route of 160 items over a link much
  slower than SITL's cannot be read within 10 s and is not started; MISSION_CURRENT is unsigned without an active
  key, so a forged one can fake item 1.
- Follow-ups: with an active key, signing authenticates the mission messages and the start's answer (ADR 0012).
