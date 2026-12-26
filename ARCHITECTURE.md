# Krikbuzz Live architecture

## React match centre

`App` consumes `useLiveMatch`. One effect owns a `liveFeed.subscribe` session.
The session holds the latest immutable state between React renders. Its
`match.lastSeq` is the only applied cursor. `services/match.js` validates wire
objects and transforms them into the next state.

1. Select `demo` from `/api/matches`. Install the snapshot whole. Seed the list
   from `currentOver` and request history after `max(0, lastSeq - 24)` if needed.
   Only merge missing demo rows through the original cursor. Keep 30 newest
   rows and remember a seen result separately across game changes.
2. Open a same-origin raw socket at `/ws?matchId=demo&since=lastSeq`. Read a
   fresh snapshot after upgrade to include commits during the handshake. Live
   requires both a valid new frame and contiguous progress through that mark.
   Suppress delivery announcements and score accents until then. At sequence
   zero, an empty post-upgrade snapshot matching the applied innings permits
   a fresh fan read. Only a matching sequence-zero target for over 1 enables
   the opening pick. The header stays Connecting until a real frame arrives.
   Retirement clears this exception along with the old attempt.
3. Ignore malformed, unrelated and old frames. Apply exactly the next sequence,
   using its post-ball totals. Reset the strip on a new over or innings. Balls
   lack `oversLimit`, so the demo transition uses the simulator rule in
   `applyBall`. Chase arithmetic uses legal balls. A result ends the calculation.
4. On gaps, closes, errors or 12 seconds without progress, retire the socket.
   Retry with jittered exponential delay capped at 30 seconds. Offline waits
   for online or Retry. Returning to a visible tab rechecks the match. Each
   reconnect reads a new snapshot before subscribing from the applied cursor.
   A lower server cursor replaces the session history. Otherwise replay every
   missed event. The server supplies no generation ID to distinguish a reset
   that has already overtaken the client. An absent demo retries with backoff.
5. Retirement aborts the attempt's requests, cancels the timer and invalidates
   its callbacks before closing. Unmount also removes browser listeners.
   There is no concurrent periodic REST refresh.

## Accounts and authorization

`Header` owns a separate `Account` component. Its native dialog aborts pending
requests on dismissal. A generation counter ignores outdated logout responses.
The token stays in React memory and is sent only to same-origin logout and
private prediction endpoints. A local timer clears idle UI state. PostgreSQL enforces expiry.
A 401 clears the affected session, a 403 retains it, and an unreachable
logout clears local state with a warning. Public match traffic never depends
on the dialog or token.

V3 adds `users` and `fan_sessions`. `Accounts` validates inputs, normalizes
email with `Locale.ROOT` and hashes passwords with Spring's Argon2id encoder
outside the transaction. The signup transaction inserts a fan and its first
session together. Only a conflict on the named email constraint maps to 409.
Login compares with a dummy hash for unknown addresses. Each successful login
issues an independent 32-byte random URL-safe token. Only its SHA-256 digest
is stored with the user ID and timestamps. Startup removes expired rows.

`SecurityConfig` uses stateless Spring Security Bearer processing. A local
opaque-token lookup joins each unexpired session to the current user role.
This costs one DB read but makes revocation and role changes effective on
the next request. Only the API is exempt from CSRF checks because it uses
explicit headers and no ambient cookie credentials. Public GETs and auth
entry points stay open. Other mutations require explicit authorization.
Use HTTPS and rate limits before exposing accounts beyond local development.

After the admin check, `MatchController` calls the same transactional
`DemoSimulator.tick()` as the internal clock. Both serialize on the match
row before drawing and applying the delivery. The controller fetches only
the committed sequence returned by that tick. The existing dispatcher alone
publishes the ball. A second POST adds another ball, so a timed-out client
should check history before retrying.

## Predictions and standings

1. Spring Security restricts both methods on `/predictions` to fans. The
   principal supplies the user ID. Public target and leaderboard reads omit
   choices. Reads use repeatable read for a consistent cursor and result.
2. Submission takes the append path's match row lock. Under PostgreSQL read
   committed, the subsequent rebuild sees any preceding writer's delivery.
   The next over follows the latest started over, including an opening extra.
   The empty innings offers 1. A final over or closed innings advances the
   V2 ordinal and offers 1 using `Feed.Round.of`, even before the row exists.
   The optional occurrence guard survives ordinary cursor changes.
3. V4 keys picks by match, ordinal, over and user. The ordinal can reference
   future play, so only the match, fan and resolving delivery have foreign keys.
   A targeted `ON CONFLICT` preserves the first choice. No history is rewritten.
4. Within append, immediately after insert, completion **or** innings end
   calls one settlement. `Score.Over.runs()` includes every delivery and extra
   exactly once. Only pending rows return awards to the totals upsert, including
   zero. A partial final over scores normally without changing its completion
   flag. Later picks in that ordinal become void with null points. Both results
   can share one resolution sequence. The cursor, delivery, awards and totals
   commit together. Recovery and replay only read these records.
5. Indexed totals cap the public result at 20, using shared competition ranks
   with user ID for stable display. A private count of higher totals supplies
   the fan's rank anywhere. That count can grow with the number of fans.

The existing socket still carries only balls. The React panel reads its target
on over starts, outcomes and connection changes. Rankings refresh on completed
or terminal overs and reconnects. Account changes replace the private panel.
Retired reads are aborted, choices belong to one occurrence and over, and
submission waits for a fresh read after catch-up. An uncertain POST triggers
a private read. A matching receipt clears uncertainty, while a different
saved bucket is shown as a conflict. Changing the target retires the old
submission. Only a deliberate fan action can send another POST.

## Local health request

```mermaid
flowchart LR
    useLiveMatch --> useApiHealth --> checkHealth
    checkHealth -->|GET /api/health| Vite
    Vite -->|Port 8080| MVC[Spring MVC]
    MVC --> Controller["HealthController.health()"]
    Controller -->|Map| Jackson
    Jackson -->|200 OK, JSON via Vite| checkHealth
```

`KrikbuzzLiveApplication` starts embedded Tomcat in `backend/`. Jackson serializes
the controller's map as `{"status":"ok"}`. This diagnostic runs at mount and on
manual retry. Only the feed session controls the connection label.
Vite proxies `/api` and supports WebSocket upgrade on `/ws`.
A reverse proxy must forward both paths, preserve the public
host and scheme or configure the public origin explicitly, and allow upgrades.

`HealthContractTest` checks the HTTP contract on a random port. Vitest and React
Testing Library use mocked requests to test the UI and request lifecycle.

## In-memory scoring

In `com.krikbuzz.live.scoring`, `Score.apply` returns a new innings snapshot for
each `Delivery`. Replay applies the same rule in order. The caller supplies the
match and innings IDs, striker, bowler and a contiguous match-wide `long` sequence.
This stricter replay rule detects gaps. Start at zero and carry the last cursor
into each new innings or demo cycle. The first event has sequence 1.

- Bat runs are 0–4 or 6. A wide adds one extra. A no-ball adds one extra plus
  bat runs. Neither uses a legal ball. Only a zero-run ordinary wicket is modeled.
  After a no-ball, protection lasts through extras to the next legal ball.
  Byes, leg-byes, compound extras and other dismissals are out of scope.
- The first event starts a one-based over, even on a wide. Six legal balls close
  it. Snapshots retain all deliveries and over totals including extras. Overs
  display whole overs and remaining balls. Run rate uses runs × 6 / legal balls,
  rounded half up to two places, or `0.00` before a legal ball.
- Ten wickets, the configured overs limit or reaching the optional target ends
  play. The full winning delivery counts. Partial overs stay incomplete.

## PostgreSQL history and recovery

Flyway V1 creates `matches` with a match-wide cursor and current innings pointer.
The pointer references `innings(match_id, innings_id)` at commit so both rows can
be created together. Each innings stores its starting cursor, overs limit and target.
`deliveries` references that pair and stores player IDs, outcome name and bat runs.
The primary key orders a match by sequence. A second index orders one innings.

`MatchService` runs through Spring transactions. `MatchRepository` uses parameterized
JDBC. Append locks the match row with `FOR UPDATE`, verifies the intended innings,
replays its events and checks the cursor. It applies the next delivery, inserts it
and advances the cursor atomically. Rejections consume no sequence. Two identical
dots are valid. Request idempotency would need a separate key. Opening a new
innings takes the same lock, requires an ended innings and retains the cursor
and history.

Recovery and the internal `MatchService.since` use repeatable-read snapshots. Recovery rebuilds from
`Score.start` and the current innings only. Each append reads that innings again,
a trade-off for short innings. `since` returns all later match events in order
across innings. Zero starts at the beginning, negatives are invalid and an
unknown match raises `NoSuchElementException`. A known match at or beyond the
last sequence returns an empty list.

V2 assigns innings ordinals in starting sequence order, counting an initial
chase as innings two. It backfills post-ball runs, wickets, legal balls and
over starts with per-innings SQL windows. New rows store those values from
`Score.apply` and one Unix millisecond timestamp taken just before insert.
V1 timestamps stay null. Measuring from recording includes commit time.
The raw deliveries remain the source for recovery. The read model formats
the counters with the scorer's display functions.

## One continuous demo

Run one enabled `DemoClock` per database. Its non-overlapping two-second task
calls transactional `DemoSimulator.tick`. It locks and rebuilds the active
innings, reconstructs the batting pair and calls the same checked append.
Odd bat runs and over ends swap strike. A wicket brings in the next batter.
Bowlers 7–11 alternate by over. A protected wicket or third consecutive extra
draw becomes a dot. Each innings lasts at most five overs in new games.

Odd ordinals put Kochi Kites in first. Even ordinals give Vizag Waves the
previous total plus one to chase. These fictional teams also label V1 matches,
which had no roster metadata. The target, final score and batting order
determine the winner or tie on replay. An ended innings remains current until
the next tick opens a fresh innings and stores its first ball together. A
failed tick rolls back both operations. The next tick starts from committed
state. Row locking alone cannot prevent two clocks doubling the cadence.

## From snapshot to live

1. `FeedReader.matches` uses repeatable read and a partial over-start index
   to fetch only the latest over per match. A client can start at `lastSeq`.
2. REST captures one committed high-water mark H. It streams the immutable
   range `(since, H]` in sequence using indexed pages of 128. Each database
   call returns before network I/O. A new commit belongs to the next request.
3. The socket handshake validates the cursor. The first subscriber starts a
   shared 100 ms poll for that match from the handshake cursor. Registration
   retains that channel before the writer reads its own H. Each connection
   uses one virtual thread to send history directly, one frame at a time.
4. The dispatcher reads only committed rows, serializes each once and appends
   to a shared ordered buffer. Under the channel monitor the writer asks for
   exactly `delivered + 1`. If dispatch trails H, it waits through the overlap.
   If dispatch leads, it consumes H+1 from the buffer. Sending happens outside
   the monitor. No notification is required for correctness.
5. The buffer retains up to 256 frames or 256 KiB, whichever fills first.
   Gaps, eviction or poll failure require reconnect (1013 when possible).
   Tomcat bounds blocking writes at two seconds. A disconnect cancels the
   writer after any current JDBC query. The last writer stops its match poll.

History grows continuously. Long replay costs scale with the requested range.
The one-second delivery goal and three-second maximum interval need a deployed
test. At higher fan counts measure connection limits, memory, socket wakeups,
egress and reconnect load. Before adding replicas, elect one simulator and
coordinate fan-out with durable catch-up from PostgreSQL.
