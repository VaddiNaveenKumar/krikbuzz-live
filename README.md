# Krikbuzz Live

Krikbuzz Live is a Spring Boot backend for a cricket match centre. Its health endpoint reports whether the server is responding.

Requires Java 21 (JDK).

## Run locally

Start the backend in PowerShell from the repository root.

```powershell
Set-Location .\backend
.\mvnw.cmd spring-boot:run
```

Run the automated tests from the repository root in a separate PowerShell window.

```powershell
Set-Location .\backend
.\mvnw.cmd clean verify
```

## Health endpoint

`GET http://localhost:8080/api/health` returns `200 OK` with the following JSON body.

```json
{"status":"ok"}
```

## AI usage log

Step 01 — Codex assisted with backend setup, health endpoint implementation and API contract testing.
