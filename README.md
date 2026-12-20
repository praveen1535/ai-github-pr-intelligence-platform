# AI GitHub Pull Request Intelligence Platform

AI-powered code review platform for Java / Spring Boot pull requests. Five specialised
analysis agents (Bug Detection, Security, Performance, Code Quality, Test Coverage) inspect
PR diffs, produce evidence-backed findings mapped to changed lines, calculate a risk score,
generate a PR summary, and route findings through a **human approval workflow** — AI never
publishes to GitHub without approval.

**Stack:** Java 17, Spring Boot 3.3, Next.js + TypeScript, PostgreSQL (H2 demo default),
Docker, GitHub Actions, Render (free).

## Demo mode (honest defaults)

No GitHub OAuth app, LLM key, or paid cloud is required to run the demo:

- Seeded workspace: 3 repositories, 3 pull requests with realistic Java diffs.
- Demo login (Team Lead role). Real GitHub OAuth activates with env config below.
- Agents run locally (rule-based static analysis). Optional LLM enhances summaries only.
- Publishing comments is **simulated/blocked** until `GITHUB_TOKEN` is set — never faked.
- Importing a public GitHub PR URL works unauthenticated via the GitHub API.
- Webhook endpoint works; HMAC verification activates with `GITHUB_WEBHOOK_SECRET`.
- Free-tier data is ephemeral (H2) and re-seeds on restart.

## Architecture

```
GitHub PR / webhook / pasted diff / public PR URL
        │
Spring Boot API ── DiffParser (unified diff → files, added lines + line numbers)
        │
Orchestration ── 5 agents in sequence w/ per-agent timing, dedupe, severity sort
        │
Risk scoring (CRITICAL=25 HIGH=12 MEDIUM=5 LOW=2) + category health scores
        │
PostgreSQL/H2 (15 tables) ── findings, approvals, comments, metrics, audit, notifications
        │
Next.js dashboard ── approve / reject / edit ── publish (GitHub API, token required)
```

Database tables: `users, github_accounts, repositories, repository_settings, webhook_events,
pull_requests, commits, changed_files, code_reviews, review_findings, review_comments,
finding_approvals, analysis_metrics, notifications, audit_logs`.

## What the agents detect (examples)

- **Bug:** `==` string comparison, empty catch, `Optional.get()`, resource leaks, NPE-prone input use
- **Security:** hardcoded secrets, SQL concatenation injection, unprotected endpoints,
  sensitive logging, MD5/SHA-1, unsafe deserialization
- **Performance:** repository/remote calls in loops (N+1), `findAll()` without pagination,
  EAGER fetching, string concat in loops
- **Quality:** TODO/FIXME, `System.out`, generic catch, field injection, oversized files/lines
- **Tests:** changed production class without matching test changes, disabled/meaningless tests

Each finding: title, severity, file, line, description, impact, recommendation,
confidence, evidence snippet, editable GitHub comment.

## API

| Endpoint | Purpose |
|---|---|
| `GET /api/health` | Health |
| `POST /api/auth/demo-login` | Demo session |
| `GET /api/auth/github` | GitHub OAuth start (501 until configured) |
| `GET /api/dashboard` | Stats, recent reviews, severity/agent breakdown |
| `GET/POST /api/repositories`, `PATCH /api/repositories/{id}` | List/search/connect, toggle connected/auto-review |
| `GET /api/pull-requests?q=` , `GET /api/pull-requests/{id}` | PR list/detail, diff, latest review |
| `POST /api/pull-requests/{id}/analyze` | Run five agents |
| `POST /api/pull-requests/manual` | `{title, diff}` paste-a-diff analysis |
| `POST /api/pull-requests/import` | `{url}` import public GitHub PR + analyze |
| `GET /api/findings?status=&severity=` | Approval queue |
| `PATCH /api/findings/{id}` | Approve/reject, edit comment |
| `POST /api/findings/bulk` | Bulk approve/reject |
| `POST /api/findings/{id}/publish` | Publish approved comment (token required) |
| `GET /api/analytics`, `/api/notifications`, `/api/settings` | History, alerts, config status |
| `POST /api/webhooks/github` | GitHub webhook (HMAC + idempotent delivery) |

## Run locally

```bash
# Backend (H2 demo DB, port 8080)
cd backend && mvn spring-boot:run
# Frontend dev (proxies /api to :8080)
cd frontend && npm install && npm run dev
# Or everything in Docker with PostgreSQL
docker compose up --build   # http://localhost:8080
```

## Enable real integrations (environment variables)

```bash
GITHUB_TOKEN=ghp_...                 # publish comments, private repos, higher rate limits
GITHUB_WEBHOOK_SECRET=...            # verify X-Hub-Signature-256
GITHUB_OAUTH_CLIENT_ID=...           # GitHub OAuth app (callback /api/auth/github/callback)
GITHUB_OAUTH_CLIENT_SECRET=...
LLM_API_KEY=sk-...                   # OpenAI-compatible summary enhancement
LLM_BASE_URL=https://api.openai.com/v1
LLM_MODEL=gpt-4o-mini
SPRING_DATASOURCE_URL=jdbc:postgresql://host:5432/printel
SPRING_DATASOURCE_USERNAME=printel
SPRING_DATASOURCE_PASSWORD=...
SPRING_DATASOURCE_DRIVER=org.postgresql.Driver
```

Webhook setup: repository **Settings → Webhooks → Add webhook**, payload URL
`https://<your-host>/api/webhooks/github`, content type `application/json`, secret as above,
events: **Pull requests**. `opened/synchronize/reopened` trigger analysis when the
repository's auto-review toggle is on; duplicate deliveries are ignored.

## Deploy (Render free)

`render.yaml` + `Dockerfile` build one Docker image: Next.js standalone (public PORT) +
Spring Boot jar (internal 8080), same pattern as the AI Copilot. Create a free Docker
web service from this repo; health check `/api/health`.
Note: free instances cold-start and H2 data resets — use PostgreSQL env vars for persistence.
AWS EC2: run the same Docker image / `docker compose` on an instance (manual, optional).

## Tests

```bash
cd backend && mvn test        # diff parser, agents, risk scoring, dedupe
cd frontend && npm run build  # typecheck + production build
```
