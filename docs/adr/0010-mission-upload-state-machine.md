# 0010. Upload a route as a state machine the vehicle drives

- Status: Proposed
- Date: 2026-11-28
- Issue: #151, #165 (the clear), #152 (the sender)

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
  unsigned until v0.6, never hold it open.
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

## Consequences

- Positive: every upload ends in one result the operator can read, with what the vehicle may hold; the GCS never
  gives up before the vehicle's own timeout, and by 1 s at most after it.
- Negative / costs we accept: an upload cut by a lost uplink takes 9 s to end, 12 s when no count was answered; a
  lost final `ACCEPTED` ends as no answer while the vehicle holds the whole route, so the mission is read back
  (#153); a stale error ACK from another upload of this GCS can reject a new one; the ACK is unsigned until v0.6
  (`docs/security.md`, N-2), so a forged one from the pinned route can fake a result; a failed upload also removes the
  previous mission, and the operator is told; a cleared failure takes up to 4.5 s more. The clear's ACK names no
  request either: one answering after the clear's last attempt could reach the next upload, as an `ERROR` that
  rejects it or as an `ACCEPTED` of `mission_type` 0 that, arriving after its last item, reads as its success. No
  upload starts for 1.5 s after a clear without answer, and an `ACCEPTED` before the last item is sent is never taken;
  a later one is covered only because the mission is read back before a flight (#153, #155).
- Follow-ups: reading the mission back and refusing a start on a mission that is not the route (#153, #155).
