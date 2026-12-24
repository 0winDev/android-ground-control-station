# Architecture decision records

Decisions someone will ask "why?" about. Format and rules: the `adr` skill
(`.claude/skills/adr/SKILL.md`). Accepted ADRs are never edited; a new ADR supersedes them.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-own-mavlink-codec.md) | Write our own MAVLink v2 codec instead of using a library | Accepted |
| [0002](0002-maplibre-over-google-maps.md) | Use MapLibre instead of Google Maps | Accepted |
| [0003](0003-ardupilot-only-until-v1.md) | Support only ArduPilot until v1.0 | Accepted |
| [0004](0004-domain-layer.md) | Add a pure Kotlin domain layer (`:core:domain`) between features and data | Accepted |
| [0005](0005-openfreemap-tiles.md) | Draw the map from OpenFreeMap's public tiles, with MapLibre's own cache | Accepted |
| [0006](0006-flight-log-is-a-black-box.md) | Record every MAVLink 2 frame as received; validate the log when it is read | Accepted |
| [0007](0007-navigation-3.md) | Use Navigation 3, with the back stack owned by `:app` | Accepted |
| [0008](0008-command-retry-policy.md) | Retry only RTL and land; send arm once | Accepted |
| [0009](0009-background-link-service.md) | Keep the live link in a `connectedDevice` foreground service holding a wake lock | Accepted |
| [0010](0010-mission-upload-state-machine.md) | Upload a route as a state machine the vehicle drives | Accepted |
| [0011](0011-routes-in-room.md) | Keep routes in a Room 3 database owned by a `:data:route` module | Accepted |
| [0012](0012-link-signing-policy.md) | Sign the link with one key and accept nothing unverified once it is active | Accepted |
| [0013](0013-cursor-on-target-output.md) | Send the vehicle's position as Cursor on Target XML over unicast UDP | Proposed |
