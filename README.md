# Krikbuzz Live

A Spring Boot MVC backend runs a continuous cricket demo, persists each ball in
PostgreSQL and serves ordered REST and raw WebSocket replay. The React match centre
still uses only the health check. Its scorecard and commentary remain empty.

Use JDK 21 and Node.js 24 LTS (24.15 or later in the 24.x series) with npm.

## Run locally

Start Docker Desktop with Linux containers. From the repository root in PowerShell,
choose a local development password and use the same one on subsequent starts.
Compose binds PostgreSQL to loopback. Change the port below if it is busy.

```powershell
$env:KRIKBUZZ_DB_PORT = '55432'
$secret = Read-Host 'Local PostgreSQL password' -AsSecureString
$env:KRIKBUZZ_DB_PASSWORD = [pscredential]::new('krikbuzz', $secret).GetNetworkCredential().Password
docker compose up -d --wait db
if ($LASTEXITCODE -ne 0) { throw 'Database startup failed' }
Set-Location .\backend
.\mvnw.cmd spring-boot:run
```

Compose and Spring inherit these variables from the same shell. A `.env` file
alone does not configure Spring. Flyway migrates the dedicated `krikbuzz` database
on startup. One server creates or resumes `demo` and targets a ball every two seconds,
even with no fans. Set `$env:KRIKBUZZ_DEMO_ENABLED = 'false'` before starting Spring
to disable the simulator. After stopping Spring, run `docker compose stop db`
from the repository root to retain the data volume.

Start the frontend in a second PowerShell window from the repository root.

```powershell
Set-Location .\frontend
npm install
npm run dev
```

Open the URL Vite prints, usually [localhost:5173](http://localhost:5173/).
Vite proxies `/api` and `/ws`. Same-origin sockets and the localhost and 127.0.0.1
Vite origins on port 5173 work by default. Set `KRIKBUZZ_ALLOWED_ORIGINS` to a
comma-separated replacement list of exact origins for other ports or deployments.

## Tests

Run `.\mvnw.cmd clean verify` from `backend` with Docker running. Testcontainers
starts disposable PostgreSQL 16 instances for the persistence and HTTP tests.
No development database or password is required. For the focused suite run
`.\mvnw.cmd "-Dtest=MatchPersistenceTest,ScoreTest,ReplayTest" test`.

Run `npm run test:run`, `npm run lint` and `npm run build` from `frontend`.

## Anonymous reads

`GET http://localhost:8080/api/health` returns `200 OK` with the following JSON body.

```json
{"status":"ok"}
```

- `GET /api/matches` returns `{"matches":[...]}`. Each entry has `id`, `lastSeq`,
  `inningsId`, `game`, `innings`, `battingTeam`, `bowlingTeam`, `target`, `oversLimit`,
  `score`, `over`, `completedOver`, `currentOver`, `inningsEnded` and `result`.
  The latest over includes all its ball objects, even extras. An empty innings
  has an empty array and zero legal balls. Subscribe at that entry's `lastSeq`.
- `GET /api/matches/demo/balls?since=4` returns `{"balls":[...]}` in ascending
  match sequence, strictly after 4. At or beyond the end the array is empty.
- `ws://localhost:8080/ws?matchId=demo&since=4` replays the same objects, one
  JSON text frame each, then continues live. Reconnect with the last applied
  sequence. Close 1013 asks for a retry. A future cursor fails upgrade with
  HTTP 409. Refresh the match snapshot before trying again.

Both reads default to cursor 0. Invalid or repeated cursors return 400, unknown
matches 404. A missing, blank or repeated socket match ID returns 400. Browser
origin rejection returns 403. There is no public write API. Admin simulation,
roles, predictions, chat and AI commentary are pending.

One example ball, shared by all three reads, shows a wide opening the over.

```json
{
  "type":"ball","matchId":"demo","seq":1,"inningsId":"game-1-1","game":1,"innings":1,
  "battingTeam":{"id":"kites","name":"Kochi Kites"},
  "bowlingTeam":{"id":"waves","name":"Vizag Waves"},
  "target":null,"over":1,"startedOver":true,"completedOver":false,
  "strikerId":"kites-1","bowlerId":"waves-7","outcome":"WIDE","batRuns":0,
  "extras":1,"recordedAtMs":1798200000000,
  "score":{"runs":1,"wickets":0,"legalBalls":0,"overs":"0.0","runRate":"0.00"},
  "inningsEnded":false,"result":null
}
```

`outcome` is RUNS, WICKET, WIDE or NO_BALL. Extras count this event only.
`score` includes the event. The last ball of a chase carries a winner team ID
or `"tie"`. Only pre-V2 rows have an unknown recording time (`null`).
See [architecture](ARCHITECTURE.md) for recovery and scaling limits.

## AI usage log

- Step 01 — Codex assisted with backend setup, health endpoint implementation and API contract testing.
- Step 02 — Codex assisted with the React match centre, responsive design, health integration and frontend testing.
- Step 03 — Codex implemented in-memory scoring and replay, wrote JUnit regression tests and ran the backend checks.
- Step 04 — Codex added JDBC persistence, Flyway and Docker setup and ran PostgreSQL restart, rollback and concurrency tests.
- Step 05 — Codex implemented the demo, V2 migration, replay and socket fan-out, wrote tests and ran local checks. No deployed performance claim.
