# Revature Banking

A Java 21/Maven banking application with customer and employee roles. The console and web interface share the same backend.

PostgreSQL stores customers, employees, accounts, and transactions. MongoDB stores employee notes and activity logs. All money is fictional and uses USD.

## Features

**Customers can:**
- Register, sign in, and update their profile.
- Open checking or savings accounts.
- Deposit, withdraw, and transfer money.
- View and filter transaction history.
- Close active accounts with a zero balance.
- Open help tickets, read replies, and change or reset their password.

**Employees can:**
- Search customers and review accounts.
- Make wire transfers with a required explanation.
- Freeze and unfreeze accounts.
- Create tagged notes and manage private drafts.
- Review suspicious activity and resolve flags.
- View and filter employee activity logs.
- Reply to, close, and reopen help tickets.

## Start the web app

Install **Git and Docker Desktop**. Keep Docker Desktop running, then run:

```bash
git clone https://github.com/medinadiego123/banking-app-project.git
cd banking-app-project
docker compose --profile web up --build -d
```

Open **http://localhost:8080**.

The first build may take a few minutes. Docker builds the Java application and starts both databases, so separate Java and Maven installations are not needed.

Use the customer and employee demo buttons to try the app without entering an app password. You can also register your own customer account. Each computer has its own local data.

### Stop, restart, and update

Run these from the project folder:

```bash
docker compose --profile web stop
```

Start again:

```bash
docker compose --profile web up -d
```

Download code updates and rebuild:

```bash
git pull --ff-only
docker compose --profile web up --build -d
```

Compose defaults to demo mode and PostgreSQL host port **5433**. Copy `.env.example` to `.env` to change the settings. Set `BANK_WEB_MODE=--web` to disable demo sign-in; existing demo records remain.

If startup fails, check Docker Desktop and view the logs:

```bash
docker compose --profile web logs --tail=100 web initialize
```

If a port is occupied, stop the older app or change `BANK_POSTGRES_PORT`, `BANK_MONGO_PORT`, or `BANK_WEB_PORT` in `.env`.

**Do not run `docker compose down -v` unless you want to delete the local database volumes.**

## Help tickets and password recovery

Customers create and view their own tickets under **Help tickets**. Employees use the same menu to reply, close, or reopen tickets. Closed tickets remain visible, and employees can reply after reopening them.

Registered customers can change their password under **My profile**. To reset a forgotten password, select **Forgot password?** on the customer sign-in screen and enter the email on the account. Open the reset email in the local Mailpit inbox at **http://localhost:8025**. A link expires after 30 minutes, works once, and is replaced when the customer requests a new one. Changing or resetting a password signs the customer out of existing sessions. Managed demo accounts keep their demo credentials.

Compose starts Mailpit with the web profile. Set `BANK_MAILPIT_PORT` in `.env` to change the inbox port. For a Java process running directly on your machine, start Mailpit with `docker compose --profile web up -d mailpit` and set `BANK_MAILPIT_URL=http://localhost:8025` in the Java process environment. Set `BANK_RESET_ORIGIN` if customers use a different web address. If set, `BANK_PUBLIC_ORIGIN` takes precedence.

## Run the console

From the project folder containing `compose.yaml`, start Docker Desktop and wait for the engine to be running. Then start and initialize the databases:

```bash
docker compose --profile web up --build -d postgres mongo initialize
```

To create your own employee login, run:

```bash
docker compose --profile web run --rm web java -jar banking.jar --seed-employee
```

Enter a username, full name, and a password of 12–128 characters. Once the command reports **Employee created**, use **Employee access** in the browser or sign in as an employee in the console. Run the setup command once per employee account. To try the employee features in the browser without setting up credentials, select **Employee demo** when demo mode is enabled.

To start the console:

```bash
docker compose --profile web run --rm web java -jar banking.jar
```

These commands use the same syntax in PowerShell, Git Bash, UCRT64, macOS, and Linux. The container starts in `/app`, so `banking.jar` is sufficient. If an older command reports `Unable to access jarfile C:/Program Files/Git/app/banking.jar`, use the relative path shown above.

Customers register from the console's opening menu. Menus show the options available to the signed-in role, including help tickets and customer password changes. When Mailpit is configured, customers can request a reset from the opening menu and open the link in the web app. Employee option 9 searches notes. Leave the account ID blank to search all accounts, enter comma-separated tags, and choose ANY or ALL matching.

## Project structure

Java code is under `src/main/java/com/revature/bank/`.

| Folder | Purpose |
| --- | --- |
| `console/` | Console menus and input |
| `web/` | HTTP requests, sessions, and responses |
| `service/` | Banking rules, permissions, and validation |
| `dao/` | Database interfaces and implementations |
| `model/` | Customer, employee, account, transaction, note, and log records |
| `config/` | Settings and application setup |

The frontend files are in `src/main/resources/web/`.

Both interfaces call `BankService`. The service depends on DAO interfaces instead of database drivers. `Application` creates and connects the implementations.

## Database design

### PostgreSQL

The [SQL schema](src/main/resources/db/schema.sql) defines:

| Table | Main fields |
| --- | --- |
| `customers` | ID, unique username/email, password hash, name |
| `employees` | ID, unique username, password hash, name |
| `accounts` | ID, customer foreign key, type, status, balance |
| `transactions` | UUID, operation UUID, account/counterparty foreign keys, type, amount, resulting balance, timestamp, optional employee foreign key |

PostgreSQL entity-relationship diagram:

```mermaid
erDiagram
    CUSTOMERS {
        BIGINT id PK
        VARCHAR username UK
        TEXT password_hash
        VARCHAR name
        VARCHAR email UK
    }
    EMPLOYEES {
        BIGINT id PK
        VARCHAR username UK
        TEXT password_hash
        VARCHAR name
    }
    ACCOUNTS {
        BIGINT id PK
        BIGINT customer_id FK
        VARCHAR type
        VARCHAR status
        NUMERIC balance
    }
    TRANSACTIONS {
        UUID id PK
        UUID operation_id
        BIGINT account_id FK
        BIGINT counterparty_account_id FK
        VARCHAR type
        NUMERIC amount
        NUMERIC resulting_balance
        TIMESTAMPTZ created_at
        BIGINT initiated_by_employee_id FK
    }

    CUSTOMERS ||--o{ ACCOUNTS : owns
    ACCOUNTS ||--o{ TRANSACTIONS : records
    ACCOUNTS o|--o{ TRANSACTIONS : counterparty
    EMPLOYEES o|--o{ TRANSACTIONS : initiates
```

`account_id` is the account whose transaction row is being recorded; `counterparty_account_id` is optional and points to the other account in a transfer or wire. Paired transfer rows share an `operation_id`. `initiated_by_employee_id` is optional for customer transactions and populated for employee wires.

Customers own accounts, and accounts have transactions. Wires identify the employee who initiated them.

Money uses `NUMERIC(19,2)` in PostgreSQL and `BigDecimal` in Java. Transfers lock accounts in a consistent order and save both balances and transaction records together. Failure before commit rolls back the operation.

Frozen or closed accounts cannot move money. Closed accounts retain their history. Indexes support customer-account, account/date, and operation lookups.

### MongoDB

`account_notes` stores published notes and private drafts. `activity_logs` stores significant employee actions.

Example document shapes, with placeholder UUIDs:

```json
{
  "_id": "note-uuid",
  "accountId": {"$numberLong": "1"},
  "employeeId": {"$numberLong": "5"},
  "state": "PUBLISHED",
  "text": "Customer requested a wire.",
  "tags": ["wire-transfer", "customer-request"],
  "createdAt": {"$date": "2026-11-12T12:00:00Z"},
  "transactionId": "optional-transaction-uuid"
}
```

```json
{
  "_id": "log-uuid",
  "employeeId": {"$numberLong": "5"},
  "action": "FREEZE",
  "accountId": {"$numberLong": "1"},
  "customerId": {"$numberLong": "2"},
  "createdAt": {"$date": "2026-11-12T12:00:00Z"},
  "details": "Changed status to FROZEN"
}
```

SQL IDs use BSON int64, UUIDs use strings, and timestamps use BSON dates. The service validates account references and checks that linked transactions belong to the same account.

Note indexes support tags, account/date, account/tags/author/date, tags/date, and private-draft lookups. A unique partial index on `resolvesNoteId` prevents duplicate resolutions. Log indexes support account/date, employee/action/date, and customer/date searches.

Published notes and logs are retained. Private drafts support author-only editing and deletion with revision checks.

## Note tags

Notes use tags instead of a separate category. Every new note or draft needs at least one tag.

The service trims and lowercases labels, replaces whitespace with hyphens, rejects blanks, and removes duplicates. For example:

```text
" Customer Request " → customer-request
```

The limit is 10 input tags, with each normalized tag up to 40 characters using letters/digits separated by hyphens. Custom tags are allowed.

Suggestions include `general`, `wire-transfer`, `customer-request`, `suspicious-activity`, `identity-verified`, `fraud-review`, `account-frozen`, `account-unfrozen`, `customer-contact`, `follow-up-required`, and `resolved`, plus existing published tags.

ANY searches use MongoDB `$in`; ALL searches use `$all`. The `tags` array has a multikey index. Employees can search one account or all accounts and filter by author/date. Private drafts do not appear in shared searches or suggestions.

A `suspicious-activity` note opens a review. Resolving it adds a new `resolved` note linked to that specific flag, preserving the original.

## Consistency and security

PostgreSQL is the system of record. Banking changes commit first, followed by MongoDB notes and logs. If MongoDB fails afterward, the app displays a warning without reversing completed SQL work.

Re-enter missing notes using the original transaction UUID. **Never repeat a completed transfer to fix a missing note.** There is no distributed transaction or durable retry outbox. After an uncertain commit or network result, check history before retrying.

The app uses prepared statements, JDBC transactions, salted PBKDF2 password hashes, server-side permission checks, and resource cleanup. Real configuration files are ignored by Git.

Compose's unauthenticated, loopback-bound databases are for local development only.

When upgrading older data, back up MongoDB and stop old app versions first. Initialization converts categories to tags while preserving note text, IDs, authors, dates, and links. Draft revisions increase, so reload drafts afterward. Migration can be rerun after correcting any reported invalid data or conflict.

## Build without Docker for Java

Install **JDK 21 and Maven 3.9+**. Start the databases:

```bash
docker compose up -d --wait
```

Copy `application.properties.example` to `application.properties` and configure:

```properties
bank.jdbc.url=jdbc:postgresql://localhost:5433/banking
bank.db.user=banking
bank.db.password=
bank.mongo.uri=mongodb://localhost:27017/?serverSelectionTimeoutMS=3000
bank.mongo.database=banking
```

Environment alternatives are `BANK_JDBC_URL`, `BANK_DB_USER`, `BANK_DB_PASSWORD`, `BANK_MONGO_URI`, and `BANK_MONGO_DATABASE`. They override the file.

```bash
mvn clean package
java -jar target/banking-1.0.0.jar --init-db
java -jar target/banking-1.0.0.jar --seed-employee
java -jar target/banking-1.0.0.jar
```

No flag starts the console. Use `--web` or `--web-demo` for the browser interface.

## Tests

Run database-independent tests:

```bash
mvn test
```

For database and console integration tests, start disposable databases and set these variables in **Git Bash/Linux**:

```bash
export BANK_TEST_JDBC_URL='jdbc:postgresql://localhost:5433/banking'
export BANK_TEST_DB_USER=banking
export BANK_TEST_DB_PASSWORD=''
export BANK_TEST_MONGO_URI='mongodb://localhost:27017/?serverSelectionTimeoutMS=3000'
mvn -Pintegration verify
```

Integration tests create and delete their own schemas and databases.

Browser tests need Node.js and a disposable running demo app:

```bash
npm ci
npx playwright install chromium
BANK_TEST_MAILPIT_URL=http://localhost:8025 npm run test:e2e
```

Set `BANK_TEST_MAILPIT_URL` to include the browser recovery test, and configure the web app to use the same inbox. Tests cover banking rules, permissions, tickets, password recovery, tags, notes, drafts, failures, and console/web flows. Reports are saved under `target/` and `test-results/`.

GitHub Actions runs the suites. Local Compose uses MongoDB 8; CI uses MongoDB 7.0.45 through `compose.ci.yaml`.

This is an educational project, not a real payment service. Production deployment and MFA are outside its scope.
