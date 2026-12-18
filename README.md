# MedStore Pro

**Pharmacy and medical-store management software — software created by Lucky.**

MedStore Pro runs a medical store or drug agency with one or more branches: point-of-sale
billing, stock with batch and expiry, purchases, hospital supply with invoices and payments,
quotations, credit (udhar), reports and more. One cloud server holds the data; every counter
PC runs the desktop app and connects to it over HTTPS.

Built for Darshan Drug Agency (Mithi, Sindh) and usable by any store.

---

## Features

| Area | What it does |
|---|---|
| **POS billing** | Fast keyboard billing, barcode and GS1 scanning, pack / strip selling, discounts with manager PIN, thermal or A4 receipts |
| **Stock** | Batches with expiry (first-expiring sold first), low-stock and near-expiry alerts, recount, write-off, stock transfers between branches |
| **Purchases** | Supplier bills, supplier returns, smart re-order list, purchase analytics, **scan a distributor bill photo** to fill the purchase automatically (optional) |
| **Hospital supply** | Hospital / clinic customers, invoices with batch and expiry, payments and receipts, withholding tax, ageing and statements |
| **Quotations** | Quick price quotations (name, pak size, rate), numbered per branch per year, printed on A4, copied for WhatsApp, turned into an invoice |
| **Credit (udhar)** | Customer khata, payments, reminders |
| **Branches and roles** | Head office and branches, Administrator / Branch Head / Salesman / Order Registerer roles, audit log of every change |
| **Reports** | Sales, profit, cash flow, counter closing, controlled-drug register |
| **Updates** | Signed automatic updates for the desktop app |

A Pakistani medicine catalogue is included so new stores start with medicine names ready.

---

## How it fits together

```
 Counter PCs (Windows)               Cloud server (Linux VPS)
 ┌──────────────────────┐   HTTPS    ┌───────────────────────────────┐
 │ MedStore desktop app │ ─────────► │ Caddy (HTTPS) → MedStore API  │
 │ (JavaFX)             │            │                 → MySQL 8     │
 └──────────────────────┘            └───────────────────────────────┘
```

| Folder | Contents |
|---|---|
| `common/` | Shared models and business rules (Java 17) |
| `server/` | REST API server, database migrations, Docker files |
| `desktop/` | JavaFX desktop app used at the counters |
| `launcher/` | Starts the desktop app and installs signed updates |
| `tools/` | Release and code-generation tools |

---

## Getting started

### Requirements

- Java 17 or newer (JDK) and Maven 3.9+ to build
- For the server: a Linux VPS with Docker (2 GB RAM is enough), and a domain name
- For the counters: Windows 10/11 PCs

### 1. Build

```bash
mvn -B install
```

This produces:

- `server/target/medstore-server.jar` — the API server
- `desktop/target/medstore-desktop.jar` — the counter app
- `launcher/target/medstore-launcher.jar` — the launcher with automatic updates

### 2. Run the server

On the VPS, in the `server/` folder (with `target/medstore-server.jar` copied in):

```bash
cp .env.example .env      # then edit .env: passwords, domain, first ADMIN password
docker compose up -d --build
```

Check `https://<your-domain>/api/health` shows `{"status":"ok"}`.
Full guide, including a managed-database option: **[DEPLOY-CLOUD.md](DEPLOY-CLOUD.md)**.

### 3. Run the desktop app

```bash
java -jar desktop/target/medstore-desktop.jar
```

On first start enter the server address (`https://<your-domain>`), then sign in as `ADMIN`
with the first password you set in `.env`. Change it straight away in Settings, and remove
`ADMIN_INITIAL_PASSWORD` from `.env`.

Then, in Settings:

- store name, address, phone and NTN (printed on bills, invoices and quotations);
- printers and letterhead margins;
- quotation validity, terms and signatory.

How to use each screen: **[USER_MANUAL.md](USER_MANUAL.md)**.

---

## Security

- Real passwords and keys belong only in the server's `.env` file, which is never committed.
- The database is never exposed to the internet; only HTTPS (ports 80/443) is open.
- Every user signs in with their own account; each role sees only what it needs; changes are
  recorded in the audit log.
- Desktop updates are accepted only when signed with the release key. The private signing key
  stays on the release PC and is never committed.
- The optional bill-scan API key is set on the server only; counter PCs never hold it.

---

## Development

```bash
mvn -B install                       # build everything and run the tests
java -jar server/target/medstore-server.jar   # needs DB_HOST, DB_USER, DB_PASSWORD, JWT_SECRET
```

Database tests run only when `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` and `DB_PASSWORD`
point at a test database; otherwise they are skipped.

After changing a server DAO or service signature, regenerate the desktop stubs:

```bash
java -cp server/target/medstore-server.jar tools/GenerateDesktopStubs.java
```

---

## Author

**Software created by Lucky.**

## Licence

Copyright © 2026 Lucky. All rights reserved.
No licence is granted: you may view the code, but copying, changing or redistributing it
needs written permission from the author.
