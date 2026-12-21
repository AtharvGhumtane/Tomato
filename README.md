# Tomato Live

Food-delivery dispatch, payment, live SSE tracking, and grounded AI support backend built with **Java 21** and **Spring Boot 3.4**.

## Architecture

Seven application services on a private Docker Compose network (`tomato-net`), backed by PostgreSQL (separate DB & user per persistent service), Redis (GEO + Pub/Sub), and RabbitMQ (durable outbox/inbox events):

| Service | Responsibility |
| --- | --- |
| `gateway` | Public entry point (`:8080`), routing, JWT edge validation, `/docs` |
| `auth` | Authentication, RS256 JWT issuance, evaluation actor provisioning |
| `order` | Orders, items, restaurant snapshots, state machine, idempotency |
| `dispatch` | Rider profiles, capacity, GEO lookup, 30s offers, atomic assignment |
| `payment` | Webhook HMAC verification, deduplication, manual-refund flagging |
| `tracking` | Order-authorized SSE live tracking and ETA estimation |
| `ai-support` | Grounded order-support responses using Gemini via Spring AI |

## Quick Start

1. Copy `.env.example` to `.env` and fill in your secrets (`PAYMENT_WEBHOOK_SECRET`, `GEMINI_API_KEY`, DB/Redis/RabbitMQ passwords).
2. Generate RS256 JWT keypairs into `./secrets/` (never commit `./secrets/`).
3. Build and start:
   ```bash
   mvn clean package -DskipTests
   docker compose up --build -d
   ```

## Build Status

- [x] Phase 1: Repository, Maven multi-module skeleton, Docker Compose, `.env.example`, PostgreSQL init
- [ ] Phase 2: Gateway, Auth & Evaluation Provisioning
- [ ] Phase 3: Order & Payment Services
- [ ] Phase 4: Dispatch & Concurrency Tests
- [ ] Phase 5: Tracking SSE & AI Support
- [ ] Phase 6: Integration, Race Tests & Simulator
