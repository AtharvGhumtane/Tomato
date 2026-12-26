# Tomato Live

Food-delivery backend with rider dispatch, signed payment webhooks, live tracking and grounded AI support. Built with **Java 21** and **Spring Boot 4.1**.

**Live:** <https://tomatolive-app.duckdns.org> · [API docs](https://tomatolive-app.duckdns.org/docs)

**To look around quickly**, open the [tour](https://tomatolive-app.duckdns.org/tour): one click for each role, and seven steps that follow an order from the kitchen to the door.

- [Feature status](#feature-status)
- [Architecture](#architecture), with diagrams, data model and trade-offs in [ARCHITECTURE.md](ARCHITECTURE.md)
- [Run locally](#run-locally)
- [Test logins](#test-logins)
- [Tests](#tests)
- [Deploy with HTTPS](#deploy-with-https)
- [AI usage log](#ai-usage-log)

## Feature status

| | Feature | Status | Where to look |
| --- | --- | --- | --- |
| M1 | Login, four roles, validation, one error format | Done | `auth`, `gateway` |
| M2 | Order states, cancellation, idempotent creation | Done | `order`: `StatusTransitionService`, `OrderService` |
| M3 | Rider locations in Redis GEO, offline after 60 seconds | Done | `dispatch`: `LocationService` |
| M4 | Nearest rider, 30-second offers, capacity, no double assignment | Done | `dispatch`: `DispatchService` |
| M5 | Live tracking over SSE with ETA | Done | `tracking` |
| M6 | Signed, idempotent payment webhook; accept only after payment | Done | `payment`: `WebhookService` |
| M7 | AI support from real order data, delay reasons for operations | Done | `ai-support` |
| G1 | Dispatch race tests | Done | `DispatchRaceTest` |
| G2 | Simulator with 200 orders or more and 100 moving riders | Done | `scripts/Simulator.java` |
| Bonus | Batching, surge-aware assignment, rate limiting | Done | [Bonus features](#bonus-features) |
| Extra | Web app, sign-up, Google login, menus, search, reviews | Done | `web`, `auth`, `order` |

**Not included:** real payments and refunds. The webhook is real, but no payment provider is connected, and refunds are only marked for someone to handle.

## Architecture

Seven backend services and a web app on a private Docker network. PostgreSQL has a separate database and user for each service that stores data, Redis holds rider locations and rate limits, and RabbitMQ carries events between services.

| Service | Responsibility |
| --- | --- |
| `gateway` | Only public entry point (`:8080`): routing, JWT checks, rate limits, CORS, `/docs` |
| `auth` | Login, JWT signing, evaluation actors |
| `order` | Orders, state machine, idempotent creation, payment state |
| `dispatch` | Rider locations and capacity, 30-second offers, atomic assignment, surge handling, batching |
| `payment` | Webhook signature check, replay protection, refund flags |
| `tracking` | Live tracking over SSE, with ETA |
| `ai-support` | Order questions answered by Gemini and checked against real order data |
| `web` | Web app for customers, kitchens, riders and admins |

### How it stays correct

- **No double assignment:** offers and assignments are made in one transaction that locks the job, then the rider. Unique indexes and a capacity check in the database back this up.
- **No lost events:** events are saved in an outbox in the same transaction as the change, then published with broker confirmation. Consumers ignore duplicates.
- **Failed messages:** retried after 5 seconds, 30 seconds and 5 minutes, then moved to `<service>.dlq`.
- **Self-check:** Dispatch compares rider slot counters with real offers and orders every minute and logs `SLOT_MISMATCH` if they differ.
- **AI answers:** an answer that contradicts the real status or invents a time is replaced by one built from verified data. The same happens when Gemini has no key or does not answer within 8 seconds, including a second try.

### Bonus features

- **Rate limiting:** per user, or per IP for login and sign-up. Over the limit returns `429` with `Retry-After`.
- **Surge-aware assignment:** when an area has more waiting orders than free riders, the search widens from 10 to 15 km. When a rider becomes free, the nearby order that waited longest searches first. Admins can see it at `GET /api/admin/dispatch/surge`.
- **Batching:** a rider still on the way to collect one order can get a second if both trips fit together.

### Accounts and restaurants

- **Sign-up:** one account per email. Customers can order at once; restaurants and riders work after an admin approves them. Admins cannot sign up.
- **Several roles:** a rider who also orders food uses the same account. Each role has its own id, so the histories stay separate, and switching role returns a new token.
- **Google login:** OAuth 2.0 authorization code flow with PKCE. If the email already has an account, its password is asked once before linking, because emails are not verified at sign-up. Set `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` to turn it on.
- **Menus:** owners edit their dishes and mark them sold out. The server checks every order against the menu and its prices. Evaluation restaurants have no menu and accept the prices they are sent.
- **Search and reviews:** search by restaurant or dish, vegetarian only, sorted by name, rating or distance. A delivered order can be reviewed once, from the restaurant's page or the order. Everyone signed in sees the name, time, stars and text, and admins can hide a review.

## Run locally

You need Docker with Compose 2.24 or newer, and OpenSSL. Java 21 and Maven are only needed for the tests.

1. Copy `.env.example` to `.env` and replace every `change_me` value.
2. Create the JWT keys. Services do not start without them.
   ```bash
   mkdir -p secrets
   for name in user service; do
     openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out secrets/${name}_jwt_private.pem
     openssl pkey -in secrets/${name}_jwt_private.pem -pubout -out secrets/${name}_jwt_public.pem
   done
   chmod 644 secrets/*.pem   # The containers run as a non-root user and must be able to read them
   chmod 700 secrets
   ```
3. Start everything:
   ```bash
   docker compose up -d --build --wait
   ```
4. Open the web app at <http://localhost:3000>, or the API docs at <http://localhost:8080/docs>.

To pay for orders in the web app, set `DEMO_PAYMENTS_ENABLED=true`. This stands in for a payment provider: the server signs the webhook itself and no money moves.

Never commit `.env` or `secrets/`.

## Test logins

| Role | Login | Password |
| --- | --- | --- |
| Customer | `demo-customer` | `demo1234` |
| Restaurant | `demo-restaurant` | `demo1234` |
| Rider | `demo-rider` | `demo1234` |
| Admin, view-only | `demo-reviewer` | `demo1234` |
| Admin | `demo-admin` | `ADMIN_PASSWORD` from `.env`; the login is off while it is empty |

The admin approves new restaurants and riders and can hide reviews. The view-only admin sees the same pages, with emails and addresses partly hidden, and every change is refused.

`demo-reviewer` needs `DEMO_DATA_ENABLED=true`. This also adds made-up orders, reviews and applications, and closes demo orders that were left unfinished for 30 minutes.

For many test users at once, set `EVAL_ENABLED=true` and call `POST /api/eval/actors`.

To try the API step by step, import `postman/tomato-live.postman_collection.json` and run it from top to bottom. Set its `webhookSecret` variable to your `PAYMENT_WEBHOOK_SECRET`.

## Web app

React and TypeScript, in `web/`. Create an account, or use the [test logins](#test-logins) in separate browser tabs to follow one order from every side: order as the customer, cook it as the kitchen, deliver it as the rider. The rider's "Test ride" drives the route by itself.

```bash
cd web && npm install && npm run dev    # http://localhost:5173, uses the API on port 8080
```

Map tiles come from OpenStreetMap.

## Tests

```bash
mvn verify                              # Needs Docker for the test databases
cd web && npm test                      # Web app
java scripts/Simulator.java 300 60      # 300 orders in 60 seconds, 100 moving riders; ends with PASS or FAIL
```

The simulator needs the running stack with `EVAL_ENABLED=true`, and reads the webhook secret from `.env`. Set `TOMATO_BASE_URL` to test another server.

Result on the live server, measured over the internet on 26 December 2026 with `Simulator.java 300 120` (AWS `m7i-flex.large`: 2 vCPUs, 8 GB):

| | |
| --- | --- |
| Orders | 300 created: 270 delivered, 30 cancelled on purpose |
| Double assignments, riders over capacity | 0 |
| Failed requests | 0, and all 2,696 location updates accepted |
| Time to create an order | p50 53 ms, p95 145 ms, max 428 ms |

## Deploy with HTTPS

Use a Linux server with 8 GB of memory, and point a domain at it. Open ports 80 and 443 only.

1. Follow steps 1 and 2 above on the server. Also set `DOMAIN` in `.env`, and for people who review the project also `EVAL_ENABLED=true` (test actors), `DEMO_PAYMENTS_ENABLED=true` (paying in the web app) and `DEMO_DATA_ENABLED=true` (tour, view-only admin and sample data).
2. Start with the production file, which adds HTTPS, memory limits and daily backups:
   ```bash
   docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build --wait
   ```
3. Open `https://<your domain>` for the web app and `https://<your domain>/docs` for the API.

Set the database, Redis and RabbitMQ passwords before the first start. PostgreSQL and RabbitMQ only read them when their volumes are created.

### Backups

A dump of all databases is written to `backups/` every day, and the newest 7 are kept. Copy them to another machine too. To restore, stop the application services first, then:

```bash
gunzip -c backups/<file>.sql.gz | docker exec -i tomato-postgres sh -c 'psql -U "$POSTGRES_USER" -d postgres'
```

Two errors about the `postgres` user already existing are expected. Any other error needs attention.

## AI usage log

I chose a tool for each stage of the work:

| Stage | Tool | Used for |
| --- | --- | --- |
| Understanding | ChatGPT, Gemini | Learning the problem statement |
| System design | Eraser AI | Drawing and visualizing the architecture |
| First version, 21 December | Google Antigravity with Gemini | Project setup and the early build |
| First review, 22 December | GitHub Copilot | Code review and fixes to the order flow and messaging |
| Main build, from 22 December | Claude Code | Fixes to retries, webhook replays and tracking; rate limiting, surge and batching; HTTPS deployment; web app; accounts, menus, search and reviews; tests and `ARCHITECTURE.md` |

Commits made with Copilot or Claude Code name the tool as co-author. The app itself uses Gemini only to answer support questions.
