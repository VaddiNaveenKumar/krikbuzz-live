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

M2 remains open. Persistence, simulation, browser replay and live delivery are
pending. Prediction scoring will use the first-event flag and completed over totals.
