# Revature Banking

A Java 21/Maven banking project with customer and employee roles. The required console and the additional web frontend use the same backend. PostgreSQL 17 stores banking records through JDBC; MongoDB stores employee notes and activity logs through the Java driver. All money is fictional and uses USD.

## Features

- **Customers:** register/login, update a profile, open checking/savings accounts, deposit, withdraw, transfer, filter transactions, close active zero-balance accounts, create help tickets, read replies, and change or reset a password.
- **Employees:** look up customers/accounts, make wires with a required explanation, freeze/unfreeze accounts, create tagged notes, manage private drafts, resolve suspicious flags, view/filter activity logs, and reply to, close, or reopen help tickets.

## Start the app

Start Docker Desktop, then run this from the project folder:

```sh
docker compose --profile web up --build -d
```

Open **http://localhost:8080**. Use the customer/employee demo buttons without an app password, or register your own customer. Docker builds Java and starts both databases. Each computer has its own data.

```sh
docker compose --profile web stop          # Stop; keep data
docker compose --profile web up -d         # Resume
docker compose --profile web up --build -d # Rebuild after code updates
```

Compose defaults to demo mode and PostgreSQL host port **5433**. Copy `.env.example` to `.env` to change ports or set `BANK_WEB_MODE=--web` to disable demo login. Existing demo records remain. Terminal environment variables override `.env`.

If startup fails, check Docker Desktop and run `docker compose --profile web logs --tail=100 web initialize`. Stop an older app using the same port, or change `BANK_POSTGRES_PORT`, `BANK_MONGO_PORT`, or `BANK_WEB_PORT`. `docker compose down -v` deletes local database volumes.

## Help tickets and password recovery

Customers create and view their own tickets under **Help tickets**. Employees open the same view to reply and close or reopen tickets. Closed tickets remain visible, and employees can reply once the ticket is reopened.

Registered customers can change their password under **My profile**. For a forgotten password, choose **Forgot password?** on the customer sign-in screen and enter the email on the account. Open the message in the local Mailpit inbox at **http://localhost:8025**. Links expire after 30 minutes and can be used once. Requesting a new link replaces the previous one. Changing or resetting a password signs that customer out of existing sessions. Managed demo accounts keep their demo credentials.

Compose starts Mailpit with the web profile. `BANK_MAILPIT_PORT` changes the inbox's host port. For a Java process running directly on your machine, start the inbox with `docker compose --profile web up -d mailpit` and set `BANK_MAILPIT_URL=http://localhost:8025` in the Java process environment. Set `BANK_RESET_ORIGIN` if customers use a different web address. If set, `BANK_PUBLIC_ORIGIN` takes precedence. The inbox is intended for local testing with fictional accounts.

## Console

From the project folder, with Docker Desktop running:

```sh
docker compose --profile web up --build -d postgres mongo initialize
docker compose --profile web run --rm web java -jar /app/banking.jar --seed-employee
docker compose --profile web run --rm web java -jar /app/banking.jar
```

Choose your own employee credentials at the prompts. Customers register from the opening menu. Passwords require 12–128 characters. The menus show the options for the signed-in role. Both role menus include help tickets. Customers can change passwords in the console or request a reset email from the opening menu when Mailpit is configured. Open the reset link in the web app. Employee option 9 searches notes; leave account ID blank to search all accounts, enter tags, choose ANY/ALL, then optional author/UTC dates.

## Code structure

Java code is under `src/main/java/com/revature/bank/`:

| Folder | Purpose |
| --- | --- |
| `console/`, `web/` | User input, screens, and HTTP requests/responses |
| `service/` | Banking rules, permissions, validation, and password hashing |
| `dao/` | Storage interfaces and JDBC/MongoDB implementations |
| `model/` | Customer, employee, account, transaction, note, and log records |
| `config/` | Settings and connecting application components |

Frontend HTML/CSS/JavaScript lives in `src/main/resources/web/`. Both interfaces call `BankService`, which depends on DAO interfaces instead of database drivers. `Application` supplies the implementations. Comments in the code explain the main sections.

## Databases and rules

**PostgreSQL:** the [SQL schema](src/main/resources/db/schema.sql) defines:

| Table | Main fields |
| --- | --- |
| `customers` | ID, unique username/email, password hash, name |
| `help_tickets`, `help_ticket_replies` | Customer ticket messages, open/closed status, and employee replies |
| `employees` | ID, unique username, password hash, name |
| `accounts` | ID, customer foreign key, type, status, balance |
| `transactions` | UUID, operation UUID, account/counterparty foreign keys, type, amount, resulting balance, timestamp, optional employee foreign key |

Customers own accounts, and accounts have transactions. Wires identify the initiating employee. Money uses `NUMERIC(19,2)` and Java `BigDecimal`. Constraints protect balances and relationships. Indexes support customer-account, account/date, and operation lookups. Transfers lock accounts in ID order and save both balances and ledger rows in one transaction; failure before commit rolls everything back. Frozen/closed accounts cannot move money. Closed accounts retain history.

**MongoDB:** document shapes below use placeholder UUIDs:

```json
{
  "_id": "note-uuid", "accountId": {"$numberLong": "1"},
  "employeeId": {"$numberLong": "5"}, "state": "PUBLISHED",
  "text": "Customer requested a wire.",
  "tags": ["wire-transfer", "customer-request"],
  "createdAt": {"$date": "2026-11-12T12:00:00Z"},
  "transactionId": "optional-transaction-uuid"
}
```

```json
{
  "_id": "log-uuid", "employeeId": {"$numberLong": "5"},
  "action": "FREEZE", "accountId": {"$numberLong": "1"},
  "customerId": {"$numberLong": "2"},
  "createdAt": {"$date": "2026-11-12T12:00:00Z"},
  "details": "Changed status to FROZEN"
}
```

These live in `account_notes` and `activity_logs`. SQL IDs use BSON int64, UUIDs use strings, and timestamps use BSON dates. The service validates SQL references and linked transactions. PostgreSQL handles related financial records and atomic transfers; MongoDB handles document-shaped notes/logs.

Note indexes cover `tags` (multikey), account/date, account/tags/author/date, tags/date, draft state/author/update date, and unique partial `resolvesNoteId`. Log indexes cover account/date, employee/action/date, and customer/date. Published notes/logs are retained; private drafts support author-only edits/deletion with revision checks.

**Tags:** every new note/draft needs at least one. The service trims/lowercases labels, replaces whitespace with hyphens, rejects blanks, and removes duplicates: ` Customer Request ` becomes `customer-request`. Limit: 10 input tags, each normalized tag up to 40 letters/digits separated by hyphens. Custom tags are allowed. Suggestions include `general`, `wire-transfer`, `customer-request`, `suspicious-activity`, `identity-verified`, `fraud-review`, `account-frozen`, `account-unfrozen`, `customer-contact`, `follow-up-required`, and `resolved`, plus existing published tags.

ANY uses MongoDB `$in`; ALL uses `$all`. Employees can search one/all accounts with author/date filters. Drafts stay out of shared searches/suggestions. Wires and restrictions automatically create tagged notes. A `suspicious-activity` note opens a review; resolving adds a new `resolved` note linked to that exact flag, preserving the original.

**Consistency:** PostgreSQL commits banking changes first; MongoDB notes/logs follow. A later MongoDB failure produces a warning without undoing completed SQL work. Re-enter missing notes with the original transaction UUID; never repeat a completed transfer. There is no distributed transaction or durable retry outbox. After an uncertain commit/network result, check history before retrying.

**Upgrades:** back up MongoDB and stop old app versions first. Initialization converts old categories to tags, preserving IDs/text/authors/dates/links and increasing draft revisions. Reload drafts afterward. Invalid historical labels or concurrent edits stop setup; fix the issue and rerun. Migration is repeatable.

## Configuration and source builds

Docker supplies connections automatically. Without Docker for the Java app, install **JDK 21 and Maven 3.9+**, start databases with `docker compose up -d --wait`, and copy `application.properties.example` to `application.properties`:

```properties
bank.jdbc.url=jdbc:postgresql://localhost:5433/banking
bank.db.user=banking
bank.db.password=
bank.mongo.uri=mongodb://localhost:27017/?serverSelectionTimeoutMS=3000
bank.mongo.database=banking
```

Environment alternatives are `BANK_JDBC_URL`, `BANK_DB_USER`, `BANK_DB_PASSWORD`, `BANK_MONGO_URI`, and `BANK_MONGO_DATABASE`; they override the file. Local configuration files are ignored by Git. Passwords use salted PBKDF2 hashes, SQL uses prepared statements, and connections/resources are closed after use. Compose's unauthenticated, loopback-bound databases are for local development only.

```sh
mvn clean package
java -jar target/banking-1.0.0.jar --init-db
java -jar target/banking-1.0.0.jar --seed-employee
java -jar target/banking-1.0.0.jar
```

No flag starts the console; use `--web` or `--web-demo` for the browser. `BANK_HTTP_PORT`, `BANK_BIND_ADDRESS`, and `BANK_PUBLIC_ORIGIN` configure direct web access. Sessions are server-managed; retry-key protection lasts only within the live session.

## Tests

```sh
mvn test # 68 database-independent tests
```

For database/console tests, start disposable databases and set these in **Git Bash/Linux**:

```sh
export BANK_TEST_JDBC_URL='jdbc:postgresql://localhost:5433/banking'
export BANK_TEST_DB_USER=banking
export BANK_TEST_DB_PASSWORD=''
export BANK_TEST_MONGO_URI='mongodb://localhost:27017/?serverSelectionTimeoutMS=3000'
mvn -Pintegration verify
```

Integration tests create/delete their own schemas/databases. The browser scenarios need Node.js and a disposable running demo app:

```sh
npm ci
npx playwright install chromium
BANK_TEST_MAILPIT_URL=http://localhost:8025 npm run test:e2e
```

Set `BANK_TEST_MAILPIT_URL` to include the browser password recovery scenario and configure the web app to use the same inbox. Tests cover banking, permissions, tickets, password recovery, tags, notes/drafts, failures, and console/web flows. Reports are in `target/` and `test-results/`. GitHub Actions runs the suites; CI uses MongoDB 7.0.45 through `compose.ci.yaml`, while local Compose uses MongoDB 8.

This is an educational project, not a real payment service. Production deployment and MFA are outside its scope.
