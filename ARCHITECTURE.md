# Krikbuzz Live architecture

The React app in `frontend/` renders the header, scoreboard, current over and
ball-by-ball feed. The header checks API availability on mount and on retry.
The scoreboard and feed take separate props and currently show empty states.

## Local health request

```mermaid
flowchart LR
    Header --> useApiHealth --> checkHealth
    checkHealth -->|GET /api/health| Vite
    Vite -->|Port 8080| MVC[Spring MVC]
    MVC --> Controller["HealthController.health()"]
    Controller -->|Map| Jackson
    Jackson -->|200 OK, JSON via Vite| checkHealth
```

`KrikbuzzLiveApplication` starts embedded Tomcat in `backend/`. Jackson serializes
the controller's map as `{"status":"ok"}`. The hook updates the connection label.
Vite proxies `/api` and supports WebSocket upgrade on `/ws`. The UI has no feed
subscription yet. A reverse proxy must forward both paths, preserve the public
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
