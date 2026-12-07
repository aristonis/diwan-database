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
3. The binding is a per-connection `ThreadLocal` that holds a small binding object, shared by the
   connection's write side. It is released before after-commit and after-rollback callbacks run and
   between retry attempts, so those callbacks and retries use fresh sessions.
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
- The binding is one `ThreadLocal` per root connection, and it never holds a lock across a database
  call.
- Binding never outlives a `transaction(...)` call, so a forgotten close cannot leave a thread
  bound. `beginJoinedTransaction()` (testing) is the only scope that binds.
- The binding belongs to the calling thread only. Child or forked tasks (executors, parallel
  streams, structured-concurrency forks) never inherit it, and a future move to scoped values keeps
  that rule.
- Every root call reads the calling thread's binding through the `ThreadLocal`, without a lock.
- On Android the session holds its owner thread through a weak reference and keeps the thread name
  for error text, so a scope left open there does not keep the thread object alive.

## Alternatives rejected

- A `ThreadLocal` that holds only the bound state, with no binding object: a scope closed on another
  thread could not clear the entry of the thread that opened it. The release discipline is kept by
  the binding object, and the per-call read is a `ThreadLocal` read without a lock.
- A manager-wide switch: connections in one manager differ in how they are used, so the choice
  belongs to each connection.
- A per-transaction option: every call site that opens a transaction must remember it.
- Keeping binding off by default: the safe behaviour would depend on every caller switching it on.
- Binding `beginTransaction()` scopes too: a scope left open on a pooled thread would silently
  capture that thread's later work.

## Amendment: binding storage

Point 3 and the rejected `ThreadLocal` alternative changed. The binding is no longer kept in the
weak-key thread map of the root connection with a bound-thread counter. Each root connection holds
a `ThreadLocal<Binding>`, and the write side of the connection shares that same `ThreadLocal`. The
binding object holds the open transaction. Bind sets it, and unbind clears it only when the stored
binding is still the one being released. A scope closed on another thread keeps the binding object
it was opened with, so it still clears the binding and frees the connection, while the owning
thread removes its own entry on unbind.

The map had three problems:

- A joined scope left open on a thread that ended kept the bound-thread counter above zero. Every
  later root call then took the map lock, although no thread was bound.
- The map was read under one lock on every root call while any thread was bound, which put a lock
  on the hot path.
- On Android the session holds its owner thread. The map value then referenced its own weak key, so
  the entry was never removed.

The `ThreadLocal` version has no counter to leak and no lock on root calls. Weak keys can still
leave an entry behind on a pooled thread, but the entry is keyed by the `ThreadLocal` and holds no
session once unbound, so it adds no lasting state.

Strict mode's per-thread transaction count uses the same pattern. The scope holds the count object
itself, so a close on another thread still updates the count it belongs to.

The rule that the binding belongs to the calling thread only is unchanged.
