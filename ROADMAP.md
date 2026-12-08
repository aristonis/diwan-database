# Roadmap

What is planned after 0.7.0. Order and scope can change; an item a user asks for moves up. To ask
for one, open a [feature request](https://github.com/diwan-dev/diwan-database/issues/new/choose).

## Versions

| Version | Theme | Status |
|---|---|---|
| 0.1.0 | First release: connections, schema, migrations, query builder, models and relations on SQLite, PostgreSQL and Android. | Released 2026-11-07 |
| 0.2.0 | Fixes from the first app reports. | Released 2026-11-08 |
| 0.3.0 | Strict decimals, escaped search, error codes, lock wait, testing module, schema listing. | Released 2026-11-09 |
| 0.4.0 | Schema inspection, index parts, migration lock, test database modes, blueprint extras, date and time fixes. | Released 2026-11-11 |
| 0.5.0 | Model data: search options overload, collection, object, encrypted, hashed and binary casts, factories. | Released 2026-11-13 |
| 0.6.0 | Results, transactions and connections: `Row` and `Rows` results, thread-bound transactions, isolation and read-only, retry after a lost connection, read and write connections, composite keys, check constraints, migration groups. | Released 2026-12-07 |
| 0.7.0 | Diwan packages: depends on diwan-collections and diwan-contracts; `Row` and `Model` are `Arrayable`, result lists gain the collection lookups. | Released 2026-12-08 |
| Not set | Connections in production: timeouts, retries, events, query hooks. | Planned |
| 0.8 | The command line: `diwan-database` with migrate, make and db commands. | Planned |
| 0.9 | Build-time annotations: migration discovery, relations, scopes, `@RefreshDatabase`. | Planned |
| 0.10 | Advanced schema and loading: schema dump, Java 21, spatial columns, automatic eager loading. | Planned |
| Later | Not scheduled: typed schema, schema diff, MySQL, MariaDB and SQL Server. | Later |

## Release and tooling

| Feature | Description | Version |
|---|---|---|
| API reference site | One searchable API reference for all modules, published per version with a version switch. | ✅ 0.3.1 |
| Build-time migration discovery | An annotation processor finds migration classes at compile time and fixes their names before R8 renames anything. | 0.9 |
| Pool wiring recipe | A documented HikariCP and Agroal setup for the database manager. | Not set |
| Java 21 overlays | Pattern matching in the grammars through a multi-release JAR, while Java 17 stays supported. | 0.10 |

## CLI

The command is `diwan-database`, with the short alias `diwan-db`.

| Feature | Description | Version |
|---|---|---|
| Migration commands | `migrate`, `migrate:rollback`, `migrate:reset`, `migrate:refresh`, `migrate:fresh` and `migrate:status`. | 0.8 |
| Generators | `make:migration` from stubs (create, table, blank), plus `make:model`, `make:factory` and `make:seeder`. | 0.8 |
| Data commands | `db:seed`, `db:wipe` and `model:prune`. | 0.8 |
| Launcher and Gradle task | Launcher scripts, a Gradle task that runs with the project classpath, a release zip and install docs. | 0.8 |

## Models

| Feature | Description | Version |
|---|---|---|
| Strict decimal cast | `Casts.decimal` and `Casts.decimalText` refuse extra digits instead of rounding silently. | ✅ 0.3.0 |
| Factories | Model factories with states, sequences, relations and recycle, for test data. | ✅ 0.5.0 |
| Collection and encrypted casts | `Casts.collection` and `Casts.object`, and encrypted casts with an encrypter you supply. | ✅ 0.5.0 |
| Hashed and binary casts | A hashed cast for passwords with a hasher you supply, and binary UUID and ULID casts. | ✅ 0.5.0 |
| Composite primary keys | Models can be keyed by two or more columns, with `compositeKey()` and `CompositeKey`. | ✅ 0.6.0 |
| Model collection helpers | `toQuery`, `only`, `except`, `diff`, `intersect`, `unique` and `makeHidden` on model collections. | Pending |
| Pruning | Prunable and mass-prunable models for scheduled cleanup. | Pending |
| Relation query helpers | `withWhereHas` and `whereAttachedTo`. | Later |
| Relation extras | `is` and `isNot` on relations, `withAttributes`, `incrementOrCreate`, `restoreOrCreate`, and `chunkMap` and `eachById` on relations. | Later |
| Model extras | `incrementEach`, `decrementEach`, `valueOrFail`, `soleValue`, strict missing-attribute access and `hasNamedScope`. | Pending |
| Relation and scope annotations | `@HasOne`, `@HasMany`, `@BelongsTo`, `@BelongsToMany`, the morph and through annotations, and `@Scope`; the processor generates the registration, with no reflection at run time. | 0.9 |
| Thread-bound transactions | Model writes join the active transaction, and listeners can run after commit. | ✅ 0.6.0 |
| Many-to-many through | Through relations across a pivot table. | 0.10 |
| Automatic eager loading | Batched loading of relations, to avoid N+1 queries without the strict guard. | 0.10 |

## Query builder and connections

| Feature | Description | Version |
|---|---|---|
| Escaped search | `whereContains`, `whereStartsWith` and `whereEndsWith` treat the search value as literal text. | ✅ 0.3.0 |
| Exact decimal sums | An exact decimal column on every driver, and `sumDecimal` on the builder and the model builder. | ✅ 0.3.0 |
| Error codes and constraint names | Failures carry a stable `DWN-` code, the constraint or index name and the columns. | ✅ 0.3.0 |
| Lock wait | A lock wait timeout per transaction, a timed row lock, and the `lock_wait` connection option. | ✅ 0.3.0 |
| Truncate many tables | `truncate` accepts a list of tables, with an optional cascade. | ✅ 0.3.0 |
| Error table name | The failed table name on the error, when the driver reports it. | ✅ 0.4.0 |
| Builder helpers | `inOrderOf`, the `wherePast` / `whereFuture` / `whereToday` family, `sole`, `firstOrFail`, `findOr`, `existsOr`, `cloneWithout` and index hints. | Later |
| Search options argument | One options argument for the escaped search methods. | ✅ 0.5.0 |
| Boolean search overloads removed | The `boolean caseSensitive` overloads of the escaped search methods are removed; use `SearchOptions` instead. | ✅ 0.6.0 |
| Row value wheres | `whereRowValues` and `orWhereRowValues` on the model query builder. | ✅ 0.6.0 |
| Row and Rows results | Query results are `Row` and `Rows`, and lazy reads return `Enumerable`. | ✅ 0.6.0 |
| Dates and times | Edge cases such as `timetz`, daylight saving time and infinity, and SQLite text storage gaps. | ✅ 0.4.0 |
| Android: deferred foreign key commit | A failed commit on a deferred foreign key rolls back cleanly. | ✅ 0.4.0 |
| JSON wheres | `->` paths, `whereJsonContains` and `whereJsonLength`, PostgreSQL first. | Later |
| Full-text, lateral join, update from | `whereFullText`, `joinLateral` and `updateFrom`. | Later |
| Query hooks and explain | `beforeQuery`, `afterQuery` and `explain`. | Not set |
| Query timeout | `queryTimeout(Duration)` on the builder. | Not set |
| Transaction isolation and read-only | An isolation level and a read-only flag per transaction. | ✅ 0.6.0 |
| Retry after a lost connection | Run a statement again once after a lost connection outside a transaction. | ✅ 0.6.0 |
| Retry backoff | A configurable, jittered wait between transaction retry attempts. | Not set |
| Statement and busy events | Statement-prepared and database-busy events, and queued listeners. | Not set |
| Change events | Events after commit for inserted, updated and deleted rows and tables. | Not set |
| Migration lock name | A connection option for the PostgreSQL migration lock name. | ✅ 0.6.0 |
| Read and write connections | Separate read and write hosts, with sticky writes. | ✅ 0.6.0 |
| Connection safety | `sanitizeDriverCause` replaces driver exception text on request, and a session is dropped when it leaves a transaction open. | ✅ 0.6.0 |
| Retry policy | `RetryPolicy` decides whether a failed call runs again, set per connection with `retryPolicy`. | ✅ 0.6.0 |

## Schema and migrations

| Feature | Description | Version |
|---|---|---|
| Schema listing and drop all | `getTables`, `getTableListing`, `getViews`, `dropAllTables`, `dropAllViews` and `Migrator.fresh()`. | ✅ 0.3.0 |
| Schema inspection | `getColumns`, `hasIndex` and `hasColumns`. | ✅ 0.4.0 |
| Blueprint extras | `foreignIdFor`, temporary tables, `rawIndex` and table comments. | ✅ 0.4.0 |
| Partial and descending indexes | An index `where` clause on PostgreSQL and SQLite, and SQLite rebuilds that keep index collation and `DESC`. | ✅ 0.4.0 |
| Migration lock | A database lock so two processes do not migrate at once. | ✅ 0.4.0 |
| Check constraints | `table.check` builds a named check from one column and one rule, with the same SQL on SQLite and PostgreSQL. | ✅ 0.6.0 |
| Migration groups | Several modules keep their own migrations in one database, and each group runs and rolls back only its own. | ✅ 0.6.0 |
| Schema dump and load | Dump the schema and load it before running migrations, for projects with a long history. | 0.10 |
| Spatial, vector and computed columns | `geometry`, `geography`, `vector` and computed columns, with full-text and spatial indexes. | 0.10 |
| SQLite rebuild extras | A SQLite table rebuild keeps `CHECK` constraints, generated columns, triggers and views. | 0.10 |
| Version and name-length helpers | A database version-at-least check, and the PostgreSQL 63-byte limit check for names. | 0.10 |
| Typed schema | Generate typed table and column constants from the migrations, so a wrong column name fails at compile time. | Later |
| Schema diff | Compare a live database with the migrations and generate the missing migration. | Later |

## Testing

| Feature | Description | Version |
|---|---|---|
| Testing module | `RefreshDatabase` for JUnit 5 (migrate once per run, roll back or truncate per test) on every driver. | ✅ 0.3.0 |
| Database assertions | `assertHas`, `assertMissing`, `assertCount`, `assertEmpty`, `assertModelExists`, `assertModelMissing`, `assertSoftDeleted` and `assertNotSoftDeleted`. | ✅ 0.3.0 |
| Test database modes | Rollback mode restarts PostgreSQL identities; template mode gives each test its own copy of a migrated database. | ✅ 0.4.0 |
| `@RefreshDatabase` annotation | The same refresh through an annotation and a test config file, using build-time migration discovery. | 0.9 |

## Databases

| Feature | Description | Version |
|---|---|---|
| MySQL and MariaDB | Connection, schema and query grammars, table options. Built on request. | Later |
| SQL Server | Connection, schema and query grammars. Built on request. | Later |
