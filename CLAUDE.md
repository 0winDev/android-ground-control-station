# CLAUDE.md

Source of truth for how AI assistants (Claude Code and any other) work in this repository.
`AGENTS.md` points here. The workflow itself is in [`CONTRIBUTING.md`](CONTRIBUTING.md).

## Project

GCS (Ground Control Station) is an Android app that acts as a ground control station for ArduPilot
drones over **MAVLink v2 on UDP**: real-time telemetry, a map, and automatic routes (waypoint
missions the drone flies on its own). It is a portfolio project aimed at defense and aerospace
companies, built to be defended line by line in an interview.

- **Product view:** an operator plans and supervises automatic flights from a tablet. Not a
  joystick: manual piloting stays on the physical transmitter.
- **Stack:** Kotlin, Jetpack Compose + Material 3, Coroutines/Flow/StateFlow, Hilt, MVVM + Clean
  Architecture, multi-module, Gradle Kotlin DSL + version catalog + `build-logic` convention plugins,
  MapLibre Compose (v0.3), Room 3 in `:data:route` only (v0.5, ADR 0011).
- **Target:** ArduPilot (ArduCopter) only until v1.0, developed and tested exclusively against
  ArduPilot SITL, with QGroundControl as the reference.
- **Educational project, not for real operations.** "Inspired by" sector practices (DO-178C-style
  traceability, MASVS), never "compliant with".
- Package `com.owindev.gcs`, minSdk 26, JDK 21 toolchain.

Roadmap and status: README. Requirements: `docs/requirements.md`. Decisions: `docs/adr/`.
Security checklist: `docs/security.md`.

## Non-negotiable rules

1. **The MAVLink codec (`:core:mavlink`) is built test-first.** Every change to framing, CRC,
   parsing or signing starts with red tests from real packets captured from ArduPilot SITL; the
   implementation follows until they pass; the `mavlink-reviewer` agent reviews it against the
   official specification; and nothing is merged until every line has been reviewed and can be
   explained.
2. **`:core:mavlink` is pure Kotlin (JVM)**: no Android dependencies, no external MAVLink library.
   `verifyModuleGraph` enforces it.
3. **Never invent** MAVLink message fields, IDs, enums, CRC_EXTRA values, ArduPilot parameters or
   library versions. Check the official docs (mavlink.io, `common.xml`, ArduPilot docs, Maven
   Central / Google Maven / Gradle Plugin Portal) and cite them. If you cannot verify, ask.
   ArduPilot's behaviour comes from its code (the vehicle's override, not a base class or the XML alone) and is
   confirmed in SITL before anything relies on it (#39, #41, #42, #100, #101, #102, #104, #112).
4. Only the `common`-dialect messages the current phase needs — never generate the whole dialect.
5. **No dependencies before their phase** (no MapLibre before v0.3, no Room before v0.5, …), and Room only in
   `:data:route` (ADR 0011).
6. **Everything in the repo is in English** — code, comments, docs, ADRs, requirements, issues, PRs,
   commits — and carries **no "Generated with Claude Code" footer** or AI co-author trailer.
   Conversation with the owner is in Spanish.
7. **GitHub actions need the owner's OK first**: show exactly what will be created or changed
   (labels, milestones, issues, repository settings) and wait. **Never merge a PR.**
8. Never commit secrets: the MAVLink signing key lives in Android Keystore-protected storage, never in
   code, resources, logs or the repo.

## How each piece is built

| Piece | How | Why |
|---|---|---|
| Gradle, modules, CI, detekt, Compose UI | Reviewed in the PR | Already mastered in a previous project |
| MAVLink codec (framing, CRC, parsing, signing) | Test-first from SITL captures, `mavlink-reviewer` review, **every line reviewed and explained** | The core of the interview |
| Mission upload state machine | The state diagram is drawn first; the code follows it | Must be drawable on a whiteboard |
| Geo math (distances, bearings, MGRS) | Every formula is explained with its source in the PR | Learn just enough georeferencing |
| README, ADRs, diagrams | Each ADR records context, decision and consequences, and is reviewed in its PR | Every decision must be defensible |

**Control rule:** a PR that cannot be explained without looking at it is not merged.

## Architecture

```
:app ──► everything (Hilt wiring, navigation)
:feature:{hud,map,mission} ──► :core:domain, :core:designsystem
:data:vehicle ──► :core:domain, :core:mavlink, :core:transport
:data:route ──► :core:domain (Room, ADR 0011)
:data:cot ──► :core:domain, :core:transport (Cursor on Target output, never the codec, ADR 0013)
:core:domain, :core:mavlink, :core:transport, :core:designsystem ──► nothing
:core:testing ──► test-only helper, used as testImplementation
```

- **Features never talk to the codec or the network**, not even transitively. They read state from
  `:core:domain` interfaces, implemented by `:data:vehicle` and bound in `:app` with Hilt.
- **`:core:domain` (pure Kotlin)** holds domain models, repository interfaces and the
  safety-critical rules: mission validation, pre-flight checks, geo math, data staleness.
- **`:data:vehicle`** maps MAVLink ↔ domain, keeps vehicle state **indexed by system ID (sysid)**
  from the start, runs the link watchdog, command retries and the mission protocol.
- UI state is exposed as an **immutable `StateFlow`**; **no protocol logic in ViewModels**.
- Dangerous commands (arm, takeoff, mission change in flight) always need explicit confirmation.
- A safety gate opens only on a fresh positive sign with its own time bound, never on a missing warning or a display
  threshold; a sign that does not come is asked for again. Anything held (a state, an acknowledgement, an alert) ends
  on its own, and a held alert can still get worse (#29, #31, #53, #102, #112).
- Module rules are enforced by `./gradlew verifyModuleGraph`. Details: `android-modularization` skill.

## Workflow summary

Full version in [`CONTRIBUTING.md`](CONTRIBUTING.md).

1. Each roadmap phase = milestone + epic; child issues ordered by risk (protocol and safety → data →
   UI), created with `new-phase` / `/create-issue`, with REQ-xxx, the phase "done when" and known
   pitfalls.
2. Branch `feature/<issue>-<slug>` or `fix/<issue>-<slug>` from an up-to-date `origin/main`
   (`git fetch origin` first).
3. Start every issue with `/start-issue <n>` (checks, summary, assignment, branch, required reading,
   plan); get the plan approved before writing code.
4. `codec-review` issues: red tests from SITL captures → implementation → `mavlink-reviewer`
   review → line-by-line review.
5. Verify: `./gradlew ktlintCheck detekt verifyModuleGraph lintDebug test assembleDebug`; SITL vs
   QGroundControl (`sitl-verify`) for protocol/telemetry/commands; `safety-reviewer` for failsafe,
   commands, missions or signing; always update the REQ → test matrix. Launch the built APK before SITL or a device
   check: a green `assembleDebug` can ship without a ViewModel's Hilt factory (#89, #102, #107).
6. Commit with `/smart-commit`: Conventional Commits `feat|fix|refactor|test|docs|build|ci|chore`,
   one concept per commit, `(#<issue>)` at the end.
7. PR with the template, title without prefix, only true checkboxes, milestone, labels (phase, type, areas) and the
   owner as assignee; CI green; merge commit by the owner only.
8. After each issue: add lessons learned below, pick the next issue in the epic's order. After each
   phase: tag `vX.Y`, GitHub Release, README status.

## Agents and skills

- Agents: `mavlink-reviewer`, `safety-reviewer`, `pr-review-resolver`, `flaky-test-debugger`,
  `module-cleaner`, `crash-investigator`.
- Commands: `/start-issue`, `/create-issue`, `/smart-commit`.
- Project skills: `new-phase`, `adr`, `sitl-verify`, `android-feature`, `android-modularization`,
  `android-hilt`, `android-mvi`, `android-tests`, `android-typed-errors`, `compose-ui`,
  `android-cli`, `navigation-3` (ADR 0007). Generic third-party skills are not part of the
  repository.

## Kotlin and Android standards

- Kotlin only; Compose for UI; Gradle Kotlin DSL; version catalog (`gradle/libs.versions.toml`);
  no Groovy.
- Module build files apply `gcs.*` convention plugins and declare only their own dependencies.
- Prefer immutable data and `val`; `data class` where it fits the domain; small, focused classes;
  composition over inheritance; explicitness over magic; no unnecessary abstractions.
- Constructor injection. Pure JVM modules have no DI annotations; they are provided from
  `:data:vehicle`/`:app` Hilt modules.
- Coroutines and Flow for async work; explicit dispatchers (`Dispatchers.IO` for sockets); structured
  concurrency; always rethrow `CancellationException`; no blocking calls on the main thread.
- Expected failures are sealed types; the parser never throws on input (see `android-typed-errors`).
- Inject clocks for anything time-based (watchdog, staleness, retries) so it is testable.
- Avoid allocations in hot paths (packet receive/parse loop).
- No deprecated Android APIs.
- User-facing strings in `values/` (English) and `values-es/` (Spanish).

## Code style

- Max line length 120; ktlint and detekt must be clean (`ktlintFormat` fixes formatting).
- Meaningful names; short functions; multiline formatting when a call or constructor has more than
  one argument.
- Extract repeated literals to named constants; no magic numbers in protocol or safety code.

## Comments and documentation

Write as little as the reader needs, once.

**Code**
- The code explains itself: clear names and small functions before comments.
- Comment only what the code cannot say: a non-obvious reason, a spec citation, a known pitfall. No comments that
  restate the line, narrate steps, or tell history or changes.
- KDoc only on public APIs of `:core:*` modules, in one or two sentences: what it does and what it guarantees. Do not
  repeat the name or obvious parameters.
- Tests: the name explains the case; no comments inside unless there is a real pitfall.

**Documentation**
- PR description: what changes, why, and how it was verified; about 15 lines at most. No review chronicle, no tables
  of everything.
- Commits: subject, plus a short body only when the reason is not obvious.
- ADR: one page (context, decision, consequences).
- Fixture README: one table (file, origin, what it proves), no prose.
- Requirements matrix: one line per row.
- Lessons learned: only what prevents a future mistake, one line each.

## Testing rules

Stack: JUnit 5, MockK, Kluent, Turbine, `kotlinx-coroutines-test`, helpers from `:core:testing`.
No Robolectric. Details and examples: `android-tests` skill.

**Naming and structure**
- Names in backticks following `GIVEN ... WHEN ... THEN ...`; those words appear only in the name.
- The body has exactly 3 implicit blocks (given, when, then) separated by one blank line each; no
  other blank lines, no block comments.
- The WHEN block assigns its result to a variable (`val result = ...`); no inline assertions. For
  suspend calls: `val deferred = async(start = CoroutineStart.UNDISPATCHED) { ... }` then
  `val result = deferred.await()`. Don't create `val result` if it is never used.
- Every test covering a requirement has `@Tag("REQ-xxx")`.

**SUT and setup**
- The SUT is a `lateinit var` placed right before `@BeforeEach`, with a simplified name
  (`FooUseCase` → `useCase`, `FooRepository` → `repository`, `FooViewModel` → `viewModel`).
- Every test class has a minimal `@BeforeEach` that builds the SUT; no test-specific stubbing there.
- ViewModel tests register `MainDispatcherExtension` from `:core:testing`.

**MockK**
- Typed declarations: `val transport: UdpTransport = mockk()`, `val captured: CapturingSlot<Foo> = slot()`;
  never `mockk<Foo>()` or `slot<Foo>()`.
- No `relaxed = true`; avoid `relaxedMockk()`.
- `every`/`coEvery` for stubbing; `just runs` (`import io.mockk.Runs as runs`), never `just Runs` or
  `returns Unit`.
- Verification only with `verifyOnce`, `verifyNever`, `coVerifyOnce`, `coVerifyNever` from
  `:core:testing`: never plain `verify`/`coVerify`, `verify(exactly = n)` or `wasNot Called`; never
  declare local helpers with those names.
- Verification blocks are multiline, without blank lines; group positive checks in one `verifyOnce`
  and negative ones in one `verifyNever`; never leave a `verifyNever` block empty.

**Data**
- Deterministic test data (fixed seeds for random/fuzz tests); repeated values extracted to `val`s;
  explicit expected values; private builders at the end of the file.
- Codec tests use real captured SITL packets from `src/test/resources` (`readFixture`); expected
  values come from a reference decoder, never from the implementation.
- `()` instead of `.invoke()`. For boolean pairs, write the enabled case first.

**Mutation checks**
- A test guarding a rule is proven by a mutation of that rule failing it, one condition at a time; read the build
  output, since a mutant that does not compile or a cached task looks like a survivor. A test reading a source file
  declares it as a task input (#68, #71, #74, #98, #99, #104, #139, #143). Procedure: `android-tests`.

## Lessons learned

What surprised us and what to do differently, by topic. After each issue, add a line under its topic or append
the issue number to an existing one. A lesson that repeats becomes a rule above or a skill section and leaves this list.

**Protocol and XML**
- Messages hide in includes (HEARTBEAT in `minimal.xml`, GLOBAL_POSITION_INT in `standard.xml`): search all (#8, #37).
- Extension fields keep XML order on the wire; only base fields are sorted by size (#35).
- Zero-fill cannot give a field's "invalid" value, and a field may have two: read each `invalid` (#35, #38).
- Truncation cuts bytes, not fields, and never HEARTBEAT: CRC over the wire bytes, then zero-fill (#5, #10, #37, #149).
- A uint64 extension below 2⁵⁶ always truncates: a full-length fixture needs its top byte non-zero (#66).
- A UDP send that succeeds proves nothing reached the vehicle: only an answer does (#29).
- ArduPilot keeps rates per channel, streams only to a TCP channel it hears and forgets them on reboot (#36, #41).
- An ArduPilot reboot never goes LOST: detect it from `time_boot_ms` going back, then request the streams (#69).
- ArduPilot sends HOME_POSITION unasked only when it sets or moves home, at a requested rate once set: never before (#69, #150).
- An OEM battery manager kills a foreground service holding a wake lock: test on the real device's defaults (#28).
- Battery optimisation is every stock app's default: a caution on it fires everywhere; measure a signal first (#28).
- A restricted app's foreground service loses the foreground once hidden: start it again on every app start (#28).
- Rejecting a value never erases state: drop the frame; compare ±π as float32 and integers with `in` (#49).
- ArduPilot cuts a `PreArm:` format at 50 bytes before its arguments: a fixed text never comes in chunks (#100).
- An enable parameter hides its group from the list, not from a request by name: test a source's claim in SITL (#101).
- ArduPilot 4.7 replaced `ARMING_CHECK` with `ARMING_SKIPCHK` (checks to skip, -1 all): ask the vehicle for each name (#102).
- A PARAM_VALUE names no target and comes unrequested too: it never proves the vehicle heard this GCS (#102, #205).
- ArduPilot's reason for refusing an arm comes as STATUSTEXT, never in the COMMAND_ACK (#104).
- ArduPilot asks for uploaded mission items with the deprecated MISSION_REQUEST by default (`GCS_config.h`): decode it (#148).
- pymavlink 2.4.50's bundled XML lacks newer extensions (`opaque_id`): use a `mavgen` dialect from master (#148, #149).
- ArduCopter on the ground takes off in AUTO only after `MAV_CMD_MISSION_START`: a mode change disarms after 10 s (#149).
- ArduPilot's MISSION_CURRENT has `mission_mode` 0 outside AUTO (never 2) and no plan ids: read the sender (#149).
- ArduCopter's MISSION_CURRENT says ACTIVE, mode 1, item 1 in AUTO on the ground with no start, even disarmed: no sign of flight (#155).
- ArduCopter moves home to where it arms unless a `MAV_CMD_DO_SET_HOME` locked it: a test moving home locks it for the next (#155).
- MISSION_ITEM_REACHED goes once per item and a channel keeps only the last: progress comes from MISSION_CURRENT (#149).
- A mission area holds (size − 4) / 15 commands, home included, and a larger MISSION_COUNT gets NO_SPACE: SITL holds 650 (#150).
- ArduPilot 4.8 renamed `RTL_ALT` (cm) to `RTL_ALT_M` (m): a parameter's name and unit come from the vehicle's version (#150).
- ArduPilot cuts its mission at an accepted MISSION_COUNT: a failed upload leaves new items over old, never the old mission (#151).
- ArduPilot answers an item it did not ask for with INVALID_SEQUENCE and goes on: an upload never ends on it (#151).
- ArduPilot ignores a GCS's MISSION_ACK and refuses a download while receiving: outwait its 8 s before a result (#151).
- An item sent twice after a refusal draws a late ERROR for the mission: a clear's refusal waits for an ACCEPTED (#165).
- ArduPilot refuses a clear during another system's upload with DENIED, then ERROR: keep the first refusal (#165).
- Receiving a mission, ArduCopter sends ON_GROUND at 1 Hz and home every 4 s: gate the items on HEARTBEAT (#152).
- An uplink cut mid-upload ends as the vehicle's OPERATION_CANCELLED over the live downlink, not as no answer (#152).
- ArduPilot answers a download with DENIED while another channel uploads, then with the count: note it, never fail on it (#153).
- ArduPilot's signing clock is per channel and does not run by itself, GPS or not: a GCS that opens can find it over a minute behind (#205).
- A key set puts ArduPilot's signing clock a minute ahead, and each boot another: after one it was 85 s ahead and ignored a station that signed with its own time (#206).
- ArduPilot signs one frame some 10 µs behind the last when it gets a key: one replay rejected at an activation is no attack (#211).
- One wrong checksum in 256 has a CRC_EXTRA that fits: work one out only for a frame whose signature verified (#208).
- ArduPilot forwards Mission Planner's signed TIMESYNC to the app, up to 100 s behind its own clock: a TOO_OLD from system 0 after a key is no attack (#214).
- ArduCopter's GCS failsafe is fed only by HEARTBEAT, RC_CHANNELS_OVERRIDE and MANUAL_CONTROL: no other frame holds it off (#205).
- SITL's GPS sends `alt_ellipsoid` equal to `alt`, and ArduPilot sends 0 when unknown: SITL never proves an ellipsoid height (#234).
- ATAK greys a marker 1.5 × (`stale` − `start`) after the last event arrives, whatever the clocks say: set the validity, not the hour (#234).

**Test data and references**
- Edge-case frames, expected LENs and MGRS letters come from pymavlink and reference tools, not by hand (#9, #37, #40).
- Decode every reused fixture with pymavlink and list the existing captures before planning a new one (#35, #38).
- A log may hold a message only as MAVLink 1 (Mission Planner's parameter download): count its MAVLink 2 frames (#97, #53).
- A false start marker with a plausible header holds the parser: noise tests must keep the stream going (#9).
- Adding a message breaks tests that borrowed it as "unknown": borrow one the roadmap will never decode (#37).
- Kluent compares maps in iteration order: sort both sides (#10).
- pymavlink drops all a corrupted LEN claims, our parser only the marker: it proves a frame invalid, no more (#67).
- pymavlink 2.4.50 hands out an unknown message ID without checking its signature, and moves a stream's time before it checks: use `check_signature` and the C code (#206).
- The relay's .tlog holds MAVLink 1 records too: a reader skips a 0xFE frame by its own length, or stops there (#214).
- A reader without checksums anchors its plausibility window on two consecutive records, never one (#68).
- Count a stream's messages, not only its gaps: one that stops leaves no gap between those counted (#28).
- A capture's .tlog holds only what the vehicle sent: keep its AUTOPILOT_VERSION and raw counts in a file beside it (#112).
- Real frames share values (QGroundControl targets 1/1): derive one with every field distinct, a uint32 ≥ 2³¹, for each side (#148).
- MGRS reference points stay 1 cm off a 1 m boundary; GEOTRANS and GeoConvert disagree at exactly 84°N (#40).
- A test that builds its input from the limit it guards moves with it: write the limit there as a literal (#150).
- Radii of curvature at one end of a 500 m line are 2 cm off at 70°: take them at the mean latitude (#150).

**Flow and time**
- A `SharedFlow` with replay hands old messages over as new: messages go without replay, state in a `StateFlow` (#11).
- `stateIn` keeps its last value and evaluates nothing unobserved: time rules never depend on observers (#11, #13, #41).
- A `StateFlow` conflates a status set and replaced at once: use a `Channel`, and never test with `take(n)` (#31, #36).
- In virtual time a timeout and an answer due together race: keep test timings off each other's edges (#36).
- `try/catch` around `collect` catches what `emit` throws downstream: catch the upstream with `.catch` (#25).
- `shareIn` does not hand upstream crashes to subscribers: such a test needs its own scope with a handler (#25).
- One event can show on several messages: detect a reboot once per system (#69).
- Anything waiting for an answer reopens a closed socket: gate background sends on "the link is listened to" (#39).
- A 1 Hz loop misses a LOST shorter than its period: reset on the watchdog's transition, not on a poll (#29).
- Set a mark and clear it in the same coroutine, or an answer applied first leaves the mark forever (#29).
- Compare a new state with the published one, not a fresh copy, or a vehicle's first change is never published (#100).
- A consumer started lazily starts from the producer's first state, never its current one (#71).
- A clock followed after it started running is anchored on its position, or time jumps ahead then freezes (#71).
- A value passed into a Navigation 3 entry never changes: read the palette and changing state inside the screen (#61).
- A camera move restarted at 5 Hz never moves the camera: follow with one conflated loop (#73).
- Ages shown side by side need one clock and one rounding, or the banner says 116 s and the panel 117 s (#73).
- An activity-scoped `Eagerly` collector keeps the link alive in the background: use `repeatOnLifecycle` (#74).
- A blocking read ignores cancellation: close its stream on cancel, or a stalled provider holds the lock (#74).
- A fake transport that never suspends hides `withContext`'s cancellation on return: make it suspend (#98).
- A start on a transition misses the stop that comes after it: start a service by level, not by edge (#28).
- A counter moved twice per change lies between the two: compare what a change shows with the value before it (#104).
- A `StateFlow` collector misses a value replaced at once, and virtual time hides a race: hook the gap the race opens (#153).
- A save that ends late writes on whatever is open by then: give each document its own state and capture it at the call (#157).
- A `combine` put before another makes its side a step late, and a sheet opened meanwhile is dropped: join extras last (#159).
- Publish a state after what its buttons need is set, or a stop pressed at once finds nothing to stop (#158).

**Safety review**
- Whatever is kept per system ID grows with made-up IDs: keep history (the trail) for the active vehicle only (#72).
- What an ACK resets must also reset on the HEARTBEAT: an arm may be unanswered, or be the transmitter's (#159).
- A live vehicle erased from the state reads as "none": the background link ends and a replay may start; leave it LOST (#211).
- An occurrence id fixes the repository's race, not the screen's: a banner swapping under a finger needs a guard (#56).
- A threshold set is no failsafe armed: read every condition the vehicle's code checks before it acts (#101).
- A clear and the text it closes can arrive together: apply the clear last, it is the newer (#100).
- A hidden button still gets a tap drawn a frame earlier: check the rule again when the action runs (#74).
- `draggable` reports a cancelled gesture as a stop: a confirm must tell them apart with `detectHorizontalDragGestures` (#103).
- What anybody on the network can trigger goes below the warnings that stop a dangerous action, or one frame pushes them off a phone (#212).
- A key checked in the control lags recomposition by a frame: hand the slide's key back and let the sender compare it (#103).
- Retention's "keep the newest" picks the file being added: name the one kept before adding it (#74).
- A close and the next log in one writer queue lose no frame; a gap between them would, until the next HEARTBEAT (#89).
- Log no recording names or exception messages: an imported file carries the name the operator picked (#74).
- A field added to a type reaches every log that prints the type whole: search its `toString` users first (#158).
- A class without `toString` prints its `hashCode`: one made from a secret prints a hash of it (#245).
- A request kept after its sheet hid comes back when its command does: drop it the first time it cannot show (#104).
- NaN fails every comparison: write a limit as what is allowed (`in`, `<=`), so NaN and ±∞ fall outside (#150).
- A read-back asks the moment an upload ends: a window after an upload is never free of mission traffic (#228).
- A late window lasts while its exchange listens, and a new session stops it: a hold that must outlast it runs on its own timer (#242).
- `SharedPreferences.apply()` can lose an "off" to a process death: write what must stay off with `commit` (#235).
- A `DatagramSocket` has broadcast on by default: turn it off where only one host may receive (#235).
- A clear of `mission_type` 255 also removes the fence and rally points: name the mission, 0, and test that it does (#165).
- A stop during a transfer comes before its clear, 9 s later: a clear's own gate checks the key too (#152).
- `KeyStore.containsAlias` says false when Keystore fails: ask with `getKey`, which throws from API 31 (#209).
- An atomic move can be undone by a power cut until its folder is synced too (#209).
- Before deleting the last sign of a protected state, leave another: a retry that fails there reads as "never protected" (#209).

**SITL and QGroundControl**
- Mission Planner's simulator on Windows is enough; QGroundControl connects to SITL directly on TCP 5762 (#5).
- The simulator updates itself: query AUTOPILOT_VERSION each session, record it with every capture (#5, #39, #41, #29, #149).
- Changing `BATT_CAPACITY` does not recharge the battery: relaunch the simulator (#56).
- Check QGroundControl's UI in the installed version's docs and compare values with its MAVLink Inspector (#42).
- Measure timings in SITL before documenting them: API 36 blocks a background app's network after about 5 s (#14).
- In airplane mode the emulator's bound UDP socket never fails: a transport failure cannot be reproduced there (#25).
- A SITL TCP port can stay silent for a whole session: count raw bytes on it first (#70).
- Mission Planner's simulator never drains with `SIM_BATT_CAP_AH` 0: step `SIM_BATT_VOLTAGE` down instead (#53).
- ArduCopter checks the GPS before arming only in a mode that needs position: fail it in LOITER, not STABILIZE (#100).
- Check the map in flight, moving, not only hovering: a camera bug showed only at 10 m/s (#73).
- Other GCSs' HEARTBEATs keep the GCS failsafe off: check that the app's own HEARTBEAT stops instead (#74).
- ColorOS refuses `pm grant` from adb, and Android 13 never lets a foreground notification be dismissed (#28).
- ColorOS names battery settings its own way ("allow background activity"): a fix in the UI names both (#28).
- A receiver's own app passes its permission: prove the guard from another UID or by the installed manifest (#98).
- To capture what QGroundControl sends, point the relay's `--app` at its UDP 14550 and turn its TCP link off (#148).
- QGroundControl 5.0.8 clears the vehicle only from Plan > File > Vehicle > Clear; other clears empty the editor (#165).
- Inject link loss at random, never periodically: a 1 s period locks onto 1 Hz HEARTBEATs and requests (#152).
- A reader of a growing .tlog can stop at a partial record, then match an old one: filter by its own start (#152).
- QGroundControl 5.0.8 moves positions by 1e-7° when it uploads a downloaded mission, and its TCP link stays down after a reboot (#153).
- QGroundControl 5.0.8's change to AUTO on the ground took off where pymavlink's bare mode change did not: test a claim with pymavlink (#155).
- ArduPilot leaves MISSION_CURRENT's `mission_id` out: another GCS's change after a read shows only in the next read (#159).
- ArduCopter disarms 10 s after an arm on the ground: what a start waits for runs from the arm, not from the slide (#159).
- ArduCopter stays in AUTO after a route and refuses to arm there (`Auto mode not armable`): set STABILIZE before a second flight (#159).
- With a signing key on the vehicle, Mission Planner without it says "no heartbeat" even on 5760: that is no failure (#205).
- By its code, QGroundControl 5.0.8 signs no TCP or UDP link on a PC on Ethernet, and its "Send to Vehicle" then sends a zero key (#205).
- The SITL process ends when the client on TCP 5760 leaves after a reboot: keep one connected for the whole session (#205, #206).
- ArduPilot forwards no HEARTBEAT to a channel where it already hears the same system and component: give each SITL client its own (#206).
- QGroundControl 5.0.8's "Signing: On/Off" tells of its own signing, not the vehicle's: judge the vehicle's frames with pymavlink (#212).
- pymavlink packs MAVLink 1 unless `MAVLINK20=1` is set before its import: a forged flood must be MAVLink 2 to be judged at all (#212).
- To time a failsafe against what the app sends, let another signed 255 station hold it off until a known second (#211).
- `adb am start` after a `force-stop` can bring back a dead task kept by a permission dialog, with no process: start with `-f 0x10008000` and check `pidof` before measuring (#235).
- Dropped commands turn the uplink red, and the pre-flight then vetoes an arm: start dropping just before the arm (#242).
- With the phone's location off, ATAK still shows its last position, and a marker's card its distance and bearing from it: cut both out before looking at a capture (#237).
- A screenshot over Wi-Fi takes up to 1.8 s: time a change of colour on the phone itself, reading one pixel of raw `screencap` (#237).

**Emulator, Windows and tooling**
- `adb emu redir` rules die with the emulator and stale ones keep feeding it: run `adb emu redir list` first (#13, #14).
- Android 17 drops a UDP socket's datagrams without `ACCESS_LOCAL_NETWORK`, 10.0.2.2 included, with no error: read the permission, never wait for EPERM (#232).
- Revoking `ACCESS_LOCAL_NETWORK` kills the app: a live link never sees the denial, only the next start does (#232).
- Name the emulator before changing it (`adb -s <serial> emu avd name`): an install failing for space may be the wrong one (#101).
- QGroundControl's UDP AutoConnect holds host port 14550: redirect a free port; find holders with `netstat -ano` (#6).
- The emulator's clock can run seconds behind the host: match logcat to the relay log by events (#39).
- On Windows `NUL` claims to be a terminal and Python writes CRLF unless `newline="\n"` (#14, #56).
- `py -I` hides the user's site-packages, pymavlink included: run the repo's SITL tools without it (#100).
- ktlint and detekt skip KDoc line length: check it by hand (#35).
- detekt measures tests too: a `when` over message types that grows with the codec becomes a table (#112).
- Lint's ExperimentalDetector crashes on a fun-interface lambda held or returned: use a class or a reference (#99, #102).
- A reboot can leave an uncommitted file all NUL bytes: rebuild it from the session's edits, check it by bytecode (#89).
- PowerShell's `>` re-encodes binary output: pull a device file with bash or `adb pull`, never `exec-out ... >` there (#89).
- Claude Code's auto mode silently denies edits under `.claude/`: leave auto mode for those (#8).
- On Windows `@TempDir` cannot delete a file left open: close what the SUT opened in `@AfterEach` (#70).
- CI calls each module's `koverVerify` by name, never `check`: a module with a new minimum is added there (#63).
- Logic-free types in `:core:domain` sink its Kover ratio: exclude them by name, and drop one that gains logic (#98).
- On Windows `File.canonicalFile` does not resolve symbolic links: check a path's folder with `toRealPath()` (#71).
- Never reflow KDoc by script: it merges lists and rewraps untouched paragraphs (#71).
- Write invisible characters as `\uXXXX`: written raw they vanish from review, and ktlint emptied a raw BOM (#107).
- MapLibre ignores the system proxy: test no network with a build pointing the style at an unreachable host (#73).
- MapLibre draws no overlay before a style is presented: start the map on an offline style (#73).
- A night map is the day style recoloured; OpenFreeMap answers 403 to a script without a User-Agent (#73).
- MapLibre places overlay markers in real time, at (0, 0) first: the test clock does not wait, so wait for the place (#157).
- A power cut corrupts Gradle's build cache: rerun with `--rerun-tasks` before believing an odd failure (#157).
- A gate run in the background returns Gradle's exit code, never that of the last `grep` (#157).
- A list row can be taller than the phone's list: bring the refused field into sight, not its row (#157).
- Under LINK LOST a 360 × 640 dp phone has room for one slim line of banner: measure its whole surface on a device, not its text (#159).
- A line above the telemetry pushes it off a phone, and more height for the panel puts a banner over the vehicle: put it below, and test with the command bar, on its side and at font scale 1.3 (#236).
- A chip more wraps the phone's status bar and pushes LINK LOST over the vehicle: run `LinkLostPhoneTest` with its longest text (#212).
- `uiautomator dump` prints nothing while telemetry moves the screen: crop a `screencap` instead (#212).
- The emulator's Backup Manager is off: enable it, select the local transport, back up, then wipe and select the old transport again (#214).
- The emulator's clipboard sharing sets every copy again as "host clipboard" within milliseconds: test a clipboard rule on a device (#213).
- A screen holding MapLibre content needs `@UiComposable`, or callers get MapLibre's applier (#73).
- Never `--no-verify` a split commit: the hooks check the files as staged (#73).
- A mutant whose pattern ktlint rewrapped never applies: a mutation script reports every pattern it did not find (#151).
- A Windows `subprocess` timeout waits on grandchildren's pipes: kill a mutant's tree with `taskkill /T` (#165, #152).
- A mutation script stops when its baseline fails: a Gradle that never started reads as every mutant killed (#154, #213, #232).
- A commit killed in pre-commit's Gradle hooks leaves the unstaged changes only in `~/.cache/pre-commit/patch*` (#154).
- Room 3 turns on no SQLite foreign key and pools connections: delete child rows inside the transaction (#154).
- Room writes its schema without a final newline; `end-of-file-fixer` adds one and Room keeps it (#154).
- No coroutine timeout stops a loop that never suspends: guard a test that could hang with `@Timeout(SEPARATE_THREAD)` (#165, #232).
- detekt counts a file's top-level functions too: split a file by what its functions do, not by moving them out (#165).
- OSM's attribution may fold into a button only after it has shown (5 s or a gesture): never start it folded (#138).
- A scripted tap that comes after its sheet closed lands on the map and edits the route: find the button by its text (#159).
- `input motionevent` gives each event its own down time, so no gesture is held: use root `sendevent` or `input swipe` (#103, #213).
- `git worktree remove` fails on a build's long paths and leaves the folder: empty it with `robocopy /MIR` (#152).
- A receiver holding `goAsync()` delays the app's next broadcast until it finishes: never await a long job in it (#152).
- A fixup cannot move a hunk into a commit before its file exists: split it by file and check the final tree with `git diff` (#155).
