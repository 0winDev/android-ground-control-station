# 0011. Keep routes in a Room 3 database owned by a `:data:route` module

- Status: Proposed
- Date: 2026-12-09
- Issue: #154

## Context

REQ-059 requires routes in app-private storage that survive restarts and stay out of backups. A route is a name, a
geofence radius and up to 160 ordered items (REQ-055); the editor (#156–#158) lists, opens, rewrites and deletes them.
ADR 0004 expected Room in `:data:vehicle`, but routes have nothing to do with the link: that module speaks MAVLink.

- Google Maven has two stable Rooms, both released on 2026-09-09: `androidx.room` 2.8.5 and `androidx.room3` 3.0.3.
  Room 3 lives in new packages, "only generates Kotlin code and is only a Kotlin Symbol Processor (KSP)", requires a
  `SQLiteDriver`, and its DAO functions "have to be suspending unless they are returning a reactive type, such as a
  `Flow`" ([Room 3 releases](https://developer.android.com/jetpack/androidx/releases/room3)). The project already
  runs KSP for Hilt and coroutines everywhere.
- The bundled driver is recommended for "the most consistent and up-to-date version of SQLite across all
  platforms"; `AndroidSQLiteDriver` uses the device's own
  ([Room KMP](https://developer.android.com/kotlin/multiplatform/room)). `room3-runtime` 3.0.3 already depends on
  `androidx.sqlite:sqlite-framework` 2.7.1, which holds `AndroidSQLiteDriver`.
- SQLite foreign keys "must be enabled separately for each database connection"
  ([SQLite](https://www.sqlite.org/foreignkeys.html#fk_enable)). `room3-runtime` 3.0.3 never runs
  `PRAGMA foreign_keys`, and `AndroidSQLiteDriver` keeps a pool of connections.

## Decision

We store routes with Room 3.0.3 in a new Android library, `:data:route`, which depends only on `:core:domain`. It
implements a `:core:domain` repository interface and binds it with Hilt from its own `di/` module, reached through
`:app`. `verifyModuleGraph` allows `:data:route` → `:core:domain` and fails any other module that declares an
`androidx.room3` dependency. The `gcs.room` convention plugin applies Room's Gradle plugin and KSP, adds the runtime
and compiler, and exports the schema to `data/route/schemas/`, committed and reviewed with each version.

- **Driver:** `AndroidSQLiteDriver`. The app runs on Android only, and the device's SQLite adds no native library.
- **Tables:** `routes` (id, name, geofence radius) and `route_items` (route id, `seq`, kind by name, the item's
  values). The final action is the last item's kind. A route and its items change in one transaction, and items are
  deleted explicitly: no foreign key is declared, since none would be enforced.
- **File:** `routes.db` in the app's databases folder. The backup rules exclude it with its `-wal` and `-shm` files
  (S-4, S-5).
- **Trust:** a stored route is data, not a validated route. A route that cannot be read whole (an unknown kind, a gap
  in `seq`) is dropped, never cut short, and every route is validated again before upload (REQ-055).

## Alternatives considered

### Room 2.8.5
- Pros: more examples and answers; the same SQLite underneath.
- Cons: the older line; Room 3 is where new work goes, and moving later means new packages and a driver anyway.
- Why not: nothing we need is missing from Room 3, and starting on it avoids a migration of the code.

### A JSON file or DataStore
- Pros: no annotation processor, no schema.
- Cons: a whole rewrite on every change, no transaction across routes, and a format and migrations of our own.
- Why not: a list of routes with ordered items is relational data, and Room checks queries at build time.

### Room inside `:data:vehicle`
- Pros: one module fewer.
- Cons: storage next to the codec and the transport; every route test builds the vehicle layer.
- Why not: routes do not depend on the link, and the module graph should say so.

## Consequences

- Positive: storage is isolated and replaceable; Room appears in one module, enforced by the build; the schema is
  reviewed as a file.
- Negative / costs we accept: one more module and Hilt module; the DAO and the database are tested on a device
  (`connectedDebugAndroidTest`), not in CI, since the project does not use Robolectric.
- Follow-ups: a migration and its `MigrationTestHelper` test with the first schema change; the editor (#156–#158)
  uses the repository.
