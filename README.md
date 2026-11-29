# PocketWatch

A personal finance tracker — upload bank statements, get transactions automatically
categorized, track spending across accounts, and get AI-powered insights and chat
about your own financial data.

**Live app:** https://pocket-watch-orpin.vercel.app

## Monorepo structure

```
PocketWatch/
├── PocketWatch-Backend/   Spring Boot 3.5 API (Java 21)
└── PocketWatch-Frontend/  React 18 + Vite SPA
```

## Features

### Auth & accounts
- Email/password registration with mandatory email verification
- JWT auth (access + refresh tokens), silent refresh on the frontend
- "Log out of all devices" and automatic session revocation after a password reset
- Password reset via emailed, time-limited, single-use tokens
- Rate limiting (Bucket4j) per IP and per authenticated user
- Protected routes on the frontend, Spring Security-enforced authorization on the backend

### Transactions
- Manual transaction entry, plus a dedicated cash-expense flow
- Multiple bank account management
- Bulk delete by date range, by month, or by ID list
- Full transaction history with filtering

### Statement upload & parsing
- Upload bank statements as CSV or PDF
- PDF text extraction via Apache PDFBox and Apache Tika
- Normalization layer that maps inconsistent bank-specific formats (dates, columns,
  merchant naming) into one consistent internal schema
- PII masking applied to extracted data before storage
- Async processing with pollable upload status, so large files don't block the request

### Automatic categorization
- Rule engine matching transactions to categories via prioritized keyword/merchant rules
- AI categorization fallback (Groq LLM API) for anything the rules can't confidently classify
- Merchant name normalization and alias lookup

### Analytics
- Monthly income/spend summaries, category breakdowns, top-merchant summaries
- Visualized on the frontend with Recharts

### AI features
- Chat interface grounded in the user's own transaction data
- AI-generated plain-language financial insight summaries

## Tech stack

**Backend**
- Java 21, Spring Boot 3.5 (Web, Security, Data JPA, Validation, Cache, Actuator)
- MySQL-compatible database (local MySQL 8 in dev, TiDB in production), Flyway migrations, Hibernate/JPA
- JWT auth (jjwt), Bucket4j rate limiting
- Apache PDFBox / Tika for statement parsing, Commons CSV for CSV
- Groq API (OpenAI-compatible) for AI categorization, insights, and chat
- Brevo transactional email API (verification, password reset)
- springdoc-openapi (Swagger UI)
- Docker (multi-stage build, non-root runtime user)

**Frontend**
- React 18 + Vite, Tailwind CSS
- React Router v6, TanStack Query, Axios (JWT refresh interceptor)
- Recharts for analytics charts, Framer Motion for animation
- Dark "ledger" aesthetic — ink background, cream content cards, brass accents

## API overview

All endpoints live under `/api/v1`. Interactive docs are at `/swagger-ui.html`.

| Path                       | Purpose                                                                 |
|----------------------------|-------------------------------------------------------------------------|
| `/auth`                    | register, login, refresh, verify email, resend verification, forgot/reset password, logout-all, `me` |
| `/accounts`                | bank account management                                                 |
| `/transactions`            | CRUD, cash expenses, history, bulk delete, recategorize                 |
| `/uploads`                 | statement upload and processing status                                  |
| `/categories`              | transaction categories                                                  |
| `/analytics`               | summary, monthly, by-category, top merchants                            |
| `/ai/chat`, `/ai/insights` | chat and generated insights over your own data                          |

## Local development

### Prerequisites
- Java 21, Docker, Node 18+
- A [Groq](https://console.groq.com) API key and a [Brevo](https://www.brevo.com) API key with a verified sender address

### Backend

Create `PocketWatch-Backend/.env` (never commit it) with:

```
DB_USERNAME=root
DB_PASSWORD=<local mysql root password>
JWT_SECRET=<random string, 32+ characters>
OPENAI_API_KEY=<Groq API key>
BREVO_API_KEY=<Brevo API key>
BREVO_FROM_ADDRESS=<sender verified in Brevo>
BREVO_FROM_NAME=PocketWatch
FRONTEND_URL=http://localhost:5173
CORS_ALLOWED_ORIGINS=http://localhost:5173
```

Then:

```bash
cd PocketWatch-Backend
docker-compose up -d         # starts local MySQL only (reads DB_PASSWORD from .env)

# Spring Boot does not read .env by itself, so export it into your shell first:
set -a; source .env; set +a

./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Runs on `http://localhost:8080`. Swagger UI at `/swagger-ui.html`.

In IntelliJ, set the same variables in the run configuration (or use an EnvFile plugin);
IntelliJ does not load `.env` on its own either.

### Frontend

```bash
cd PocketWatch-Frontend
npm install
cp .env.example .env         # set VITE_API_URL=http://localhost:8080/api/v1
npm run dev
```

Runs on `http://localhost:5173`.

## Testing

```bash
cd PocketWatch-Backend
./mvnw test
```

The suite covers unit tests (services, parsers, categorization, JWT, rate limiting),
repository tests, and MockMvc integration tests.

- Tests run with the `test` profile: an in-memory H2 database in MySQL mode, with
  Flyway disabled and the schema generated by Hibernate.
- External services (`OpenAIClient`, `EmailService`) are mocked, so no real API keys,
  network access, or `.env` file are needed.
- The test profile's config lives in `src/test/resources/application-test.yml`.

## Deployment

| Layer    | Platform | Notes |
|----------|----------|-------|
| Backend  | Render   | Docker build from `PocketWatch-Backend/` (root directory set in the Render service settings) |
| Database | TiDB     | MySQL-compatible managed database; Flyway migrations run on startup |
| Frontend | Vercel   | Root directory set to `PocketWatch-Frontend/`, auto-builds with Vite |
| Email    | Brevo    | Transactional email over the Brevo HTTP API |

Render and Vercel both auto-deploy on push to `main`. Environment variables are set in each
platform's dashboard — never committed to the repo.

> **Note:** on Render's free tier the backend sleeps after inactivity, so the first
> request after a quiet period can take 30–60 seconds while it wakes up.

### Backend environment variables (Render)

| Variable | Required | Description |
|----------|----------|-------------|
| `SPRING_PROFILES_ACTIVE` | yes | `prod` |
| `SPRING_DATASOURCE_URL` | yes | JDBC URL of your TiDB cluster, e.g. `jdbc:mysql://<host>:4000/<db>?sslMode=VERIFY_IDENTITY` (copy the exact host and SSL options from TiDB's "Connect" dialog) |
| `SPRING_DATASOURCE_USERNAME` | yes | TiDB user |
| `SPRING_DATASOURCE_PASSWORD` | yes | TiDB password |
| `JWT_SECRET` | yes | Long random string (32+ chars) used to sign tokens |
| `OPENAI_API_KEY` | yes | Groq API key (the variable keeps the OpenAI-style name because Groq's API is OpenAI-compatible) |
| `OPENAI_MODEL` | no | Defaults to `openai/gpt-oss-20b` |
| `OPENAI_URL` | no | Defaults to Groq's chat completions endpoint |
| `BREVO_API_KEY` | yes | Brevo API key |
| `BREVO_FROM_ADDRESS` | yes | A sender address verified in Brevo |
| `BREVO_FROM_NAME` | no | Defaults to `PocketWatch` |
| `CORS_ALLOWED_ORIGINS` | yes | Live frontend URL |
| `FRONTEND_URL` | yes | Live frontend URL, used in email links |

`PORT` is provided by Render and picked up automatically.

### Frontend environment variables (Vercel)

```
VITE_API_URL   (live backend URL + /api/v1)
```

## Database migrations

Flyway migrations live in `PocketWatch-Backend/src/main/resources/db/migration/`.
They run automatically on application startup, in order, and are never re-run once applied.
Hibernate runs in `validate` mode, so schema changes must always go through a new migration.

## Security notes

- Secrets (DB passwords, API keys, JWT secret) are never committed. Real values live in
  the Render/Vercel dashboards or a local untracked `.env`.
- Email is sent through Brevo's HTTP API rather than SMTP, since most cloud hosts
  block outbound SMTP ports by default.
- Refresh tokens carry a per-user token version, so logging out everywhere or resetting a
  password immediately invalidates every previously issued session.
- Dependencies are periodically checked for known CVEs (e.g. Apache Tika was upgraded
  after a critical XXE vulnerability was found in the previously pinned version).