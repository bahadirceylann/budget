CREATE TABLE card_statement (
    id TEXT NOT NULL PRIMARY KEY,           -- BANKA-son4-kesimtarihi
    bank TEXT NOT NULL,
    card_last4 TEXT NOT NULL,
    statement_date TEXT NOT NULL,
    due_date TEXT NOT NULL,
    total_debt INTEGER NOT NULL,
    minimum_payment INTEGER NOT NULL,
    previous_balance INTEGER NOT NULL,
    credit_limit INTEGER,
    available_limit INTEGER,
    next_statement_date TEXT,
    next_due_date TEXT,
    rate_purchase REAL,
    rate_cash REAL,
    rate_purchase_late REAL,
    rate_cash_late REAL,
    minimum_rate REAL,
    monthly_installment_total INTEGER,
    remaining_installment_total INTEGER,
    raw_text TEXT NOT NULL,
    parser_version INTEGER NOT NULL,
    imported_at TEXT NOT NULL
);
CREATE TABLE card_transaction (
    statement_id TEXT NOT NULL,
    seq INTEGER NOT NULL,
    date TEXT NOT NULL,
    description TEXT NOT NULL,
    amount INTEGER NOT NULL,                -- kuruş; pozitif = borç artışı
    type TEXT NOT NULL,
    installment_current INTEGER,
    installment_total INTEGER,
    installment_amount INTEGER,
    foreign_amount TEXT,
    foreign_currency TEXT,
    bank_category TEXT,
    reward INTEGER,
    PRIMARY KEY (statement_id, seq)
);
CREATE INDEX card_transaction_date ON card_transaction(date);
CREATE TABLE person (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    position INTEGER NOT NULL
);
CREATE TABLE subscription (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    amount INTEGER NOT NULL,
    currency TEXT NOT NULL,
    cycle TEXT NOT NULL,
    renewal_anchor TEXT NOT NULL,
    category TEXT NOT NULL,
    payment_method TEXT,
    active INTEGER NOT NULL,
    match_text TEXT,
    note TEXT NOT NULL
);
CREATE TABLE subscription_price (
    subscription_id TEXT NOT NULL,
    seq INTEGER NOT NULL,
    date TEXT NOT NULL,
    amount INTEGER NOT NULL,
    PRIMARY KEY (subscription_id, seq)
);
CREATE TABLE bill (
    id TEXT NOT NULL PRIMARY KEY,
    title TEXT NOT NULL,
    type TEXT NOT NULL,
    amount INTEGER NOT NULL,
    period TEXT NOT NULL,
    due_date TEXT NOT NULL,
    paid_date TEXT,
    paid_by TEXT,
    split_mode TEXT NOT NULL,
    consumption REAL,
    note TEXT NOT NULL
);
CREATE TABLE bill_participant (
    bill_id TEXT NOT NULL,
    seq INTEGER NOT NULL,
    person_id TEXT NOT NULL,
    value INTEGER NOT NULL,
    PRIMARY KEY (bill_id, seq)
);
CREATE TABLE settlement (
    id TEXT NOT NULL PRIMARY KEY,
    from_person TEXT NOT NULL,
    to_person TEXT NOT NULL,
    amount INTEGER NOT NULL,
    date TEXT NOT NULL,
    note TEXT NOT NULL
);
CREATE TABLE fx_rate (
    currency TEXT NOT NULL PRIMARY KEY,
    rate REAL NOT NULL
);
CREATE TABLE dismissed_suggestion (
    key TEXT NOT NULL PRIMARY KEY
);
CREATE TABLE meta (
    key TEXT NOT NULL PRIMARY KEY,
    value TEXT NOT NULL
);
