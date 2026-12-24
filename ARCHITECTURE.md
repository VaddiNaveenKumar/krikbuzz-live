# Krikbuzz Live architecture

The Spring Boot application lives in `backend/`. `KrikbuzzLiveApplication` starts
embedded Tomcat and loads `HealthController` from the `health` package.

## Health request

```mermaid
flowchart LR
    Client -->|GET /api/health| MVC[Spring MVC]
    MVC --> Controller["HealthController.health()"]
    Controller -->|Map| Jackson
    Jackson -->|200 OK, application/json| Client
```

Spring MVC uses Jackson to serialize the controller's map as `{"status":"ok"}`.

## Testing

`HealthContractTest` starts the application on a random port and sends an
unauthenticated HTTP request. It checks for status 200, the `application/json`
media type and an exact match of the JSON object using JSONAssert in strict mode.
