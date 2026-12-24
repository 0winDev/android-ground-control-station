# Test fixtures of `:data:cot`

Written by [`tools/fixtures/cot_fixtures.py`](../../../../../tools/fixtures/cot_fixtures.py) from raw MAVLink integers and
ADR 0013's table, and validated there against MITRE's schemas; our encoder is never used.

| File | Origin | What it proves |
|---|---|---|
| `cot/flying.xml` | Position with both GPS heights, moving in three axes | Every field, the height above the ellipsoid, the course and the 3D speed |
| `cot/hovering-height-unknown.xml` | `alt_ellipsoid` 0, still, system ID 255 | The unknown height, course 0 when not moving, the `uid`'s system ID |
| `cot/callsign-to-escape.xml` | Callsign with XML's five special characters, a `ñ` and an emoji; course 359.97° | Escaping and UTF-8, a course that rounds to 0.0, never 360.0, coordinates of 1e-7° |
