# bankingbackend — Credit Union Management System (backend)

Spring Boot API for a single credit union. It serves the staff desktop application (managers and agents) and the collector mobile application. Members do not log in; all actions are performed by authenticated staff.

## Stack

- Java 17, Spring Boot 4.1.2 (Web MVC, Security, Data JPA, AMQP, Validation)
- PostgreSQL with Flyway migrations (`spring.jpa.hibernate.ddl-auto=validate`)
- RabbitMQ for internal asynchronous work (account creation and SMS). All messages go through a transactional outbox (`outbox_events`), so they're never lost if RabbitMQ is down
- Cloudflare R2 (S3-compatible, private bucket `kyc-documents`) for KYC documents
- No OCR: every KYC document is reviewed by a person (owner, 2026-12-24; AWS Textract removed)
- Vynfy for SMS (staff password-reset codes, new-staff welcome SMS, member transaction SMS). Vynfy only accepts international numbers, so stored local numbers (`0241234567`) are sent as `+233241234567`
- JWT (JJWT) for staff authentication
- JasperReports 7 for account statement PDFs (template `src/main/resources/reports/account-statement.jrxml`, DejaVu fonts embedded)

## Prerequisites

- JDK 17
- A PostgreSQL database
- A RabbitMQ broker
- Cloudflare R2 credentials with access to the `kyc-documents` bucket

## Configuration

Settings live in `src/main/resources/application.properties` as environment-variable placeholders. At startup the application also loads a `.env` file from the working directory, if present (it is git-ignored). Never commit real values.

| Area | Variables |
|---|---|
| Database | `POSTGRES_URL`, `DB_USERNAME`, `POSTGRES_ROOT_PASSWORD` |
| JWT | `JWT_SECRET`, `JWT_ACCESS_EXPIRATION` (default 600000, 10 minutes), `JWT_REFRESH_EXPIRATION` (default 86400000, 24 hours), in milliseconds; the same for all staff (owner decision 2026-11-23) |
| RabbitMQ | `RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`, `RABBITMQ_VHOST` (the virtual host; on CloudAMQP, the instance's vhost, not `/`), `RABBITMQ_SSL` (`true` for TLS, as CloudAMQP's port 5671 needs; default `false`) |
| Cloudflare R2 | `S3_ACCOUNT_ID`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_BUCKET_NAME` (renamed from `CLOUD_FLARE_*` and `BUCKET_NAME` on 2026-12-28) |
| Vynfy SMS | `VYNFY_SMS_URL`, `VYNFY_API_KEY`, `VYNFY_SENDER_ID` |
| Outbox | `OUTBOX_RETRY_INTERVAL_MS` (optional, default `5000`): how often unsent RabbitMQ messages are retried |
| Audit log | `AUDIT_RETENTION_CRON` (optional, default `0 15 4 * * *`, Africa/Accra): when entries older than 7 years are deleted |
| Loans | `LOAN_REPAYMENT_CRON` (optional, default `0 30 23 * * *`, Africa/Accra): when due loan installments are taken from members' accounts each day |
| Statements | `CREDIT_UNION_NAME` (default `Credit Union`, a placeholder): the name printed at the top of account statements and reports |
| Password reset website | `PASSWORD_RESET_URL` (default `http://localhost:5173/password-reset`): the separate reset website's page; the new-staff SMS links to it with `?staffId=` added. **Set it on Railway once the site is live**, and add the site's origin to `CORS_ALLOWED_ORIGINS` |
| Collector payments | `COLLECTOR_FINALIZE_INTERVAL_MS` (optional, default `60000`): how often any payment still `PENDING` from the old 10-minute window is applied (payments are now applied on arrival) |
| CORS | `CORS_ALLOWED_ORIGINS` (optional; comma-separated browser origins, no trailing slash. Defaults to the local dev server and the current Vercel app) |
| API docs | `API_DOCS_ENABLED` (optional, default `false`): serve `/v3/api-docs` and Swagger UI. Leave off in production |
| First-manager provisioning | `PROVISIONING_API_KEY` (optional): the API key the company site sends to set up the first manager. At least 32 characters; unset or shorter = provisioning off (404). Set the same value on the company site; remove it here once the first manager exists. See "First manager" |
| Service status | `COMPANY_PUBLIC_KEY` (the company's Ed25519 public key, base64 X.509 DER; not a secret) and `PUBLIC_BASE_URL` (this backend's URL exactly as registered on the company side). Without both, the service-status endpoint answers 404. See "Service status" |

`PUBLIC_URL` is still referenced in the properties file but nothing reads it; KYC documents are stored privately and referenced by object key.

## Running

```bash
./mvnw spring-boot:run     # Flyway applies pending migrations on startup
./mvnw test                # unit tests; no database or broker needed
```

### Tests

- Unit tests use JUnit 5, Mockito and AssertJ (from the Spring Boot test starters) and run with no external services: services, controllers, validation rules, the PDF templates and the scheduled jobs.
- `BankingbackendApplicationTests.contextLoads` starts the full application, so it is skipped unless `POSTGRES_URL` is set in the environment. Tests don't load `.env` (only `main()` does), so export the variables in your shell or IDE run configuration to include it.
- **Build check (CI):** `.github/workflows/build.yml` runs `./mvnw -B test` on GitHub Actions on every push and pull request, with PostgreSQL 16 and RabbitMQ 4 beside the job and dummy values for JWT, R2, AWS and Vynfy (no secrets). So every push also runs `contextLoads`: Flyway applies every migration to an empty database, Hibernate validates the schema (`ddl-auto=validate`) and every bean is wired. A red check means the change doesn't build, a test fails or the app wouldn't start.
- Integration tests of whole flows against PostgreSQL and RabbitMQ are not written yet (decision D1).

### First manager

Owner decisions 2026-12-04 (V48). When an organization registers on the company site, the site calls this backend once to set up its **first manager** and **main branch**:

```
POST /api/v1/provisioning/setup
X-Provisioning-Key: <PROVISIONING_API_KEY>
X-Job-Key: <the company side's job ID>
{ "managerInfo": { "firstName", "middleName"?, "lastName", "dateOfBirth": "yyyy-MM-dd",
                   "phoneNumber": "0XXXXXXXXX", "email", "residentialAddress", "gender": "MALE" | "FEMALE" },
  "branchInfo": { "branchName", "location" } }
→ 201 { "staffId", "jobId", "alreadyProvisioned" }
```

- **Who can call it:** no staff token; the key in `X-Provisioning-Key` instead, compared in constant time. The key is checked before anything else, so a caller without it learns nothing (not even the expected fields). Wrong or missing key → 401; `PROVISIONING_API_KEY` unset or under 32 characters → 404 (provisioning off).
- **Once only:** when a manager already exists, nothing is created and the answer is still 201, with `alreadyProvisioned: true` and that manager's staff ID, so a retried call after a lost reply reads as success. Simultaneous calls run one after the other (database lock).
- **What it creates, in one transaction:** the main branch (`is_main`, one only) and an active MANAGER in it, created like add-staff: same checks (phone format, duplicate name/phone/email → 400/409), a random password nobody sees, and the usual welcome SMS with the password reset link. The manager sets their password on the reset website, then signs in.
- **Audit:** `BRANCH_CREATED` and `FIRST_ADMINISTRATOR_PROVISIONED`, with no actor (system).
- Only the first manager must be on the main branch; later managers can be on any branch (owner).
- The API key is a first step; signed requests may replace it later (owner). Full contract for the company site: project doc "Company Backend doc" and "claude/Company Backend — Session Log".

### Service status

Owner decisions 2026-12-22; company backend contract C.2.2. Bynex Labs suspends or reactivates this credit union with a signed command:

```
PUT /api/v1/provisioning/service-status
{ "command": "<compact JWS, EdDSA>" }
```

- **Checks** (any failure → 401 "Invalid service status command", nothing changes): `alg` exactly `EdDSA`; signature valid with `COMPANY_PUBLIC_KEY`; `iss` `bynexlabs` and `type` `service-status`; `aud` contains `PUBLIC_BASE_URL` exactly; not expired (60 s clock skew); `iat` at most 5 minutes ahead; valid for at most 10 minutes (`exp` − `iat`); `jti` present and never used before; `status` `SUSPENDED` or `ACTIVE`; `reason` at most 500 characters.
- **Answers:** 200 `{ "status" }` (repeating the current status is fine); 400 `SERVICE_STATUS_COMMAND_REQUIRED` when the body has no command; 401 `INVALID_SERVICE_STATUS_COMMAND` as above; 404 `SERVICE_STATUS_DISABLED` when `COMPANY_PUBLIC_KEY` or `PUBLIC_BASE_URL` isn't set.
- **Replays:** each `jti` is stored (`used_service_status_command`, V51) until the command could no longer pass, then deleted.
- **While suspended:** the status is stored in the database (`service_status`, V51), so it survives restarts. Every request gets 403 with `"code": "SERVICE_SUSPENDED"` and "This credit union's service is suspended. Contact Bynex Labs.", sign-in and the password reset website included, except this endpoint and `/actuator/health`. The check runs right after CORS, before any token. The status is cached for 10 seconds; a change takes effect at once on the instance that applied it.
- **API block only:** background jobs and queue consumers keep running, and suspension changes no data.
- **Audit:** `SERVICE_SUSPENDED` / `SERVICE_REACTIVATED`, only when the status really changes.

## API (current)

All endpoints except `/api/v1/auth/**` and `/api/v1/provisioning/**` (API key or signed command instead, see "First manager" and "Service status") require `Authorization: Bearer <access token>`. Only ACTIVE staff can log in, refresh a token or use one. On every request the token's owner is loaded from the database and their current status and roles decide access, so deactivation and role changes take effect immediately; the `roles` claim inside the token is informational only.

Access is set by path and method in `SecurityConfig` (owner decisions 2026-12-22: noun paths under `/api/v1`, state changes as `PATCH …/status`):

| Path | Roles |
|---|---|
| `/api/v1/auth/**` | Public |
| `/api/v1/provisioning/**` | Public, but needs the provisioning API key or a signed service-status command |
| `/actuator/**` (except `/actuator/health`, public) | MANAGER |
| `/api/v1/collectors/me/**` | COLLECTOR, AGENT, MANAGER (managers and agents collect on the mobile app too, 2026-12-29) |
| `POST /api/v1/branches`, `POST /api/v1/staff`, `PUT /api/v1/staff/*`, `PUT /api/v1/staff/*/roles`, `PATCH /api/v1/staff/*/status`, `DELETE /api/v1/staff/*/lock`, `PUT /api/v1/members/*`, `/api/v1/member-update-requests/**`, `POST`/`PUT /api/v1/loan-products…`, `PATCH /api/v1/loan-applications/*/status`, `/api/v1/audit-log-entries`, `/api/v1/ledger/**`, `PUT /api/v1/financial-settings` | MANAGER |
| everything else under `/api/v1/**` | MANAGER, AGENT |
| anything else | any logged-in staff member |

**Create and change answers (owner decisions 2026-12-24):**

- Creating something answers **201** with the created record and a `Location` header holding the path that reads it back (a path such as `/api/v1/staff/900105`, no host). This covers branches, staff, members, KYC uploads (Location: the document image; a re-upload after a rejection is also 201), member update requests, loan products, loan applications, deposits, share purchases, withdrawals, transfers, collector payments and day submissions.
- **Resending** a request already recorded (the same `idempotencyKey` for a transaction or collector payment, or Submit while the day is already waiting) answers **200** with the record from the first time and no `Location`.
- A change (update, status change, unlock, device release, KYC review) answers **200** with the changed record.
- Unchanged: sign-in, token refresh and the password reset steps (200), logout (204), the location batch (200), provisioning setup (201, its own contract).

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/auth/staff/login` | Desktop login with `staffId` and `password`; returns `staffName`, `roles`, `authToken`, `refreshToken`. Collector accounts → 403 `COLLECTOR_MUST_USE_APP`: "Collector accounts can't use the desktop app. Sign in on the Cash Client mobile app instead" |
| POST | `/api/v1/auth/collector/login` | Mobile app login, same response; body adds `deviceId` (the phone's device ID, required for every role: 400 `DEVICE_ID_REQUIRED`). **Every role** since 2026-12-29 (collectors, agents, managers); the app reads `roles`. Collectors only: the first sign-in registers the phone, another phone → 403 until it's released. Once the staff member's day is approved, → 403 until tomorrow. See "Collectors" |
| POST | `/api/v1/auth/staff/refresh` | Body `{ "refreshToken" }`; returns `{ "authToken", "refreshToken" }`. The old refresh token stops working: store the new one. Collector, inactive or unknown accounts, or an ended session → 401. See "Sessions" |
| POST | `/api/v1/auth/collector/refresh` | The same for the mobile app (every role), with `deviceId` in the body; a different or missing `deviceId`, or an inactive or unknown account → 401 |
| POST | `/api/v1/auth/logout` | Body `{ "refreshToken" }`. Signs out this device (both apps): the session's refresh tokens stop working and its access tokens are refused at once. Always 204 |
| POST | `/api/v1/auth/password-reset-codes` | Body `{ "staffId" }`. Texts a 6-digit code (Vynfy) to an ACTIVE staff member. Unknown or inactive staff ID → 400; again within a minute → 409; SMS failure → 500 |
| POST | `/api/v1/auth/password-reset-tokens` | Body `{ "staffId", "code" }`. Code valid 10 minutes, 3 wrong attempts. Returns a short-lived reset token (`JWT_RESET_EXPIRATION`). Wrong or expired code → 400 |
| PUT | `/api/v1/provisioning/service-status` | The company backend only. Body `{ "command": "<signed JWS>" }`; suspends or reactivates the service. See "Service status" |
| PUT | `/api/v1/auth/password` | Body `{ "newPassword", "resetToken" }`. Password 8–72 characters, can't be the current one (409). Invalid reset token → 401 |
| POST | `/api/v1/staff` | MANAGER only. Create a staff member or collector in a branch (`branchId`); roles `MANAGER`, `AGENT`, `COLLECTOR`. `COLLECTOR` can't be combined with another role (400); a branch can have only one active agent (409). **No password** (owner decision 2026-11-15): the backend sets a random one nobody sees, and the new staff member is texted their staff ID; they set their own password through password reset before signing in. See "Adding staff" |
| GET | `/api/v1/branches` | MANAGER and AGENT. Every branch as `[{ "id", "name" }]` (owner decision 2026-11-16), by name, for add-staff and member registration |
| POST | `/api/v1/branches` | MANAGER. Body `{ "name", "location" }` (each at most 255 characters, trimmed). Returns 201 `{ "id", "name" }` with `Location`. A name already used, in any case → 409. Audited (`BRANCH_CREATED`). Owner decision 2026-12-04 |
| POST | `/api/v1/provisioning/setup` | The company backend only, with `X-Provisioning-Key` and `X-Job-Key`. Sets up the first manager and main branch once. See "First manager" |
| GET | `/api/v1/branches/{branchId}` | MANAGER and AGENT. One branch `{ "id", "name" }`; unknown → 404 `BRANCH_NOT_FOUND` |
| GET | `/api/v1/staff` | Staff list: an agent sees their own branch's staff, a manager everyone. Not paginated yet |
| GET | `/api/v1/staff/me` | The signed-in staff member's own profile, same fields as staff details including `branchId` and `branchName`. MANAGER and AGENT; collectors → 403 |
| DELETE | `/api/v1/collectors/{staffId}/device` | Releases a collector's registered phone and signs them out everywhere; their next sign-in registers the new phone. Agents: own branch's collectors (403 otherwise); managers all. No phone registered → 409. Returns 200 with the collector's staff record (no `deviceRegisteredAt`) |
| GET | `/api/v1/staff/{staffId}` | One staff member (404 if unknown) |
| PUT | `/api/v1/staff/{staffId}` | MANAGER only (since 2026-12-28). Replace profile fields: `firstName`, `middleName` (optional), `lastName`, `dateOfBirth` (yyyy-MM-dd), `phoneNumber`, `email`, `residentialAddress` |
| PUT | `/api/v1/staff/{staffId}/roles` | MANAGER only (since 2026-12-28). Body `{ "roles": ["AGENT", …] }`, the complete new role set; takes effect on the staff member's next request |
| PATCH | `/api/v1/staff/{staffId}/status` | MANAGER only (since 2026-12-28). Body `{ "status": "INACTIVE" }` blocks API access immediately; `{ "status": "ACTIVE" }` reactivates. Other values → 400 |
| GET | `/api/v1/members/search?query=&branchId=&page=0&size=20` | Search members of **every branch** by part of a name, part of a phone number, or an exact account number (owner decisions 2026-11-23); with `branchId`, only that branch's members (2026-12-28): Managers any branch, Agents only their own (another branch → 403 `OTHER_BRANCH_NOT_ALLOWED`; an Agent with no branch → 403 `NO_BRANCH_ASSIGNED`). Each row: `memberId`, names, `branchId`, `branchName`, `membershipStatus`, `accounts` (number, type, status; no balances) and `phoneNumber`, which is null for an agent looking at another branch's member. A query is required (400); page size at most 100; sorted by last name |
| GET | `/api/v1/members?status=&branchId=&page=0&size=20` | Member list, newest first (owner decisions 2026-11-23). Managers: every branch, or one with `branchId`. Agents: their own branch only (another `branchId` → 403). Optional `status` (`PENDING`, `ACTIVE`…). Same rows as search, phone included; page size at most 100 |
| GET | `/api/v1/members/{memberId}` | Member details, `branchId`, `branchName`, `registeredByStaffId`, `limitedView` and `accounts` (`accountNumber`, `accountType`, `status`; no balances). When an agent opens another branch's member (or has no branch), `limitedView` is true and `dateOfBirth`, `residentialAddress`, `occupation` and `registeredByStaffId` are null (owner, 2026-12-28). Every member profile answer (create, update) carries `branchId`, `branchName` and `limitedView: false` |
| POST | `/api/v1/members` | Register a member (status `PENDING`) and queue creation of a shares account plus the selected `SAVINGS` or `CURRENT` account, both inactive with zero balance. Returns 201 with the member profile; `accounts` is empty until the queue has opened them. Optional `idempotencyKey` (at most 100 characters, one per registration, re-sent unchanged on a retry): a resend answers 200 with the member it created (with any accounts opened since); the same key with a different phone, name or branch → 409 `IDEMPOTENCY_KEY_REUSED`; two at once → 409 `IDEMPOTENCY_KEY_IN_PROGRESS` for the second (2026-12-28) |
| POST | `/api/v1/members/{memberId}/kyc-document` | Multipart: `documentType` (`ECOWAS_CARD`, `VOTER_CARD`), `idNumber` (unique; Ghana Card format `GHA-123456789-0`), `file` (**JPEG or PNG, at most 5 MB**). Creates the KYC record in `MANUAL_REVIEW` for staff to approve or reject (no automated check since 2026-12-24). One KYC record per member; after a manual rejection only the staff member who registered the member may upload a replacement |
| GET | `/api/v1/members/{memberId}/kyc-document` | The document image, streamed from the private bucket (`Cache-Control: no-store`); each view is logged. Managers: any member. Agents: their own branch's members (else 403 `MEMBER_NOT_IN_YOUR_BRANCH`) |
| PUT | `/api/v1/members/{memberId}` | Body `{ "phoneNumber", "residentialAddress", "occupation" }`, the only member fields that can change after registration. Managers still update directly |
| GET | `/api/v1/member-update-requests?status=PENDING&page=0&size=20` | Proposed member updates by status, newest first, with the member's current and proposed values |
| GET | `/api/v1/member-update-requests/{requestId}` | Manager. One proposal with its outcome; unknown → 404 `UPDATE_REQUEST_NOT_FOUND` |
| PATCH | `/api/v1/member-update-requests/{requestId}/status` | `{ "status": "APPROVED" }` applies the change (same checks as the direct update) and texts the member; managers may review their own proposal (owner, 2026-11-24). `{ "status": "REJECTED", "reason" }`: reason required (400 `REJECTION_REASON_REQUIRED`). Already reviewed → 409 |
| POST | `/api/v1/members/{memberId}/update-requests` | MANAGER or AGENT: propose new `phoneNumber`, `residentialAddress`, `occupation` for a member of any branch. Nothing changes until approved. No change → 400; phone of another member or a proposal already waiting for this member → 409 |
| GET | `/api/v1/staff/me/member-update-requests?page=0&size=20` | The signed-in staff member's proposals with status and rejection reason |
| GET | `/api/v1/kyc-reviews?status=MANUAL_REVIEW&page=0&size=20` | KYC records with the given status, oldest first. Managers: every branch. Agents: their own branch's members (owner, 2026-12-24) |
| GET | `/api/v1/members/{memberId}/kyc` | One member's KYC record. Managers: any member. Agents: their own branch's members (else 403 `MEMBER_NOT_IN_YOUR_BRANCH`) |
| PATCH | `/api/v1/members/{memberId}/kyc/status` | `{ "status": "VERIFIED" }` marks KYC verified and activates the member and their accounts. `{ "status": "REJECTED", "reason" }` marks the document `REJECTED` (reason required, 400 `REJECTION_REASON_REQUIRED`); the member stays `PENDING`. Managers review any member; agents their own branch's members, including members they registered (owner, 2026-12-24, to share the load; the audit log records who decided). Another branch's member → 403 `MEMBER_NOT_IN_YOUR_BRANCH` |
| POST | `/api/v1/deposits` | Cash deposit into a savings or current account. See "Transactions and ledger" |
| POST | `/api/v1/share-purchases` | Cash share purchase into the member's shares account |
| POST | `/api/v1/withdrawals` | Cash withdrawal from a savings or current account; fee on top. Any member, at any branch's office: a member withdraws at the nearest branch |
| POST | `/api/v1/transfers` | Transfer between two savings or current accounts, same member or two members |
| GET | `/api/v1/transactions/{transactionId}` | One transaction, any branch (as for account history); unknown → 404 `TRANSACTION_NOT_FOUND` |
| GET | `/api/v1/accounts/{accountNumber}` | Account balances, type, status and owner |
| GET | `/api/v1/accounts/{accountNumber}/transactions?page=0&size=20` | The account's transactions, newest first, `size` 1–100. Includes transfers into it and first deposits that bought its shares |
| GET | `/api/v1/accounts/{accountNumber}/statement?from=2026-11-01&to=2026-11-30` | Account statement as a PDF download (see "Account statements"). Managers any member, agents their own branch (403 otherwise). `from` and `to` required, any range |
| GET | `/api/v1/loan-products` | Loan products: agents see active ones, managers all. See "Loans" |
| GET | `/api/v1/loan-products/{productId}` | One product; agents only while it is active (otherwise 404 `LOAN_PRODUCT_NOT_FOUND`) |
| POST | `/api/v1/loan-applications` | Manager or agent: apply for a member of any branch: `{ "memberId", "productId", "amount", "termMonths", "guarantorMemberIds": [], "purpose", "idempotencyKey" }`. `idempotencyKey` is optional (2026-12-28): a resend answers 200 with that application as it stands now (even after review); the same key with a different member, product, amount or term → 409 `IDEMPOTENCY_KEY_REUSED`; two at once → 409 `IDEMPOTENCY_KEY_IN_PROGRESS` |
| GET | `/api/v1/loan-applications?status=&memberId=&page=0&size=20` | Applications, newest first |
| GET | `/api/v1/loan-applications/{applicationId}` | One application with its guarantors (and `loanId` once approved) |
| GET | `/api/v1/members/{memberId}/loans` | A member's loans with paid, outstanding and overdue totals |
| GET | `/api/v1/loans/{loanId}` | One loan with its monthly installments |
| POST | `/api/v1/loan-products` | Manager: create a product (name, `interestRatePercent` a year, min/max amount, max term, processing fee type and value, guarantors required, active) |
| PUT | `/api/v1/loan-products/{productId}` | Manager: replace a product's terms, including `active` |
| PATCH | `/api/v1/loan-applications/{applicationId}/status` | Manager. `{ "status": "APPROVED", "approvedAmount"? }` (never above the request; leave it out for the amount asked) pays the loan in at once; managers may approve an application they entered. `{ "status": "REJECTED", "reason" }`: reason required (400 `REJECTION_REASON_REQUIRED`) |
| GET | `/api/v1/reports/transactions?from=&to=&branchId=` | Daily transactions report (JSON); `/pdf` at the end of the path for the PDF. See "Reports" |
| GET | `/api/v1/reports/collector-collections?from=&to=&branchId=` | Collector collections report (JSON, or `/pdf`) |
| GET | `/api/v1/reports/loan-portfolio?branchId=` | Loan portfolio, loans being repaid now (JSON, or `/pdf`) |
| GET | `/api/v1/audit-log-entries?from=&to=&actorStaffId=&action=&targetType=&targetId=&page=0&size=20` | Manager: audit log, newest first; every filter optional, `from`/`to` instants (`to` exclusive) |
| DELETE | `/api/v1/staff/{staffId}/lock` | Manager: unlock an account locked after 5 wrong passwords (409 if it isn't locked) |
| GET | `/api/v1/collectors/me/members?branchId=` | Members in one branch (`branchId` optional, default: the signed-in staff member's own branch; managers may pass any branch, collectors and agents another branch → 403 `OTHER_BRANCH_NOT_ALLOWED`) with their savings and shares accounts (`memberName`, `accounts[]` of `accountNumber` and `accountType`); no other details, no balances |
| POST | `/api/v1/collectors/me/payments` | Collector: body `{ "idempotencyKey", "type": "SAVINGS" or "SHARES", "accountNumber", "amount", "description", "createdAt", "updatedAt" }` (phone times, both required). Applied on arrival. See "Collector recording" |
| GET | `/api/v1/collectors/me/payments?date=2026-11-14` | Collector: their payments for a day (default today) with counts and totals |
| GET | `/api/v1/collectors/me/payments/{transactionId}` | Collector: one of their own payments; anyone else's → 404 `TRANSACTION_NOT_FOUND` |
| POST | `/api/v1/collectors/me/locations` | Collector: location points `{ "points": [{ latitude, longitude, accuracyMeters, batteryPercent?, trigger: EVERY_5_MIN \| PAYMENT, paymentIdempotencyKey (PAYMENT only), recordedAt }] }`, up to 500 a call; re-sent points stored once. Returns `{ stored, duplicates }` |
| GET | `/api/v1/collectors/{staffId}/locations?date=` | A collector's points for a day (default today) in time order, with each PAYMENT point's payment (type, amount, status, member name, account number). Agents: own branch's collectors (403 otherwise); managers all |
| POST | `/api/v1/collectors/me/submissions` | Collector: close one day and submit its payments not yet handed in. Optional body `{ "date": "2026-12-29" }` for an earlier day the collector missed; no body or no date: today (one submission per day since 2026-12-30). A day not yet come → 400 `SUBMISSION_DATE_IN_FUTURE`; an earlier day with nothing to submit → 409 `NOTHING_TO_SUBMIT`; an approved day → 409 `COLLECTIONS_ALREADY_APPROVED`. Collectors only: managers and agents → 403 `SUBMISSION_NOT_NEEDED` (2026-12-29). See "Daily submission" |
| GET | `/api/v1/collectors/me/unsubmitted-collections` | Collector: their days with payments not yet submitted, oldest first: `date`, `paymentCount`, `amount` (completed), `failedCount`, `failedAmount` (and their own staff ID, name, branch). Each day is submitted on its own (2026-12-30) |
| GET | `/api/v1/collectors/me/submissions/{submissionId}` | Collector: one of their own submissions with its payments; anyone else's → 404 `SUBMISSION_NOT_FOUND` |
| GET | `/api/v1/collectors/me/submissions?page=0&size=20` | Collector: their submissions and outcomes, newest first |
| GET | `/api/v1/collector-submissions?status=SUBMITTED&page=0&size=20` | Collector submissions by status (`SUBMITTED`, `APPROVED`). Agents: their branch's collectors only; managers: every branch |
| GET | `/api/v1/collector-submissions/{submissionId}` | One submission with the payments it covers (agents: own branch, 403 otherwise) |
| GET | `/api/v1/unsubmitted-collections?branchId=` | Collectors' days with payments not yet submitted, oldest first, for the office to chase (2026-12-30): `collectorStaffId`, `collectorName`, `branchId`, `branchName`, `date`, `paymentCount`, `amount`, `failedCount`, `failedAmount`. Managers: every branch, or one with `branchId`; agents: their own branch (another → 403 `OTHER_BRANCH_NOT_ALLOWED`). Only collectors count (managers' and agents' mobile payments are office cash) |
| PATCH | `/api/v1/collector-submissions/{submissionId}/status` | Body `{ "status": "APPROVED", "countedAmount" }`, the cash counted (`APPROVED` is the only status that can be set). Less than the expected cash → 409 (no shortages, owner decision 2026-11-23). Moves it to Cash on Hand, records any surplus, signs the collector out until tomorrow. |
| GET | `/api/v1/ledger/trial-balance` | Debit and credit totals and balance for every postable GL account; `balanced` should always be true |
| GET | `/api/v1/financial-settings` | Managers and agents: the fees and limits with `version` (see "Financial settings") |
| PUT | `/api/v1/financial-settings` | MANAGER only: replace every setting, sending the `version` last read; 409 `SETTINGS_CHANGED` when someone saved in between |

Staff responses contain `staffId`, `firstName`, `middleName`, `lastName`, `dateOfBirth`, `phoneNumber`, `email`, `residentialAddress`, `branchId`, `branchName`, `deviceRegisteredAt` (collectors: when the current phone was registered, null if none), `status`, `roles`, `createdAt` and `updatedAt`. They never include the password.

### Error responses

Every error uses the same JSON body (owner decisions 2026-12-22, as the company backend), built by `ErrorBodyFactory`:

```json
{
  "timestamp": "2026-12-22T09:30:00.123Z",
  "status": 401,
  "error": "Unauthorized",
  "message": "Sign in required, or your session has expired",
  "path": "/api/v1/staff/me",
  "code": "SIGN_IN_REQUIRED"
}
```

- `timestamp` is UTC, with `Z`.
- `code`: every error carries a specific code from the `ErrorCode` enum (owner-approved table, 2026-12-22), e.g. `MEMBER_PHONE_TAKEN`, `INSUFFICIENT_BALANCE`, `SESSION_ENDED`. Apps should branch on `code`; `message` is English text to show as a fallback. Codes are never renamed.
- Validation failures (400) have the field → message map as `message`, and no code. The same goes for the provisioning setup's own field checks (`ValidationFailedException`).
- Errors Spring raises have fixed codes: `SIGN_IN_REQUIRED` (401, no or expired token), `ACCESS_DENIED` (403, role not allowed), `INVALID_CREDENTIALS` (401), `ACCOUNT_LOCKED` (403), `RESOURCE_NOT_FOUND` (404, unknown path), `METHOD_NOT_ALLOWED` (405), `UNSUPPORTED_MEDIA_TYPE` (415), `MALFORMED_BODY`, `INVALID_PARAMETER`, `MISSING_PARAMETER`, `MISSING_PART` (400), `KYC_DOCUMENT_TOO_LARGE` (413), `INTERNAL_ERROR` (500). While suspended: `SERVICE_SUSPENDED` (403).
- The security filters' 401/403 bodies are written with the JSON mapper (`ErrorBodyFactory.write`) and fixed messages: "Sign in required, or your session has expired" / "You do not have permission to perform this action".

| Status | When |
|---|---|
| 400 | Validation failure (`message` is a field → message map), malformed or missing JSON body, missing parameter or multipart part, wrongly typed value (e.g. a bad UUID in the path), invalid staff or member phone number (must be exactly 10 digits starting with 0), staff date of birth not in yyyy-MM-dd format, unknown staff role, staff list `page`/`size` out of range |
| 401 | Wrong staff ID or password (an inactive account gets the same response), invalid, used or revoked refresh token, a missing/expired access token, an access token from a session that has ended (logout, daily approval, password reset, deactivation, role change), or a token belonging to staff who are no longer active |
| 403 | Authenticated, but the staff member's role isn't allowed to call the endpoint, or a rule limits the action to a particular staff member (KYC re-upload after rejection) |
| 404 | Unknown path, or a record that doesn't exist (e.g. an unknown staff ID or member, or manual KYC approval for an unknown member) |
| 405 | HTTP method not supported by the endpoint |
| 415 | Request body that isn't JSON ("Send the request body as application/json") |
| 413 | Uploaded file larger than 5 MB |
| 409 | Duplicate staff (name + date of birth, phone, email), duplicate member phone, a second KYC submission for the same member; an manager deactivating themselves or removing their own `MANAGER` role; any change that would leave no active manager |
| 500 | Anything unexpected; the body never contains internal details, which are logged instead |

Services raise `BadRequestException`, `ConflictException`, `ResourceNotFoundException`, `UnauthorizedException`, `InternalServerError` and others (all extend `ApiException` in the `exception` package), each with an `ErrorCode` (required), and `GlobalExceptionHandler` builds the body. Success response bodies are unchanged.

## Sessions

Owner decisions 2026-11-15, following standard practice for refresh tokens:

- **Stored refresh tokens.** A refresh token is a random string; only its SHA-256 hash is kept (`refresh_token`, V39). Each login starts a session; its tokens all expire when the first one would (`JWT_REFRESH_EXPIRATION` after login): refreshing doesn't make a session longer.
- **Rotation.** Every refresh returns a new refresh token, and the old one stops working. The apps must store the new one each time and send **one refresh at a time**.
- **Stolen-token detection.** If a token that was already swapped is used again, someone has a copy: the whole session ends (all its tokens revoked, its access tokens refused). One exception: the same old token sent again within `AUTH_REFRESH_RETRY_GRACE_SECONDS` (default 30), before the new one was used, is treated as the app retrying a refresh whose response it never got, and gets a fresh token instead.
- **Ending sessions.** `logout` ends that device's session. Approving a collector's daily submission, a password reset, deactivation and a role change end **all** of the staff member's sessions.
- **Immediate effect.** Ending a session sets `staffs.sessions_valid_after`. Access tokens issued before it are refused on the next request (401), instead of working until they expire. Other devices whose sessions are still valid just refresh once.
- **Housekeeping.** Expired tokens are deleted 30 days after expiry (`AUTH_REFRESH_TOKEN_CLEANUP_CRON`, default 03:30 daily).

## Adding staff

Owner decisions 2026-11-15 (desktop spec section 16):

1. `POST /api/v1/staff` takes no `password`. The backend stores a BCrypt hash of a random 256-bit password that nobody sees or receives, so the account can't be signed into yet.
2. After the staff member is saved, they're texted (through the outbox and `staff_sms_queue`, sent only after the save commits; 3 retries, then `staff_sms_dead_letter_queue`):
   *"Hello Ama, you've been added as staff at Tarkwa branch. Your staff ID is 900123. Set your password at https://reset.example.com/password-reset?staffId=900123 before you sign in."* (link added 2026-11-24; built from `PASSWORD_RESET_URL`, the separate reset website)
3. They set their password with the reset flow (`POST /api/v1/auth/password-reset-codes` → `POST /api/v1/auth/password-reset-tokens` → `PUT /api/v1/auth/password`), then sign in.
4. `GET /api/v1/branches` lists branches for the branch step.

## Collectors

Collectors are staff accounts (owner decision 2026-11-14): a row in `staffs` with a branch and **only** the `COLLECTOR` role. They're created with `POST /api/v1/staff` (MANAGER only) and get a staff ID from the same counter as everyone else. The separate `collector` table and entity were removed; V36 drops the table.

- **Sign-in:** the mobile app uses `POST /api/v1/auth/collector/login` and `/collector/refresh`, which accept every role since 2026-12-29; the desktop app's `/staff/login` and `/staff/refresh` refuse collectors. Wrong passwords and inactive accounts get 401 on both. Once today's submission is approved, mobile sign-in → 403 until tomorrow (Africa/Accra).
- **Managers and agents on the mobile app (owner, 2026-12-29):** they record payments and send location points (the same 15-minute rule) like collectors, but **submit no day and need no approval**: they sign out when done, and `POST /api/v1/collectors/me/submissions` → 403 `SUBMISSION_NOT_NEEDED` ("Only collectors submit their day"). Their payments are office cash from the start, booked like a counter deposit or share purchase (debit **1010 Cash on Hand**), not 1015. Agents work with their own branch's members, managers with any branch's. They aren't tied to one phone. Their trail shows at `GET /api/v1/collectors/{staffId}/locations` like a collector's.
- **Requests:** a collector's access token works like any staff token. Roles are read from the database on every request, so deactivating a collector cuts them off immediately.
- **Branch rules:** a branch has at most **one active agent** and any number of collectors. Checked when adding staff, changing roles and reactivating (409); the branch row is locked during the check so two changes can't both pass. Deactivating an agent frees the branch for a new one.
- **Roles:** `COLLECTOR` can't be combined with `MANAGER` or `AGENT` (400) when adding staff and when replacing roles.

## RabbitMQ messaging

- Exchange `cash_client_ecosystem` with the queues `default_share_account_queue`, `other_account_creation_queue`, `transaction_sms_queue` (member SMS after each transaction), `staff_sms_queue` (new-staff welcome SMS) and `member_sms_queue` (member notices such as an approved details change); new queues are simply created on start-up.
- **Retries and dead letters:** a message whose listener throws gets 3 retries (1 s, 2 s, 4 s). After that it's rejected and moved to its dead-letter queue (`default_share_account_dead_letter_queue`, `other_account_creation_dead_letter_queue`, `transaction_sms_dead_letter_queue`, `staff_sms_dead_letter_queue` or `member_sms_dead_letter_queue`) through the exchange `cash_client_ecosystem_dead_letter`, keeping its original routing key. Failed messages never loop forever. Inspect dead-letter queues in the RabbitMQ management UI.
- **Duplicates:** messages come from the outbox and carry its ID as the AMQP message ID. The account-creation consumers record that ID in `processed_messages` in the same transaction as the account, and skip a message they've already handled. The SMS consumer can't put an SMS in a database transaction, so it checks `processed_messages`, sends, then records the ID; a crash in between can send one SMS twice.

- **KYC is reviewed by staff only (owner, 2026-12-24):** an upload saves the document to R2 and the record in `MANUAL_REVIEW`; nothing is queued. The `kyc_verification_queue` and its dead-letter queue are no longer declared: after deploying, they can be deleted from the RabbitMQ management UI (any message left in them is no longer needed).

> **One-time step when upgrading from a version before 2.2:** the three work queues now carry a dead-letter argument, and RabbitMQ refuses to redeclare an existing queue with different arguments. Once they're empty, delete `default_share_account_queue`, `other_account_creation_queue` and `kyc_verification_queue` in the RabbitMQ management UI (or `rabbitmqctl delete_queue <name>`) before starting the new version, which recreates them. Messages waiting in the outbox aren't affected.

## Actuator and API docs

- **Actuator:** only `/actuator/health` and `/actuator/info` are exposed. `/actuator/health` answers without a token with the status only (UP/DOWN), for the host's health check (owner, 2026-11-24); details (database, RabbitMQ, disk) only with a MANAGER token (`management.endpoint.health.roles`). `/actuator/info` needs a MANAGER token (401 without, 403 for other roles). Every other actuator endpoint (env, beans, configprops, heapdump, …) is off.
- **API docs:** set `API_DOCS_ENABLED=true` to serve the OpenAPI description at `/v3/api-docs` and Swagger UI at `/swagger-ui.html`. Off by default. When on, these pages are public, so keep it off in production. In Swagger UI, use **Authorize** with an access token from login to try endpoints.

## Collector recording

Collectors take two kinds of payment in the field (owner decisions 2026-11-07 and 2026-11-14): **`SAVINGS`**, a deposit into the member's savings account, and **`SHARES`**, a share purchase into their shares account. One endpoint, `POST /api/v1/collectors/me/payments`, with `type` in the body. Collectors never handle withdrawals: a member who wants to withdraw goes to the nearest branch, where staff record a normal withdrawal (owner decision 2026-11-15; the earlier withdrawal requests were removed, V38).

**Rules:**
- Any member in the collector's own branch (403 otherwise). The account and member must be ACTIVE (409).
- The member's **first deposit must be made at the office** (409 until then).
- `type` must match the account: SAVINGS → savings account, SHARES → shares account (400).
- `idempotencyKey` is made once per payment by the app; re-sending it (retry or offline sync) returns the payment as saved. The re-sent request must match it (account, type, amount); a key reused for a different payment → 409, so it can't be silently swallowed. Two requests with the same key arriving together are handled one after the other (a PostgreSQL advisory lock on the key), so the second gets the payment rather than an error.

**Final on arrival (owner decision 2026-11-23, V45):**
1. The app keeps a new payment for **5 minutes**, during which the collector can correct it in the app. The backend counts no window and has no correction endpoint (the old `PUT` was removed).
2. The app then sends it with the phone's `createdAt` (when the cash was taken) and `updatedAt` (last correction in the app; the same as `createdAt` if never corrected). Either more than 5 minutes ahead of the server clock, or `updatedAt` before `createdAt` → 400.
3. The backend applies it straight away and stores `receivedAt` (server time): balance up, journal posted (cash debited to **1015 Cash with Collectors**), status `COMPLETED`, member SMS. If the account was frozen or closed meanwhile, the payment is marked `FAILED` with `failureReason` instead, since the cash is already with the collector.
4. The phone's `createdAt` decides the collector's day (day summary, submission) and the date on statements.
5. A payment can arrive any time before its day is submitted: one created before the collector's latest submission → 409.
6. Payments saved `PENDING` under the old 10-minute window are applied by `ScheduledJobs` (every `COLLECTOR_FINALIZE_INTERVAL_MS`).


**Day summary:** `GET /api/v1/collectors/me/payments?date=` lists the collector's payments for the day with the number of payments and savings, shares and overall totals (failed payments not counted).

### One phone per collector (owner decisions 2026-11-23)

- The app reads the phone's own device ID and sends it as `deviceId` at collector sign-in and refresh (owner decision 2026-11-23, replacing an app install ID). The backend stores it as given and compares it exactly.
- The first sign-in registers the phone. Signing in on another phone → 403 until the branch's agent or an manager releases it (`DELETE /api/v1/collectors/{staffId}/device`), which also signs the collector out everywhere.
- Each collector session is bound to its phone: its refresh token works only with the same `deviceId`.

### Location (owner decisions 2026-11-23)

- The app sends a point every 5 minutes and on each payment (`POST /api/v1/collectors/me/locations`), with offline points in batches when the connection returns.
- **No location, no payment:** a new payment is refused (409) unless a point was taken (phone time) within 15 minutes of the payment's `createdAt`, so the app must send its points before its payments.
- The office sees a collector's day trail with payments placed on it; agents for their own branch, managers for all.
- Points are deleted 90 days after they were taken (`COLLECTOR_LOCATION_CLEANUP_CRON`, default 03:45 daily).

### Daily submission

Owner decisions 2026-11-15:

1. **The collector closes the day** with `POST /api/v1/collectors/me/submissions`. The app first sends every payment still in its 5-minute window (owner decision 2026-11-23). **One submission per day** (owner, 2026-12-30; V55 `collection_date`): it covers that day's payments not yet submitted (by the phone's `createdAt`). A day the collector missed stays in `GET /api/v1/collectors/me/unsubmitted-collections` and is submitted on its own with `{ "date" }`, then approved separately. In each submission `COMPLETED` payments make up `expectedAmount`; `FAILED` ones are counted separately (`failedCount`, `failedAmount`) for the approver. Submitting again while waiting returns the same submission. The app must sync offline payments before submitting.
2. **No more recording for that day.** Once today is submitted, new payments → 409 until it's approved; a payment the phone made on any day already submitted → 409 `PAYMENT_BEFORE_SUBMISSION`. An earlier day waiting for approval doesn't stop today's recording. Retries of payments already saved still return them.
3. **Approval.** The agent of the collector's branch (403 for another branch) or a manager counts the cash and approves with `countedAmount`. A handover transaction (`COLLECTOR_HANDOVER`, no member account) posts: debit **1010 Cash on Hand** with the cash counted, credit **1015 Cash with Collectors** with the expected amount, and credit **2030 Cash Overages (Suspense)** with any surplus. **No shortage is allowed** (owner decision 2026-11-23): a count below the expected cash is refused (409) and the submission stays waiting until the collector hands in the full amount. A day with nothing expected can be approved with 0, posting nothing. An approved submission is final (database trigger); approving again with the same amount returns it, a different amount → 409.
4. **Sign-out.** Approving **today's** day ends all the collector's sessions at once, and mobile sign-in is refused (403) for the rest of the day. Approving an earlier, missed day signs nobody out (owner, 2026-12-30).
5. **Reminders (owner, 2026-12-30).** At **19:00** (`app.collector.submission-reminder-cron`, default `0 0 19 * * *`, Africa/Accra) every active collector with payments not yet submitted gets an SMS listing each waiting day ("Dear KOFI, you have payments not yet submitted: GHS 200.00 from 2 payment(s) on 29 Dec 2026; …"). At **07:00** (`app.collector.missed-day-notice-cron`, default `0 0 7 * * *`) each branch's active agent gets the branch's collectors with a day before today still unsubmitted, and every active manager gets all branches' (up to 5 collectors named, the rest counted). Both are staff SMS through the outbox. Their times can be changed with those settings on the host without touching `application.properties`.


## Financial settings

Settings the credit union changes without a code change live in the `financial_settings` table (V31), one row. Managers will edit them from the desktop app; the backend reads them through `FinancialSettingsService`.

| Setting | Meaning | Starts as (V54) |
|---|---|---|
| `initialShareAmount` | Fixed amount (GHS) taken from a member's first deposit for the mandatory share purchase | 0 |
| `minFirstDeposit` | A member's first deposit must be at least this (GHS); can't be below `initialShareAmount` | 0 |
| `withdrawalMinBalance` | Balance an account must keep after a withdrawal (GHS) | 0 |
| `withdrawalDailyLimit` | Most that can be withdrawn from one account per day (GHS) | 0 |
| `withdrawalFeeEnabled` | Whether the withdrawal fee is charged | null |
| `withdrawalFeeType` | `FLAT` (GHS per withdrawal) or `PERCENTAGE` (of the amount withdrawn) | null |
| `withdrawalFeeValue` | GHS for `FLAT`; percent for `PERCENTAGE` (1.5 = 1.5%, at most 100). A percentage fee is rounded to 2 decimal places, half up | 0 |
| `loanMinMembershipMonths` | A member must have been registered this many months before they can apply for a loan (V46) | 0 |

The credit union hasn't given its rules yet, so every setting starts empty (V54, owner 2026-12-28): numbers 0, the two fee choices null, and `configured` false. **Until a manager saves the settings once, the backend refuses other changes** with 409 `FINANCIAL_SETTINGS_NOT_SET` ("A manager must set the financial settings first"), for managers, agents and collectors alike. Still allowed before then: every `GET`; `/api/v1/auth/**` (sign-in, refresh, logout, password reset); `/api/v1/provisioning/**`; `PUT /api/v1/financial-settings`; staff (`POST /api/v1/staff`, editing, roles, status, unlocking); branches (`POST /api/v1/branches`). The check is `config/FinancialSettingsGate`, after Spring Security, so a request without a token still gets 401 first. Settings saved before V54 count as set and keep their values.

- **Updating:** `FinancialSettingsService.updateSettings` replaces all values at once. The request carries the `version` the client last read; if someone else saved in between, it's rejected with 409 so they can reload. Saving unchanged values does nothing.
- **Validation:** amounts can't be negative, the daily limit must be above zero, at most 4 decimal places, and a percentage fee can't exceed 100. The database enforces the same rules.
- **History:** each change is recorded in the audit log (`FINANCIAL_SETTINGS_UPDATED`) with old and new values and who made it.
- **Endpoints (2026-12-28):** `GET /api/v1/financial-settings` (managers and agents) answers the settings above plus `version`, `updatedAt`, `updatedBy` and `configured`. `PUT /api/v1/financial-settings` (managers only; agents 403) takes every value plus the `version` last read and answers 200 with the saved settings. Errors: 400 `MIN_FIRST_DEPOSIT_BELOW_SHARE_AMOUNT`, 400 `WITHDRAWAL_FEE_PERCENT_TOO_HIGH`, 409 `SETTINGS_CHANGED`, field validation as a 400 map. Saving without a change answers the same settings and leaves the version as it is. Deposits, first deposits and withdrawals read the settings inside their own transaction.

## Transactions and ledger

Managers and agents record money movements at the office at `/api/v1/deposits`, `/api/v1/share-purchases`, `/api/v1/withdrawals` and `/api/v1/transfers`. Collector payments are covered under "Collector recording".

**Request body** for deposit, share purchase and withdrawal: `{ "idempotencyKey", "accountNumber", "amount", "description" }`. Transfer: `{ "idempotencyKey", "fromAccountNumber", "toAccountNumber", "amount", "description" }`. The app generates `idempotencyKey` (e.g. a UUID) once per user action and re-sends it unchanged on retries: the same key with the same request returns the recorded transaction without moving money again; the same key with a different request → 409. A recorded request is answered before the accounts are locked or checked, so a retry still gets its original result even if the account was frozen or its balance changed in between; a simultaneous retry waits on the account lock and then gets the first attempt's result. The member is texted only once, when the transaction is first recorded. Amounts must be positive with at most 4 decimal places.

**Rules:**
- Accounts and their members must be `ACTIVE` (after KYC) → otherwise 409.
- **Deposit:** savings or current accounts only. A member's **first deposit** must be at least `minFirstDeposit` (400 otherwise); `initialShareAmount` of it goes to their shares account and the rest to the chosen account. It's one transaction with `shareAmount` and `counterpartyAccountNumber` (the shares account).
- **Share purchase:** into the shares account, only after the first deposit (409).
- **Shares stay in (owner decisions 2026-11-23, D19):** shares are a GHS balance (no units or price). They can't be redeemed or transferred to another member: withdrawals and transfers refuse a shares account (400). No dividends yet.
- **Fees (owner decision 2026-11-24, D23):** only the withdrawal fee (financial settings) and each loan product's processing fee. No transfer, maintenance or registration fees for now.
- **Withdrawal:** savings or current only. The fee from the settings is taken **on top** (withdraw 100 with a fee of 2 → account goes down 102). The account must keep `withdrawalMinBalance` after amount and fee, and the amounts withdrawn from one account in a day (Africa/Accra) can't exceed `withdrawalDailyLimit` (fees don't count). Both → 409 with how much can still be withdrawn.
- **Transfer:** between savings/current accounts of the same member or two members; no fee; the source keeps `withdrawalMinBalance`; the receiving member must have made their first deposit (409). Shares can't be transferred.
- Recorded transactions are final (no reversals). Current and available balance move together for now.

**How a transaction is saved:** in one database transaction, the account rows are locked (`SELECT … FOR UPDATE`; deposits and share purchases also lock the member's shares account, transfers lock both accounts in ID order), a retry is detected, the rules are checked, balances change, the transaction row is saved and its journal lines are posted. All of it commits together or not at all.

**Member SMS (owner decision 2026-11-14):** every transaction texts the member their account update. The message is written inside the transaction, so it shows the balance right after it, and goes through the outbox and `transaction_sms_queue`, so it's sent only after the transaction commits and never for a failed one. Every SMS, to members or staff, opens "Dear {first name}," with the name as stored (owner, 2026-12-30; `SmsInterface.dear`). Account numbers show only the last 4 digits; each message ends with a reference (first 8 characters of the transaction ID). A transfer between two members texts both; between a member's own accounts, one message. A retried request sends no second SMS. If Vynfy refuses or can't be reached, the message is retried 3 times and then moves to `transaction_sms_dead_letter_queue`.

| Transaction | Example |
|---|---|
| Deposit | Dear AMA, GHS 40.00 deposited to your SAVINGS account ****0002 on 14/11/2026 10:00. New balance: GHS 140.00. Ref: 3F2A9C1B |
| First deposit | Dear AMA, GHS 120.00 deposited on 14/11/2026 10:00: GHS 50.00 to shares ****0001, GHS 70.00 to CURRENT ****0002. Balances: shares GHS 50.00, CURRENT GHS 70.00. Ref: 3F2A9C1B |
| Share purchase | Dear AMA, GHS 25.00 paid into your shares account ****0001 on 14/11/2026 10:00. New balance: GHS 75.00. Ref: 3F2A9C1B |
| Withdrawal | Dear AMA, GHS 100.00 withdrawn from your SAVINGS account ****0002 on 14/11/2026 10:05. Fee: GHS 2.00. New balance: GHS 38.00. Ref: 7B1D04E2 |
| Transfer, sender | Dear AMA, GHS 30.00 transferred from your SAVINGS account ****0002 to account ****0005 on 14/11/2026 10:00. New balance: GHS 470.00. Ref: … |
| Transfer, receiver | Dear AMA, GHS 30.00 received in your CURRENT account ****0005 from account ****0002 on 14/11/2026 10:00. New balance: GHS 30.00. Ref: … |
| Own accounts | Dear AMA, GHS 30.00 moved from your SAVINGS account ****0002 to your CURRENT account ****0003 on 14/11/2026 10:00. Balances: SAVINGS GHS 470.00, CURRENT GHS 30.00. Ref: … |
| Loan payout | Dear AMA, your loan of GHS 1,000.00 has been approved. GHS 980.00 was paid into your SAVINGS account ****0002 on 14/11/2026 10:00 after the GHS 20.00 processing fee. Interest: GHS 60.00 (12% a year). Monthly payment: GHS 176.66 for 6 month(s) (the last GHS 176.70), taken from this account from 14/12/2026. Total to pay by 14/05/2027: GHS 1,060.00. New balance: GHS 1,000.00. Ref: … |

**Ledger:** journal lines come from the `posting_rule` table (V34), not code, so the accountant can change which GL account each event uses. Each rule puts one part of the money (`PRINCIPAL`, `FEE`, `SHARE`, `REMAINDER`) on the debit or credit side of a GL account, optionally only for a given account type on the transaction's main account or its counterparty. If the rules can't produce a balanced journal that accounts for every amount, the whole transaction is refused (500) and nothing is saved. Journal lines can't be changed or deleted (database triggers).

| Event | Debit | Credit |
|---|---|---|
| Deposit | 1010 Cash on Hand | 2010 savings / 2015 current |
| First deposit | 1010 (whole amount) | 3010 Share Capital (share part), 2010 / 2015 (rest) |
| Share purchase | 1010 | 3010 |
| Withdrawal | 2010 / 2015 (amount + fee) | 1010 (amount), 4020 Fee and Commission Income (fee) |
| Transfer | source 2010 / 2015 | destination 2010 / 2015 |

The chart (V33) and rules are a working version until the credit union's accountant reviews them.

## Loans

Owner decisions 2026-11-24 (D25, D26). Builds on the V6 loan tables (V46).

- **Products:** managers create and change them (`/api/v1/loan-products`); every change is audited. **Flat interest at a yearly rate:** interest = amount × rate × months ÷ 12 (GHS 1,000 at 10% for 6 months = GHS 50). Each product has min/max amount, max term in months, a **processing fee** (FLAT GHS or PERCENTAGE of the approved amount, 2 dp half up) and the **number of guarantors** it needs.
- **Applying:** agents and managers apply for a member of **any branch**. The member must be `ACTIVE` (KYC done), registered at least `loanMinMembershipMonths` ago (financial settings, mock 3), and have **no loan being repaid** and no other waiting application. Guarantors: exactly the product's number, other `ACTIVE` members, **recorded only**.
- **Approving:** managers only; they can approve **less** than asked (never more, never below the product's minimum), or reject with a reason. As the top role, an manager may also review an application they entered (owner, 2026-11-24). **Approval pays out at once:** the loan goes into the member's savings or current account **minus the processing fee** (one `LOAN_DISBURSEMENT` transaction; journal: 1100 Loans Receivable debit, the member's account credit for the loan less the fee, 4020 for the fee). The member is texted the payout, the fee, the total to repay and the first installment.
- **Installments:** monthly, due on the **payout day of each month** (the last day of a shorter month). Every installment but the last is the amount and the interest divided by the months, rounded down to the pesewa; the last carries the rest.
- **Repayment:** a daily job (`ScheduledJobs`) runs (`LOAN_REPAYMENT_CRON`, default 23:30 so the day's susu collections are in) and takes due installments from the same account, oldest first. **Whatever is there is taken**, even if it empties the account; the rest stays `OVERDUE` and is tried again every day. No penalty, no early payoff. Each amount is a `LOAN_PAYMENT` transaction (channel `SYSTEM`); in the ledger it's split between 1100 (borrowed money) and 4010 (interest) **in the installment's own ratio** (25 of a 40 + 10 installment → 20 + 5). The member only sees totals: the SMS says what was taken, what's left on that installment and on the whole loan. Each installment is tried at most once a day (the idempotency key includes the date), so a rerun can't take money twice. A frozen or closed account is skipped and the installment marked overdue. The loan closes (`CLOSED_PAID`) when every installment is paid.
- **Statements** show "Loan paid in", "Loan processing fee" and each "Loan repayment".
- **Audit:** `LOAN_PRODUCT_CREATED`, `LOAN_PRODUCT_UPDATED`, `LOAN_APPLICATION_SUBMITTED`, `LOAN_APPROVED`, `LOAN_REJECTED`.

## Account statements

Owner decisions 2026-11-23. `GET /api/v1/accounts/{accountNumber}/statement?from=&to=` returns a PDF (`statement-<account>-<from>-<to>.pdf`) built by the backend with JasperReports.

- **Who:** managers for any member; agents for members of their own branch only (403).
- **Accounts:** every type (savings, current, shares). **Dates:** `from` and `to` (inclusive) are required; no limit on the range; `from` after `to` → 400.
- **Header:** the credit union's name (`CREDIT_UNION_NAME`), "Account Statement", member name, account number and type, branch, period, and when it was generated. Who generated it is not printed; it's in the audit log.
- **Balances:** opening balance, money in, money out and closing balance for the period, then one row per movement (date, details, money out, money in, balance after it) and the period totals.
- **What counts:** only `COMPLETED` transactions. A collector payment is dated by the phone's `createdAt`. A withdrawal fee is its own row. A first deposit shows the remainder on the savings/current account and the share part on the shares account; a transfer shows on both accounts.
- **How the balance is worked out:** the account's current balance minus every completed movement made on or after `from` gives the opening balance, so the statement always agrees with the account.
- **Audit:** every statement generated is logged (`ACCOUNT_STATEMENT_GENERATED`, target `ACCOUNT` with the account number, and the dates).
- **Template:** `reports/account-statement.jrxml` (JasperReports 7 format), compiled once on first use. Rows come from `StatementLine` beans through `JRBeanCollectionDataSource`; header and totals are parameters; the template runs no SQL.

## Reports

Owner decisions 2026-11-24. JSON at the paths below, or a PDF download with `/pdf` added (JasperReports, `reports/table-report.jrxml`, A4 landscape). **Managers:** every branch, or one with `branchId`. **Agents:** their own branch only (another `branchId` → 403).

- **Daily transactions** (`from`, `to` required): completed transactions per day, branch and type (count, amount, fees), then totals by type. A transaction belongs to its member's branch; a collector handover to the collector's branch.
- **Collector collections** (`from`, `to` required): per collector per day (phone's `createdAt`), completed and failed payments; then the daily submissions in the range with payments, expected, counted, surplus, status and approver.
- **Loan portfolio** (now): every loan being repaid with amount, total to repay, paid, outstanding, overdue and next due date; totals and the number of loans with something overdue.

## Password reset website (separate, to be built)

Owner decision 2026-11-28: password reset gets its own website, built in a separate session. The backend's own page (2026-11-24, commit `c572cb3`) was removed; the backend keeps the reset API and the new-staff SMS links to the site. The full contract for the website is the project doc **"Password Reset Website — Backend Contract"**. In short:

- **Entry:** the new-staff SMS links to `PASSWORD_RESET_URL?staffId=900123`; the site fills in the staff ID. People can also open it directly.
- **CORS:** add the site's origin to `CORS_ALLOWED_ORIGINS`. No access token is needed (`/api/v1/auth/**` is public).
- **Step 1:** `POST /api/v1/auth/password-reset-codes` `{ "staffId" }` → 200 `{ "message" }`; a 6-digit code is texted to the phone on the staff record. One code a minute (409), unknown or inactive staff ID → 400, SMS failure → 500.
- **Step 2:** `POST /api/v1/auth/password-reset-tokens` `{ "staffId", "code" }` → 200 with the **reset token as plain text**. The code lasts 10 minutes, works once, 3 wrong tries; then request a new one. Wrong or expired → 400 `Invalid or expired reset code`.
- **Step 3:** `PUT /api/v1/auth/password` `{ "newPassword", "resetToken" }` → 200, empty. 8–72 characters, not the current password (409); expired token → 401 (start again). Every session ends.
- A reset doesn't unlock a locked account; only an manager does.
- Errors: `{ timestamp, status, error, message, path }`; validation errors put field → message in `message` and `errors`.

## Sign-in lockout

Owner decisions 2026-11-24 (V47). **5 wrong passwords in a row** lock a staff or collector account; the next sign-in, even with the right password, gets 403 "This account is locked…". Only an **manager** unlocks it (`POST /api/v1/staff/{staffId}/lock`); password reset doesn't. A correct password starts the count again. Staff responses show `lockedAt`. Attempts with an unknown staff ID aren't counted or stored.

## Audit log

Business actions are recorded in the `audit_log` table (V22), in the same database transaction as the action, so an action and its entry are saved together or not at all. Each entry has the time, the acting staff code (empty for automated actions), the action, the target (`STAFF` with a staff code, or `MEMBER` with a member ID) and a short description. The table is append-only.

| Action | When |
|---|---|
| `STAFF_CREATED`, `STAFF_PROFILE_UPDATED`, `STAFF_ROLES_CHANGED`, `STAFF_DEACTIVATED`, `STAFF_REACTIVATED` | Staff management. Profile updates list the changed field names, not the values; role changes show old and new roles. Requests that change nothing aren't logged |
| `STAFF_PASSWORD_RESET` | A staff member completed a password reset (actor is that staff member) |
| `MEMBER_REGISTERED`, `MEMBER_CONTACT_UPDATED` | Member registration; contact update (changed field names only) |
| `KYC_SUBMITTED`, `KYC_RESUBMITTED` | Document upload; replacement after a rejection. The ID number isn't repeated |
| `KYC_AUTO_VERIFIED`, `KYC_SENT_TO_MANUAL_REVIEW` | Outcomes of the automated check, in entries written before 2026-12-24; no longer written |
| `KYC_APPROVED`, `KYC_REJECTED` | Manual review by an manager; rejections include the reason |
| `KYC_DOCUMENT_VIEWED` | A staff member opened a member's ID document |
| `FINANCIAL_SETTINGS_UPDATED` | An manager changed the financial settings (target `SETTINGS`, old and new values) |
| `ACCOUNT_STATEMENT_GENERATED` | A staff member generated an account statement (target `ACCOUNT` with the account number, and the dates) |
| `LOAN_PRODUCT_CREATED`, `LOAN_PRODUCT_UPDATED` | An manager created or changed a loan product (target `LOAN_PRODUCT`, the terms or changed values) |
| `LOAN_APPLICATION_SUBMITTED`, `LOAN_APPROVED`, `LOAN_REJECTED` | A loan application was entered, approved (amount, fee, interest, account paid into) or rejected (reason); target `LOAN_APPLICATION` |
| `LOGIN_SUCCEEDED`, `LOGIN_FAILED` | Owner decisions 2026-11-24: a sign-in (which app), or a refused one (wrong password with the count, account locked, account not active). A failed attempt has no actor, since nobody was verified |
| `STAFF_LOCKED`, `STAFF_UNLOCKED` | Locked after 5 wrong passwords; unlocked by an manager |
| `SERVICE_SUSPENDED`, `SERVICE_REACTIVATED` | Bynex Labs changed the service status (no actor; target `SERVICE` with the company's reference, the command ID and reason). Repeating the current status isn't logged |
| `PERMISSION_DENIED` | A request refused with 403: actor (if signed in), target `REQUEST` (`METHOD /path`) and the reason. Written in its own transaction, so it's kept though the request failed |

Passwords, reset codes and document contents are never written to the log. **Reading:** managers, `GET /api/v1/audit-log-entries` with filters. **Retention (owner, 2026-11-24):** entries are kept 7 years; a daily job (`ScheduledJobs`) deletes older ones, and the database (V47) refuses any other change or deletion.

## Code conventions

- **One type per file** (project rule, 2026-11-30): no class, record, interface or enum declared inside another, and no anonymous classes; this applies to tests too. A helper type gets its own file in the same package, with a name that stands on its own (e.g. `TransactionReportRow`, `SessionRotation`). Work to run after a database commit uses `Utility/AfterCommitAction` with a lambda.

## Database migrations

Migrations are in `src/main/resources/db/migration` and are never edited once applied; every schema change gets the next version number.

| Version | Change |
|---|---|
| V1–V13 | Initial schema: ID counters, GL accounts, staff and roles, members, KYC records, member accounts, transactions, journal entries, loan tables |
| V14 | `member_kyc_records.verified_at` is nullable, so pending KYC records can be saved. The V4 check constraint still requires it once status is `VERIFIED` |
| V15 | `id_entity.id` becomes an identity column, starting after any existing rows, so `IdGenerator` can create its first counters |
| V16 | `password_reset_codes`: at most one pending reset code per staff member (hash, expiry, failed attempts); deleted with the staff record |
| V17 | `outbox_events`: RabbitMQ messages saved with the change they announce, sent after commit and retried until sent |
| V18 | `processed_messages`: message IDs each consumer has already handled, for skipping duplicate deliveries |
| V19 | Unique `member_kyc_records.member_id`: one KYC record per member. Stops with a clear message if existing data already has a member with two records |
| V20 | `member.registered_by`: the staff member who registered each member (null for members registered earlier) |
| V21 | `member_kyc_records.id_number`: the ID document number typed at upload, unique across members |
| V22 | `audit_log`: business audit trail (who, what, which record, when). Append-only: triggers reject UPDATE, DELETE and TRUNCATE |
| V23 | `branch_table`: credit union branches (name, location) |
| V24, V25 | Required `branch` on `member` and `staffs` |
| V26 | `collector` table |
| V27 | Required `branch` on `collector` |
| V28 | `password_reset_codes.is_sent`: whether the reset SMS went out |
| V29, V30 | `password` and `role` on `collector` |
| V31 | `financial_settings`: the editable first-deposit share amount and withdrawal settings, one row, seeded with **mock values** |
| V32 | `financial_settings.min_first_deposit` (mock 100.00); can't be below the share amount |
| V33 | Working chart of accounts (16 GL accounts, 5 of them headers) and `gl_account.is_header` |
| V34 | `posting_rule`: which GL accounts each event debits and credits, seeded from standard practice |
| V35 | `transaction.counterparty_account_id`, `fee_amount`, `share_amount`; journal lines can't be changed or deleted and transactions can't be deleted (triggers) |
| V36 | Drops the old `collector` table: collectors are staff accounts now |
| V37 | Collector recording: `transaction.channel`, `recorded_at`, `failure_reason`; `withdrawal_request`; append-only `collector_correction`; posting rules for collector deposits and share purchases (cash to 1015) |
| V38 | Removes withdrawal requests: drops `withdrawal_request` and its corrections; `collector_correction.record_type` is `PAYMENT` only |
| V39 | Sessions: `refresh_token` (hashed, rotating) and `staffs.sessions_valid_after`. Collector daily submissions: `collector_submission` (one open per collector, final once approved), `transaction.collector_submission_id`, GL **2030 Cash Overages (Suspense)** and `COLLECTOR_HANDOVER` posting rules (amount parts `SETTLED`, `OVERAGE`) |
| V40 | `member_update_request`: proposed member updates (one waiting per member, reason required to reject, final once reviewed) |
| V41 | `collector_location`: location points (position, accuracy, battery, trigger, phone and server time), one row per collector, phone time and trigger |
| V42 | One phone per collector: `staffs.registered_device_id` and `device_registered_at`, `refresh_token.device_id`, revoke reason `DEVICE_RELEASED` |
| V43 | `collector_shortage_repayment` and its posting rules (removed by V44 the same day) |
| V44 | Shortages no longer allowed: drops `collector_shortage_repayment` and its posting rules |
| V45 | Collector records final on arrival: `transaction.received_at` (server time, backfilled) and `updated_at` (phone's last edit); an offline record's `recorded_at` moves into `created_at`, then `recorded_at` is dropped. `collector_correction` is kept as history |
| V46 | Loans: product fee and guarantors count, `financial_settings.loan_min_membership_months`, application reviewer/purpose and statuses PENDING/APPROVED/REJECTED (one waiting per member), `loan_guarantor`, loan account member/interest/fee/payout link (one ACTIVE per member; the repayment account can be reused), installment `paid_at` and checks, `loan_repayment`, channel `SYSTEM`, amount parts `LOAN_PRINCIPAL`/`INTEREST`, posting rules for `LOAN_DISBURSEMENT` and `LOAN_REPAYMENT` |
| V47 | Sign-in lockout (`staffs.failed_login_attempts`, `locked_at`); audit log entries older than 7 years can be deleted (still append-only otherwise); index on audit action |
| V48 | `branch_table.is_main` (one main branch at most); branch names unique ignoring case. **Fails if two existing branches already share a name**: rename one first |
| V49 | Renames `ADMINISTRATOR` rows in `staff_roles` to `MANAGER`, the role's new name |
| V50 | `staffs.gender` (optional, `MALE` or `FEMALE`): the first manager's gender sent to the provisioning setup |
| V51 | `service_status` (one row, seeded `ACTIVE`) and `used_service_status_command` (command IDs until expiry): service status set by Bynex Labs |
| V52 | KYC reviewed by staff only: records still `PENDING` (waiting for the removed automated check) move to `MANUAL_REVIEW`; unsent KYC verification messages are deleted from `outbox_events` |
| V53 | Optional `idempotency_key` (unique, at most 100 characters) on `member` and `loan_application`, for retries of registration and loan applications (2026-12-28) |
| V54 | Financial settings start empty: `configured` column (true for settings already saved); for unset settings numbers 0 and the fee on/off and type NULL; the daily limit may be 0 only while unset (2026-12-28) |
| V55 | `collector_submission.collection_date`, the day a submission covers (earlier ones dated by `submitted_at`), unique per collector: one submission per day (2026-12-30) |

## Status

Development follows the approved roadmap in the project docs, one increment at a time.

| Area | State |
|---|---|
| Staff login, JWT access and refresh | Implemented; refresh tokens stored and rotated, logout, sessions ended at once (see "Sessions") |
| Staff creation | Implemented; answers 201 with the new staff record |
| Member registration and async account creation | Implemented; member timestamps fixed in 0.1 |
| KYC upload to R2 | Implemented; pending records can now be saved (V14) |
| Automated KYC verification | Removed 2026-12-24 (owner, to save cost): every upload goes to `MANUAL_REVIEW` for staff to review. AWS Textract's identity reader only supports US documents, so it couldn't read Ghana Cards anyway |
| Manual KYC approval and rejection | Implemented: managers for any member, agents for their own branch's members (2026-12-24) |
| Financial settings | Stored (V31, V32), mock values; read and changed through `/api/v1/financial-settings` (2026-12-28) |
| Transactions | Deposits (with first-deposit share split), share purchases, withdrawals (fee on top, minimum balance, daily limit) and transfers at the office, with balance and history reads |
| General ledger | Working chart of accounts, posting rules as data, balanced and immutable journal lines, trial balance |
| Endpoint role permissions | URL rules in `SecurityConfig` by path and method, roles MANAGER, AGENT, COLLECTOR (see API) |
| Transaction SMS | Every office transaction texts the member (outbox + `transaction_sms_queue`, retries, dead-letter queue) |
| Collector accounts | Staff with only the COLLECTOR role; own login and refresh endpoints; one active agent per branch (see "Collectors") |
| Collector recording | Savings deposits and share purchases, final on arrival (the app's 5-minute correction window), day summary, daily submission and approval with cash counted. No withdrawal requests: members withdraw at any branch's office |
| Account statements | PDF for any date range (JasperReports), opening/closing balance, running balance, totals; audited |
| Loans | Products, applications with guarantors, approval with payout (fee kept back), monthly installments taken daily from the account, statements and SMS (owner decisions 2026-11-24, V46) |
| Reports | Daily transactions, collector collections, loan portfolio; JSON and PDF; managers all branches, agents own (owner decisions 2026-11-24) |
| First manager and branches | One-time provisioning endpoint for the company site (API key) creates the main branch and first manager; managers add branches (V48) |
| API contract | Noun paths under `/api/v1`, one error body with a specific `code`, 201 + `Location` on creates, 200 with the changed record on changes (owner decisions 2026-12-21 to 2026-12-24) |
| Service status | Bynex Labs can suspend the API with a signed command; jobs and consumers keep running (V51) |
| Build check | GitHub Actions on every push: all tests and a full start on PostgreSQL 16 and RabbitMQ 4 |
| Audit log and lockout | Manager read endpoint with filters; 7-year retention job; sign-ins, failed sign-ins and 403s audited; 5 wrong passwords lock until an manager unlocks (V47) |

### Completed increments

A history, in the words of the time: the role ADMINISTRATOR is called MANAGER since V49, and the paths named here moved to `/api/v1` on 2026-12-22 (see the API table).

- **0.1 Persistence fixes for existing flows:** migrations V14 and V15; repository ID types now match their entities (`GLAccountRepo`, `LoanProductRepo` and `IdEntityRepo` use `Integer`); `Staff` IDs are generated as UUIDs; `Member` sets `createdAt` and `updatedAt` itself.
- **0.2 Test foundation (unit tests):** Mockito unit tests for member registration, staff creation and ID generation; `contextLoads` only runs when the environment is configured. Integration tests wait on D1.
- **0.3 Error handling and logging:** one error body for every endpoint (decided 2026-11-06), domain exceptions instead of hand-built error responses, 400/404/405 handling for malformed requests and unknown paths (previously 500), and SLF4J logging instead of `System.out`/`System.err`; unexpected errors are logged with their stack trace.
- **1.2 Active-staff enforcement and auth fixes:** inactive staff are rejected at login, on refresh and on every request; login authorities use role names; staff phone check fixed (`&&` → `||`) and, with unknown roles, now returns 400 (decision D5a); CORS origins moved to `app.cors.allowed-origins` with the trailing-slash origin fixed; duplicate AMQP starter removed from `pom.xml`.
- **1.1 Endpoint role checks:** method security enabled; add-staff is ADMINISTRATOR only; member registration, KYC upload and manual KYC approval are ADMINISTRATOR or AGENT; `@PreAuthorize` denials return 403 instead of 500.
- **1.3 Refresh-token method:** `/api/auth/v1/refresh-token` is now `POST` (decision D4); `GET` returns 405. Clients must update their call.
- **1.5a Staff list, details and profile update:** ADMINISTRATOR-only endpoints to page through staff, view one, and update profile details; an invalid staff date of birth now returns 400 instead of 500.
- **1.5b Staff roles and status:** ADMINISTRATOR-only role replacement, deactivation and reactivation, with the owner's lockout rule (no self-deactivation, no self-demotion, always at least one active administrator).
- **Immediate role changes (D32):** `JwtAuthenticationFilter` takes roles from the database (with status, in one query) instead of the token.
- **1.5c Staff password reset:** public request/confirm endpoints from a reset page; 6-digit SMS code, stored only as a BCrypt hash (migration V16, `password_reset_codes`), valid 10 minutes, 3 attempts, active staff only; administrators can't reset other people's passwords. Email delivery waits for an email provider.
- **1.5c follow-ups:** SMS recipients converted to `+233…` for Vynfy; one reset code per staff ID per minute; add-staff passwords must be 8–72 characters; reset SMS wording approved.
- **2.1 Reliable member registration:** member and both account-creation messages are saved in one transaction through a transactional outbox (V17); messages are sent right after commit, and a scheduled job retries unsent ones every `OUTBOX_RETRY_INTERVAL_MS`. Account type (SAVINGS/CURRENT only) and date of birth are validated up front (400). Delivery is at-least-once, which 2.2 makes safe.
- **2.2 Duplicate-safe consumers and dead letters:** account-creation consumers skip redelivered messages (V18 `processed_messages`, keyed by message ID and consumer); listeners retry 3 times, then failed messages go to per-queue dead-letter queues. Requires the one-time queue deletion described under RabbitMQ messaging.
- **2.3 Member search, details and contact update:** ADMINISTRATOR and AGENT search members of every branch (agents don't see another branch's member's phone in results) and view any member's details (no balances); ADMINISTRATOR and AGENT can change only phone, address and occupation. Member and staff phone numbers must be exactly 10 digits starting with 0 (`PhoneNumberRules`).
- **3.1 Automated KYC fixed:** the bucket name is now read correctly (download moved into `StorageService`); verification runs as read → external calls → write, without holding a transaction during R2/OCR; the KYC message goes through the outbox; upload validates document type and member before uploading; manual approval returns 409 when there's no KYC submission instead of a 500; `RabbitMQProducer` removed (everything uses the outbox). Account numbers keep their current format (decision D7).
- **3.2 (part) and 3.3 KYC upload rules:** one KYC record per member, enforced in the database (V19) and checked before upload (409); JPEG/PNG only, detected from the file's bytes; 5 MB maximum (app check plus `spring.servlet.multipart.max-file-size=5MB`; over the limit → 413). Stored objects use the detected extension and content type. Re-upload after a rejected review is pending owner clarification.
- **3.2 completed + manual rejection (part of 3.7):** members record who registered them (V20); ADMINISTRATOR-only manual approval **and** rejection (reason required), only for documents under review; after a rejection, only the registering staff member can upload a replacement, which resets the record to `PENDING`, re-runs verification and deletes the old file after commit.
- **3.4 OCR provider abstraction:** `OcrInterface` returns provider-neutral `ExtractedIdDocument` values (first, middle and last name, date of birth, document number, each with a 0–100 confidence); all Textract code lives in `TextractOcrService`. Matching behaviour is unchanged.
- **3.5 ID number capture:** the KYC upload form sends `idNumber`; it's stored on the KYC record (V21), replaced on re-upload, and unique across members (checked before upload and enforced in the database). Ghana Card (`ECOWAS_CARD`) numbers must match `GHA-#########-#` (`IdNumberRules`); the Voter card format is pending the owner's confirmation.
- **3.6 Full field matching:** automatic KYC approval now needs first name, last name, date of birth and ID number all at ≥ 85% OCR confidence and all matching (decision D11); otherwise manual review with an itemised reason.
- **3.7 Review list and document viewing:** ADMINISTRATOR and AGENT can list KYC records by status, open one, and view the document image streamed through the backend (decision D13); administrators see all members, agents only members they registered; approving/rejecting stays ADMINISTRATOR-only.
- **5.1 Transaction groundwork (no endpoints yet):** `AccountLockService` locks member accounts with PostgreSQL row locks (`PESSIMISTIC_WRITE`, i.e. `SELECT … FOR UPDATE`; owner decision 2026-11-07), so money movements on the same account run one at a time. Only ACTIVE accounts of ACTIVE members can be locked (409 otherwise; unknown → 404). Transfers lock both accounts in ascending ID order to prevent deadlocks; same account twice → 400. `TransactionService` handles idempotency keys: the same key with the same type, account and amount returns the recorded transaction instead of applying it again; the same key with a different request → 409, as does a simultaneous duplicate caught by the unique key. `MoneyRules`: amounts must be positive, at most 4 decimal places and fit `DECIMAL(19,4)`. Whether amounts are limited to 2 decimal places (pesewas) is undecided. Recorded transactions are final, with no reversals (D16).
- **8.1 Business audit log:** `audit_log` table (V22, append-only, checked on PostgreSQL 16) and `AuditLogService`, which joins the caller's transaction. Staff management, password resets, member registration and contact updates, and every KYC step (submit, re-upload, automated result, manual approval/rejection, document viewing) are recorded with who acted, on what, and when. Viewing a KYC document now runs in a read-write transaction so the view is recorded.
- **9.x Actuator and API docs:** `spring-boot-starter-actuator` with only health and info exposed, both ADMINISTRATOR-only (owner decision 2026-11-07: no public actuator access); springdoc-openapi 3.2.0 (the line for Spring Boot 4.1) with the JWT bearer scheme documented, served only when `API_DOCS_ENABLED=true`.
- **Financial settings and the ledger/transaction engine (PR #14):** editable `financial_settings` with mock values (V31, V32); working chart of accounts (V33) and posting rules as data (V34); `PostingService` builds balanced journal lines from the rules; deposits with the first-deposit share split, share purchases, withdrawals (fee on top, rounded to 2 decimals for percentages, minimum balance, daily limit) and transfers between savings/current accounts of the same or different members, at `/api/transaction` for ADMINISTRATOR and AGENT; account balance and history reads; trial balance at `/api/admin/ledger`. Journal lines and transactions are protected by triggers (V35).
- **Transaction SMS (PR #14):** every transaction queues a member SMS with the new balance through the outbox; `TransactionSmsSender` sends it after commit with retries and a dead-letter queue (`transaction_sms_queue`, `transaction_sms_dead_letter_queue`).
- **Collector auth (owner, master `5837a4f`; fixed on master `806660c`, 2026-11-14):** collectors are staff accounts with only the COLLECTOR role; `collector-login` / `refresh-collector-token` accept only collectors and the staff endpoints refuse them; one active agent per branch; add-staff is ADMINISTRATOR only. The empty `collector` table is dropped by V36.
- **Collector recording (PR #14):** `/api/collector` for collectors: branch member list, SAVINGS/SHARES payments that stay PENDING for 10 minutes with corrections (`collector_correction`), applied by `CollectorPaymentFinalizer` against 1015 Cash with Collectors with the member SMS; offline records applied on arrival; day summary. V37. Withdrawal requests were built and then removed at the owner's request (2026-11-15, V38): members withdraw at the nearest branch.
- **Sessions and daily submission (PR #14, V39):** stored, rotating refresh tokens with stolen-token detection; `logout`; sessions ended at once on logout, daily approval, password reset, deactivation and role change. Collectors close the day with a submission of all unsubmitted payments; the branch's agent or an administrator approves with the cash counted (1015 → 1010, surplus to 2030; no shortages since 2026-11-23); approval signs the collector out until tomorrow.
- **Collector records final on arrival (PR #14, V45, 2026-11-23):** the app keeps a payment for 5 minutes and corrects it there; the backend applies it on arrival with the phone's `createdAt`/`updatedAt` and its own `receivedAt`; correction endpoint removed; a payment from a day already submitted → 409.
- **Account statements (PR #14, 2026-11-23):** PDF statements with JasperReports for any date range: opening and closing balance, running balance, money in and out; administrators any member, agents own branch; audited.
- **Password reset link (PR #14, 2026-11-24/28):** the new-staff SMS links to the separate password reset website (`PASSWORD_RESET_URL?staffId=`). A backend Thymeleaf page was added on 24 Nov and removed on 28 Nov; the website will be built in a separate session against the documented reset API.
- **Reports, audit and lockout (PR #14, V47, 2026-11-24):** daily transactions, collector collections and loan portfolio reports as JSON and PDF (admins all branches, agents own); audit log reading with filters and 7-year retention; sign-ins, failed sign-ins and 403s audited; 5 wrong passwords lock an account until an administrator unlocks it; health status open for Railway.
- **Loans (PR #14, V46, 2026-11-24):** admin-managed products (flat yearly interest, processing fee, guarantors count); applications by agents or admins for any branch; admin approval pays out at once minus the fee; monthly installments taken daily from the member's account (partial allowed, overdue retried, proportional ledger split); SMS, statements and audit.
- **First administrator and branches (2026-12-04, V48):** the company site sets up a new organization's first administrator and main branch through `POST /api/provisioning/v1/first-administrator`, guarded by `PROVISIONING_API_KEY` and refused once any administrator exists; the administrator gets the usual welcome SMS with the reset link. Administrators add branches with `POST /api/admin/v1/branches` (unique names). Replaces creating the first account by hand in the database (roadmap 1.4).
- **Owner changes on master (2026-12-08 to 2026-12-21):** provisioning reworked into `set-up-server` with `X-Job-Key` and `managerInfo` / `branchInfo` (now `POST /api/v1/provisioning/setup`); the ADMINISTRATOR role renamed MANAGER (V49); optional staff gender (V50); the `enums` package renamed `constant`.
- **API contract (2026-12-22, on master `b921b19`):** the broken code from those commits fixed; one error body with a UTC `timestamp` and a specific `code` from `ErrorCode` on every error; service status from Bynex Labs as an API block only (V51), replacing the unmerged PR #18 design that paused jobs and consumers; every path moved to `/api/v1/<resource>` with state changes as `PATCH …/status`.
- **Build check and structure (2026-12-23, PRs #24–#32, not merged yet):** the GitHub Actions check; the `CollectorPaymentType` compile error and 11 stale tests fixed; three faults that stopped the app from starting at all (two column types, a bean cycle) fixed; 22 class files folded into the classes that use them (one type per file still holds), with paths, bodies, roles, queues, crons and transactions unchanged.
- **Create and change answers (2026-12-24, PR #33, not merged yet):** 201 with `Location` on creates and 200 on a resend; 200 with the changed record on changes; six read-one endpoints as `Location` targets.
- **Search inside one branch (2026-12-28):** `GET /api/v1/members/search` takes an optional `branchId`, with the same rule as the member list (Managers any branch, Agents only their own); asked for by the desktop app. The check now sets `RABBITMQ_VHOST` and `PROVISIONING_API_KEY` itself, and the staff ID tests expect the `PC` prefix.
- **Staff changes for managers only (2026-12-28):** `PUT /api/v1/staff/{staffId}`, `PUT …/roles` and `PATCH …/status` answer 403 `ACCESS_DENIED` to agents; agents still read their branch's staff and release collectors' phones.
- **Old role name (2026-12-28):** the locked-account and phone-release messages say "a manager".
- **Idempotent member registration and loan applications (2026-12-28, V53):** an optional `idempotencyKey` on `POST /api/v1/members` and `POST /api/v1/loan-applications`; a resend answers 200 with the first record instead of `MEMBER_PHONE_TAKEN` or `LOAN_APPLICATION_PENDING`.
- **Branch and limited view on member details (2026-12-28):** `GET /api/v1/members/{memberId}` shows the branch; an agent opening another branch's member gets the name, phone, status, branch and accounts only, marked `limitedView: true`.
- **Financial settings endpoints (2026-12-28):** `GET /api/v1/financial-settings` for managers and agents and `PUT` for managers, over the existing settings service; asked for by the desktop app.
- **Financial settings first (2026-12-28, V54):** the settings start empty and every change except staff, branches, sign-in and the settings themselves waits (409 `FINANCIAL_SETTINGS_NOT_SET`) until a manager saves them; the credit union chooses the withdrawal fee (on or off, flat or percentage) and every limit.
- **Collector trail fix (2026-12-28):** `GET /api/v1/collectors/{staffId}/locations` answered 500 for a day with location points but no payments; it now answers the points.
- **Managers and agents on the mobile app (2026-12-29):** the mobile sign-in accepts every role, and `/api/v1/collectors/me/**` serves managers and agents too (agents their own branch, managers any branch). They submit no day (only collectors do) and their payments are booked as office cash. The desktop sign-in still refuses collectors, with a clearer message.
- **SMS greeting and loan details (2026-12-30):** every SMS to members or staff opens "Dear {first name}," (the name as stored); the loan payout SMS states the interest and yearly rate, the monthly payment and the total to pay by the last due date.
- **One submission per collector per day (2026-12-30, V55):** a missed day is listed for the collector (`/collectors/me/unsubmitted-collections`) and the office (`/unsubmitted-collections`), and submitted on its own with `{ "date" }`; approving a missed day doesn't sign the collector out.
- **Missed-day reminders (2026-12-30):** a 19:00 SMS to collectors with payments not yet submitted, and a 07:00 SMS to each branch's agent and every manager naming collectors who left a day unsubmitted.
