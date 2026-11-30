-- Customers sign in to manage their own accounts. Store hashes, not plaintext passwords.
CREATE TABLE IF NOT EXISTS customers (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 username VARCHAR(50) NOT NULL UNIQUE CHECK (username = lower(username)),
 password_hash TEXT NOT NULL,
 name VARCHAR(100) NOT NULL CHECK (length(trim(name)) > 0),
 email VARCHAR(254) NOT NULL UNIQUE
);
-- Employees have separate credentials and can initiate staff-only actions.
CREATE TABLE IF NOT EXISTS employees (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 username VARCHAR(50) NOT NULL UNIQUE CHECK (username = lower(username)),
 password_hash TEXT NOT NULL,
 name VARCHAR(100) NOT NULL CHECK (length(trim(name)) > 0)
);
-- Each account belongs to one customer. Checks reject invalid status and negative balances.
CREATE TABLE IF NOT EXISTS accounts (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 customer_id BIGINT NOT NULL REFERENCES customers(id),
 type VARCHAR(10) NOT NULL CHECK(type IN ('CHECKING','SAVINGS')),
 status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK(status IN ('ACTIVE','FROZEN','CLOSED')),
 balance NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK(balance >= 0),
 CHECK(status <> 'CLOSED' OR balance = 0)
);

CREATE INDEX IF NOT EXISTS accounts_customer_idx ON accounts(customer_id);
-- One row records one account's side of a money operation.
-- A transfer has two rows sharing operation_id, saved with both balances in one SQL transaction.
CREATE TABLE IF NOT EXISTS transactions (
 id UUID PRIMARY KEY,
 operation_id UUID NOT NULL,
 account_id BIGINT NOT NULL REFERENCES accounts(id),
 counterparty_account_id BIGINT REFERENCES accounts(id),
 type VARCHAR(20) NOT NULL CHECK(type IN ('DEPOSIT','WITHDRAWAL','TRANSFER_IN','TRANSFER_OUT','WIRE_IN','WIRE_OUT')),
 amount NUMERIC(19,2) NOT NULL CHECK(amount > 0),
 resulting_balance NUMERIC(19,2) NOT NULL CHECK(resulting_balance >= 0),
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 initiated_by_employee_id BIGINT REFERENCES employees(id),
 CHECK(account_id IS DISTINCT FROM counterparty_account_id),
 CHECK ((type IN ('DEPOSIT','WITHDRAWAL') AND counterparty_account_id IS NULL)
     OR (type IN ('TRANSFER_IN','TRANSFER_OUT','WIRE_IN','WIRE_OUT') AND counterparty_account_id IS NOT NULL)),
 CHECK ((type IN ('WIRE_IN','WIRE_OUT')) = (initiated_by_employee_id IS NOT NULL))
);
-- Indexes speed up account history and finding both sides of an operation.
CREATE INDEX IF NOT EXISTS transactions_account_date_idx ON transactions(account_id,created_at DESC);

CREATE INDEX IF NOT EXISTS transactions_operation_idx ON transactions(operation_id);
