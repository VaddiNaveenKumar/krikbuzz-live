# Krikbuzz Live

A Spring Boot MVC backend runs a continuous cricket demo, persists each ball in
PostgreSQL and serves ordered REST and raw WebSocket replay. The React match centre
follows the simulated `demo` match, including the current over, chase, results
and up to 30 recent deliveries. The header shows feed status. During recovery
the previous score stays visible and Retry starts an immediate attempt.
M4 adds fan predictions and a live, public leaderboard across demo games.

Use JDK 21 and Node.js 24 LTS (24.15 or later in the 24.x series) with npm.

## Run locally

Keep `.env.example` as the public template. Keep real credentials in your
private password manager and supply them through the PowerShell process
variables below. Use the existing password for an initialized database.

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
npm ci # first setup or after a lockfile change
npm run dev -- --host 127.0.0.1 --port 5173 --strictPort
```

Open [127.0.0.1:5173](http://127.0.0.1:5173/). To check the production build locally,
stop that dev command with Ctrl+C, run `npm run build` and then
`npm run preview -- --host 127.0.0.1 --port 5173 --strictPort`.
Vite proxies `/api` and `/ws`. Same-origin sockets and the localhost and 127.0.0.1
Vite origins on port 5173 work by default. Set `KRIKBUZZ_ALLOWED_ORIGINS` to a
comma-separated replacement list of exact origins for other ports or deployments.

## Tests

Run `.\mvnw.cmd clean verify` from `backend` with Docker running. Testcontainers
starts disposable PostgreSQL 16 instances for the persistence and HTTP tests.
No development database or password is required. For the focused suite run
`.\mvnw.cmd "-Dtest=MatchPersistenceTest,ScoreTest,ReplayTest" test`.

Run `npm run test:run`, `npm run lint` and `npm run build` from `frontend`.

## Accounts and simulation

Guests can watch without signing in. For a local reviewer login, choose **Sign in**
then **Create account**. Use a disposable address under `example.test` and a
unique test password. Sign out and sign back in with those details. No email
is sent. A hosted reviewer account is still pending.

| POST | Body | Success | Other responses |
| --- | --- | --- | --- |
| `/api/auth/signup` | JSON with `name`, `email`, `password` | 200, token and fan user | 400 invalid, 409 duplicate |
| `/api/auth/login` | JSON with `email`, `password` | 200, token and user | 400 invalid, 401 incorrect credentials |
| `/api/auth/logout` | None, Bearer header | 204, current session revoked | 401 invalid session |
| `/api/matches/demo/simulate` | None or `{}`, admin Bearer header | 200, one committed ball | 400 invalid body, 401 invalid session, 403 fan, 404 unknown match |

The user object contains `id`, `name`, `email` and `role`. Signup ignores role
claims. Trimmed names allow 1–80 characters. Emails use a lowercased ASCII
address with a dotted domain (254 characters, 64 before @). Passwords must be
nonblank and 8–128 characters, with spaces preserved. String limits use Java
UTF-16 units. Pass `Authorization: Bearer <token>` only on protected requests.
The browser holds the 24-hour token in memory. Reloading signs out locally.
Use **Sign out** to revoke it on the server.

For an optional first admin, set `KRIKBUZZ_ADMIN_EMAIL` and
`KRIKBUZZ_ADMIN_PASSWORD` in the **backend shell only** before starting Spring.
Use `Read-Host -AsSecureString` and the same conversion as the database example.
After creation, stop that server, run the following and restart it.

```powershell
Remove-Item Env:KRIKBUZZ_ADMIN_EMAIL, Env:KRIKBUZZ_ADMIN_PASSWORD
.\mvnw.cmd spring-boot:run
```

Omit both for ordinary startup. Partial configuration or an existing fan at
the address fails startup. A repeat seed leaves the original admin password
unchanged. Simulation is API-only and adds one delivery alongside the clock.
Only `demo` is supported. Never put credentials in frontend variables.

## Predict the next over

Flyway V4 runs on startup with the same setup above. Sign in as a fan, choose
a runs range below the score and submit once. Admins can simulate and watch
but cannot enter. Guests can see the target and rankings. For example, after
the opening ball in game 1, `GET /api/matches/demo/prediction-target` can return

```json
{"game":1,"innings":1,"occurrence":1,"over":2,"seq":1}
```

```http
POST /api/matches/demo/predictions
Authorization: Bearer <token>
Content-Type: application/json

{"innings":1,"over":2,"bucket":"6-10"}
```

Success returns HTTP 200 with the accepted pick, `status:"pending"` and null
runs and points. The browser also sends optional `X-Expected-Occurrence: 1`
to catch stale tabs. Send a single decimal occurrence or omit the header.
Blank, repeated, malformed and overflowing values return 400 without saving.
Later deliveries in the preceding over are fine.
Invalid input returns 400, absent or expired login 401, admin 403 and unknown
match 404. A 409 carries `duplicate_pick`, `already_started`, `wrong_innings`,
`outside_window` or `stale_occurrence`. After an uncertain POST, use authenticated
`GET /api/matches/demo/predictions` for `target`, `pending`, `latest` and your
`standing`. It never replaces a previous pick.

| Over runs including extras | 0-5 | 6-10 | 11+ |
| --- | ---: | ---: | ---: |
| 0–5 | 10 | 3 | 0 |
| 6–10 | 3 | 10 | 3 |
| 11+ | 0 | 3 | 10 |

Both adjacent ranges earn 3. The first event locks the over, including a wide
or no-ball. An innings ending early scores the partial over and voids unstarted
picks in that innings. The final scheduled over opens the next innings' over 1.
An unexpected early finish may leave only one tick before the next innings starts.

`GET /api/matches/demo/leaderboard` returns `{"seq":1,"leaders":[]}` before
anyone scores at this cursor. The top 20 include settled zeros, ordered by
points descending then user ID. Equal scores share rank (1, 1, 3). Each
entry has `rank`, `userId`, `name` and `points`. All games of the match count.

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
origin rejection returns 403. Chat, AI commentary
and Ask the Match are pending. The feed summarizes recorded outcomes and player IDs.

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
