# 0031. Retry policy

## Status

Accepted.

## Context

Diwan runs a failed call again in two cases:

- A lost connection. A root read outside a transaction, the opening of a cursor and the `BEGIN` of
  a transaction run once more on a fresh session.
- A concurrency failure (deadlock, serialization failure, busy or locked database). The outermost
  `transaction(callback, attempts)` runs the whole callback again, up to `attempts` times.

Both rules were fixed in code. An application could not stop them or narrow them. One case was
also wrong: a lost connection with SQL state `08P01` (protocol violation) or `08004` (server
rejected the connection) is not a dropped link, and running the call again does not help.

## Decision

1. The final choice "run it again?" belongs to a `RetryPolicy`:
   `boolean shouldRetry(RetryAttempt attempt)`. It is a functional interface.
2. `RetryAttempt` is a final class with four values: `kind()` (`RetryKind.LOST_CONNECTION` or
   `RetryKind.CONCURRENCY`), `failure()` (the `DriverException`), `attempt()` (the run that just
   failed, starting at 1) and `maxAttempts()`.
3. There are three layers. Diwan classifies the failure first. Diwan's own guards come second. The
   policy is asked last, and only when the first two layers say a retry is allowed.
4. The guards cannot be replaced: SELECT only, one lost-connection retry, no retry in a
   transaction the caller owns, no retry when a commit was sent or its outcome is unknown, and the
   `attempts` cap. A policy can refuse a retry. It can never allow one the guards refuse.
5. Whether a failure is a lost connection or a concurrency failure is not replaceable. A lost
   connection also means the session is discarded, so that decision stays with Diwan.
6. One interface serves both kinds, with one `ConnectionBuilder.retryPolicy(RetryPolicy)` setting.
   Null is refused. A policy that wants one rule per kind reads `attempt.kind()`.
7. `RetryPolicy.DEFAULT` retries everything Diwan already retried, except a lost connection whose
   SQL state is `08P01` or `08004`. The two states are a fixed deny list. `RetryPolicy.NEVER`
   retries nothing. There is no `ALWAYS`.
8. The policy lives on the connection. `attempts` stays a per-call setting and is the cap.
9. A policy that throws means no retry. The original failure stays the main failure and the
   policy's throwable is added to it as suppressed. This holds for any `Throwable`, so an `Error`
   thrown by the policy also becomes "no retry".
10. With `sanitizeDriverCause` on, the `DriverException` given to the policy carries the sanitized
    cause, as the cleanup handler does.
11. Both transaction retry loops (root connection and session) are one internal loop that asks the
    guards and then the policy once.

## Consequences

- An application can turn retrying off (`RetryPolicy.NEVER`), keep it for one kind, or stop it for
  chosen SQL states or after a chosen attempt.
- A lost connection with SQL state `08P01` or `08004` is no longer retried by default. This changes
  behaviour.
- A policy may run while the session is still held (inside `session(...)`) or while the thread is
  still inside a transaction in strict mode. It must not use the connection, and it should be fast.
  For a pooled call the session is already given back when the policy runs.
- A policy that answers yes can make a SELECT with side effects run twice. A retried transaction
  callback repeats its outside effects. The Javadoc says so.
- On Android the SQL state is null and a lost connection is never reported, so the lost-connection
  kind never reaches the policy there. Concurrency failures (busy, locked) do.
- The policy sees the first lost or concurrency `DriverException` found in the failure, causes
  first and then suppressed failures.

## Alternatives rejected

- One interface for each kind, with two builder settings: the kinds differ in input, cap and
  default, but one context with a `kind` carries the difference and keeps one setting.
- A replaceable detector for "is it lost?" and "is it a concurrency failure?": a user detector
  could call a dead session healthy, and the dead session could go back to the pool.
- Letting the policy override the guards: a policy could then retry a write or a commit whose
  outcome is unknown.
- A per-call policy: not needed yet. It can be added later without changing this one.
