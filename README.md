# Krikbuzz Live

A responsive cricket match centre with a React frontend and Spring Boot health check.

The Java backend stores sequenced deliveries in PostgreSQL and recovers the current
innings by replaying them. Simulation and live delivery are pending. The scorecard
and commentary remain empty.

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
on startup without seeding matches. After stopping Spring, run `docker compose stop db`
from the repository root to retain the data volume.

Start the frontend in a second PowerShell window from the repository root.

```powershell
Set-Location .\frontend
npm install
npm run dev
```

Open the URL Vite prints, usually [localhost:5173](http://localhost:5173/).

## Tests

Run `.\mvnw.cmd clean verify` from `backend` with Docker running. Testcontainers
starts disposable PostgreSQL 16 instances for the persistence and HTTP tests.
No development database or password is required. For the focused suite run
`.\mvnw.cmd "-Dtest=MatchPersistenceTest,ScoreTest,ReplayTest" test`.

Run `npm run test:run`, `npm run lint` and `npm run build` from `frontend`.

## Health endpoint

`GET http://localhost:8080/api/health` returns `200 OK` with the following JSON body.

```json
{"status":"ok"}
```

## AI usage log

- Step 01 — Codex assisted with backend setup, health endpoint implementation and API contract testing.
- Step 02 — Codex assisted with the React match centre, responsive design, health integration and frontend testing.
- Step 03 — Codex implemented in-memory scoring and replay, wrote JUnit regression tests and ran the backend checks.
- Step 04 — Codex added JDBC persistence, Flyway and Docker setup and ran PostgreSQL restart, rollback and concurrency tests.
