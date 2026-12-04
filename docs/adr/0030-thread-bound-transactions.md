# 0030. Thread-bound transactions

## Status

Accepted. Supersedes in part [ADR 0001](0001-root-connection-with-scoped-transactions.md) (Root
connection with scoped transactions) and [ADR 0004](0004-strict-transactions-by-default.md) (Strict
transactions by default).

## Context

Model and query code that runs inside a transaction had to be handed the transaction's connection.
When it used the root connection instead, strict mode refused the call, or, with strict mode off,
the call ran on its own session outside the transaction and survived a rollback. Every helper, model and
relation call in a transaction callback had to carry the connection along.

## Decision

1. A root connection binds the calling thread for the life of a transaction it opened with
   `transaction(...)`. An outermost `beginTransaction()` scope does not bind the thread; the caller
   passes the scope explicitly. A `beginTransaction()` called from a bound thread is a nested scope.
2. While the thread is bound, every call it makes on that root runs on the open transaction:
   queries, cursors, nested `transaction`, `beginTransaction`, `session`, `afterCommit`,
   `afterRollback`, `transactionLevel` and `canDeferUntilCommit`. A nested `transaction` is a
   savepoint.
3. The binding is the existing weak-key per-connection thread map, not a `ThreadLocal`. It is
   released before after-commit and after-rollback callbacks run and between retry attempts, so
   those callbacks and retries use fresh sessions.
4. Other threads are not joined and not refused. Work handed to an executor, a parallel stream or a
   coroutine that resumes on another thread runs outside the transaction.
5. Binding is on by default. A root connection turns it off with `threadBoundTransactions(false)` on
   the builder or the `thread_bound_transactions` config key. Strict transactions only matter when
   binding is off.
6. `beginJoinedTransaction()` stays `@Internal`.

## Consequences

- Code in a transaction needs no connection argument. This changes documented behaviour: a root
  call from a transaction's thread was refused or ran outside the transaction, and now it joins the
  transaction. It is a breaking change, on by default.
- A connection that must write outside its own transaction, such as an audit log, opts out per
  connection.
- Threads other than the one that opened the transaction are not joined. Work that must be part of
  the transaction stays on that thread or receives the transaction's connection explicitly.
- A transaction opened on a connection obtained from `session(cb)` is not bound.
- Query events fired from a bound thread report the real transaction level.
- The binding adds no state beyond the map the root already keeps, and it never holds a lock across
  a database call.
- Binding never outlives a `transaction(...)` call, so a forgotten close cannot leave a thread
  bound. `beginJoinedTransaction()` (testing) is the only scope that binds.
- The binding belongs to the calling thread only. Child or forked tasks (executors, parallel
  streams, structured-concurrency forks) never inherit it, and a future move to scoped values keeps
  that rule.
- While any thread is bound on a connection, every root call on that connection looks up the
  thread map under one short lock. The lock never covers a database call.
- On Android the session keeps its owner thread, so a scope left open there also keeps that thread
  object until the scope is closed.

## Alternatives rejected

- A `ThreadLocal`: it needs a per-connection key and the same release discipline as the map, and it
  costs a read on every call.
- A manager-wide switch: connections in one manager differ in how they are used, so the choice
  belongs to each connection.
- A per-transaction option: every call site that opens a transaction must remember it.
- Keeping binding off by default: the safe behaviour would depend on every caller switching it on.
- Binding `beginTransaction()` scopes too: a scope left open on a pooled thread would silently
  capture that thread's later work.
