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
