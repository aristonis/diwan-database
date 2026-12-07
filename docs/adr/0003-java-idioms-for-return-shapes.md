# 0003. Java idioms for return shapes

## Status

Accepted

## Context

A database API can use `null` for a missing row, loosely typed rows, a transaction ended by
separate begin and commit calls, and exceptions callers are not forced to declare. Those shapes
would give Java callers nullable returns, untyped rows and manual cleanup. A well-known set of
method names keeps the API easy to learn.

## Decision

Use these method names (`statement`, `select`, `selectOne`,
`scalar`, `insert`, `update`, `delete`, `affectingStatement`, `unprepared`, `transaction`,
`beginTransaction`, `pretend`, `transactionLevel`, `getName`, `getTablePrefix`) and Java's own
idioms for the shapes:

1. `selectOne` and `scalar` return `Optional`; empty means no row, or SQL `NULL` for `scalar`.
2. Rows are unmodifiable `Map<String, Object>` in select order inside an unmodifiable list.
3. `beginTransaction()` returns a `TransactionScope` that is `AutoCloseable`, so
   try-with-resources rolls back whatever was not committed.
4. Every exception is unchecked (`QueryException` and its subtypes), so callbacks
   and lambdas stay plain.
5. Bindings are checked against `java.time` and the standard number types before any SQL runs.

## Consequences

- Absence is in the type; callers cannot forget a null check.
- A forgotten commit in a scope is rolled back at the end of the `try` block.
- The method names are short and familiar, with Java returns where the meaning would otherwise be
  hidden.

## Alternatives rejected

- Null returns and untyped rows: they hide the contract.
- Checked `SQLException` in signatures: every lambda passed to `transaction` would need a wrapper.
- A different Java naming scheme: no gain in clarity.
