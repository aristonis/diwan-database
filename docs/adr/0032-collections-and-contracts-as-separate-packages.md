# 0032. Collections and contracts as separate packages

## Status

Accepted.

## Context

The general list types and the shared interfaces live in their own packages, not in the database:

- `diwan-collections` (`org.aristonis.diwan.collection`) holds the list types, such as
  `EnumerableList`.
- `diwan-contracts` (`org.aristonis.diwan.contracts`) holds the shared interfaces, such as
  `Arrayable<K, V>` with `Map<K, V> toMap()`.

Other Diwan packages can use both without the database. The database still has to return and accept
these types in its own API, so it needs a clear rule for how it depends on them and which of its
types implement them.

## Decision

1. `diwan-database` core depends on both packages as `api` dependencies, and its module requires
   both transitively. Every database module, and every application that requires
   `org.aristonis.diwan.database`, reads them with no extra lines.
2. The dependency direction is fixed. The database depends on collections and contracts. Neither of
   them names the database, and collections and contracts do not depend on each other.
3. `Row` and `Model` are `Arrayable<String, Object>`. The map of a row is read-only and may be a
   view of the row. The map of a model is a new map on every call.
4. List-shaped results (`Rows`, `ModelCollection`, pluck results) are not `Arrayable`. They are
   `EnumerableList`s and get its lookups (`findFirst` with a predicate, `firstOrFail`, `sole`,
   `containsWhere` and the others). `LoggedQuery` and the page types have no map form and are not
   `Arrayable`.
5. `diwan-collections` exports one package to every module. It keeps no helper open only to the
   database. Database results built from a fresh list use `EnumerableList.of`, which costs one copy
   per `pluck`, `values` or `modelKeys` call.

## Consequences

- An application gets two more jars through the database dependency.
- A module-path application sees both packages through `requires org.aristonis.diwan.database`.
- Each `pluck`, `values` or `modelKeys` call copies its list once.
- A third-party `Row` implementation already satisfies `Arrayable` through `toMap()`.

## Alternatives rejected

- `Arrayable` on `Model` only: a raw row could not be passed where a map form is accepted.
- Contracts only in the eloquent module: `Row` is in core and needs `Arrayable` there.
- A public no-copy factory in collections: a caller could change a list after handing it over and
  break the read-only promise.
- Exporting the helper only to the database modules: the export is not enforced for class-path or
  Android applications, and it makes collections name the database.
