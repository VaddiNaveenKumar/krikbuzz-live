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
Vite proxies `/api` in development and reserves `/ws`. No match stream is open.
Production hosting must route API requests separately.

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
  Byes, leg-byes, compound extras, other dismissals and strike rotation are out of scope.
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
and history. Each demo cycle will need fresh innings IDs.

Recovery and catch-up use repeatable-read snapshots. Recovery rebuilds from
`Score.start` and the current innings only. Each append reads that innings again,
a trade-off for short innings. `since` returns all later match events in order
across innings. Zero starts at the beginning, negatives are invalid and an
unknown match raises `NoSuchElementException`. A known match at or beyond the
last sequence returns an empty list.

M2 remains open. Simulation, browser replay and live delivery are pending. A future
publisher must use committed events and finish catch-up before live delivery.
Prediction scoring will use the first-event flag and completed over totals.
