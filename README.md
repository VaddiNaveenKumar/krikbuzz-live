# Krikbuzz Live

A responsive cricket match centre with a React frontend and Spring Boot health check.

The Java backend scores and replays one innings in memory. Delivery storage, the
simulator and live updates are pending, so the scorecard and commentary remain empty.

Use JDK 21 and Node.js 24 LTS (24.15 or later in the 24.x series) with npm.

## Run locally

Start the backend in PowerShell from the repository root.

```powershell
Set-Location .\backend
.\mvnw.cmd spring-boot:run
```

Start the frontend in a second PowerShell window from the repository root.

```powershell
Set-Location .\frontend
npm install
npm run dev
```

Open the URL Vite prints, usually [localhost:5173](http://localhost:5173/).

## Tests

Run `.\mvnw.cmd clean verify` from `backend`.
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
