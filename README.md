<p align="center"><img src="docs/logo.png" alt="Darshan Drug Agency" width="260"></p>

# MedStore Pro

**Pharmacy and medical-store management software — software created by Lucky.**

MedStore Pro runs a medical store or drug agency with one or more branches: point-of-sale
billing, stock with batch and expiry, purchases, hospital supply with invoices and payments,
quotations, credit (udhar), reports and more. One cloud server holds the data; every counter
PC runs the desktop app and connects to it over HTTPS.

Built for Darshan Drug Agency (Mithi, Sindh) and usable by any store.

---

## User guide

**[MedStore Pro User Guide (PDF)](docs/MedStore-Pro-User-Guide.pdf)**: installing, first sign-in and every
screen step by step, with screenshots. Its source is [docs/user-guide.html](docs/user-guide.html).

## Screenshots

The screenshots use made-up demo data.

| | |
|---|---|
| ![Sign in](docs/screenshots/01-login.png) <br> **Sign in** | ![Dashboard](docs/screenshots/02-dashboard.png) <br> **Dashboard**: today's sales, alerts, 7-day chart |
| ![POS billing](docs/screenshots/03-pos-billing.png) <br> **POS billing**: barcode or search, pack / strip, cash / EasyPaisa / udhar | ![Inventory](docs/screenshots/04-inventory.png) <br> **Inventory**: stock, batches and expiry |
| ![Purchase](docs/screenshots/05-purchase.png) <br> **Purchase**: distributor bills with batch and expiry | ![Udhar](docs/screenshots/07-udhar.png) <br> **Udhar (credit)** ledger |
| ![Hospital invoices](docs/screenshots/12-invoices-payments.png) <br> **Hospital invoices and payments** | ![Quotation](docs/screenshots/13-quotation.png) <br> **Quotation** |
| ![Printed quotation](docs/screenshots/17-quotation-print.png) <br> **Printed quotation** (A4) | ![Reports](docs/screenshots/09-reports.png) <br> **Reports** |

More screens are shown in the [user guide](docs/MedStore-Pro-User-Guide.pdf) and in [docs/screenshots](docs/screenshots/).

---

## Features

| Area | What it does |
|---|---|
| **POS billing** | Fast keyboard billing, barcode and GS1 scanning, pack / strip selling, discounts with manager PIN, thermal or A4 receipts |
| **Stock** | Batches with expiry (first-expiring sold first), low-stock and near-expiry alerts, recount, write-off, stock transfers between branches |
| **Purchases** | Supplier bills with discount % and tax % per item, supplier returns, smart re-order list, purchase analytics, **scan a distributor bill photo** to fill the purchase automatically (optional) |
| **Hospital supply** | Hospital / clinic customers, invoices with batch and expiry, payments and receipts, withholding tax, ageing and statements |
| **Quotations** | Quick price quotations (name, pak size, rate), numbered per branch per year, printed on A4, copied for WhatsApp, turned into an invoice |
| **Credit (udhar)** | Customer khata, payments, reminders |
| **Branches and roles** | Head office and branches, Administrator / Branch Head / Salesman / Order Registerer / Hospital Operator roles, audit log of every change |
| **Reports** | Sales, profit, cash flow, counter closing, controlled-drug register |
| **Medicine search** | One search bar on every screen: matches drop down as you type, names starting with the typed text first, ↓ ↑ Enter to pick |
| **Updates and backups** | Signed automatic updates that keep all data; automatic safety copy before every update and daily; backup and restore to move a shop to another PC |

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

## Install

Everything installs from this GitHub page. Nothing needs to be built.

**[⬇ Download the latest release](https://github.com/LuckyKrishnani/medstore-pro/releases/latest)**

On every PC (Windows 10 / 11):

1. Download **MedStore-Pro-Setup-x.y.z.exe** and run it.
   - Java and the database are included, and administrator rights are not needed.
   - If SmartScreen says "Windows protected your PC", click **More info**, then **Run anyway**.
2. Open **MedStore Pro** from the Start menu or the desktop shortcut.
3. Choose how this PC uses MedStore:

| | **This PC only** | **Connect to a MedStore server** |
|---|---|---|
| For | One shop | Branches in different places, or using it from anywhere |
| Cost | Free, no internet or domain | A server: free on Oracle Cloud, or a paid VPS |
| Data is kept | On this PC | On the server |
| Other PCs | Same shop network, connected to this PC | Any PC with internet |

On a PC where you cannot run a setup program, use **MedStore-Pro-x.y.z-portable.zip**: unzip it and run `MedStore Pro.exe`.

### A. This PC only

1. Choose **This PC only**.
2. Type the shop name and choose the password for `ADMIN`, the first user.
3. Click **Start**. The first start creates the database and loads the medicine catalogue, in about a minute.
4. Sign in as `ADMIN` and add your staff in **Staff & Users**.

**Other PCs in the same shop:**

1. On the main PC, tick **Settings → Cloud Server → Let other PCs in this shop connect to this PC**.
2. Close MedStore and open it again. If Windows asks, allow it on private networks.
3. Settings now shows the address for the other PCs, for example `http://192.168.1.5:8090`.
4. On each other PC, install MedStore, choose **Connect to a MedStore server**, and type that address.

The main PC must be on, with MedStore open, while the others work. Its data is in `%LOCALAPPDATA%\MedStore\local`.

**Backups and moving to another PC:**

- Updates never delete data. A safety copy is saved automatically before every update and once a day
  (the last 7 are kept in `%LOCALAPPDATA%\MedStore\local\backups`).
- **Settings → Backup & move data → Back up now** saves everything (stock, bills, purchases, hospitals,
  users, bill photos) in one `.zip` file. Keep a copy on a USB stick or Google Drive.
- To move the shop to another PC or laptop: make a backup, install MedStore on the new PC, choose
  **This PC only**, click **Moving from another PC? Restore a backup instead…** and pick the file.
  Sign in with the same user IDs and passwords as before.

### B. With a server

**No money and no domain?** Follow **[the free server guide](docs/FREE-SERVER.md)**: Oracle Cloud Always Free
and a free sslip.io address, step by step for beginners.

Otherwise you need any Ubuntu or Debian VPS with 2 GB RAM. A domain is optional: press Enter at the domain question
and the script makes a free address from the server IP. On the VPS run:

```bash
curl -fsSLO https://github.com/LuckyKrishnani/medstore-pro/releases/latest/download/install-server.sh
sudo bash install-server.sh
```

The script:

- installs Docker;
- asks for the domain and the first ADMIN password;
- creates random database passwords;
- starts the server with HTTPS.

Check that `https://<your-domain>/api/health` shows `{"status":"ok"}`.
Manual install, a managed-database option and backups: **[DEPLOY-CLOUD.md](DEPLOY-CLOUD.md)**.

Then on each PC choose **Connect to a MedStore server**, type `https://<your-domain>`, and sign in as `ADMIN`.

- Change that password straight away in Settings.
- Then delete the `ADMIN_INITIAL_PASSWORD` line from `/opt/medstore/.env` on the server.

### Updates

New versions reach every installed copy by themselves:

- **This PC only:** at each start the app checks GitHub and installs a newer signed version.
- **With a server:** run `sudo bash install-server.sh` again on the server. It upgrades the server and
  passes the new app version to every connected PC, which installs it at its next start.

Only versions signed with the MedStore release key are installed.

You can change the choice later in **Settings → Cloud Server → Change how this PC connects**. Nothing is deleted.

### Set up the store

In Settings, fill in:

- store name, address, phone and NTN (printed on bills, invoices and quotations);
- printers and letterhead margins;
- quotation validity, terms and signatory.

How to use each screen: **[User Guide (PDF)](docs/MedStore-Pro-User-Guide.pdf)**.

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

Building needs Java 17+ (JDK) and Maven 3.9+.

### Making a release

1. Set the new version in all five `pom.xml` files.
2. Add `release-notes/vX.Y.Z.md`.
3. Push a tag such as `v2.2.0`.
4. When the release is published, run `tools/publish-update.sh 2.2.0` on the release PC. It signs the app with
   the private release key and adds the update files, so installed copies update themselves.

GitHub Actions ([release.yml](.github/workflows/release.yml)) builds the Windows setup program
(with Java and a trimmed MySQL for "This PC only"), the portable zip, the server bundle and the jars,
and publishes them as a release.
The setup program is made by [installer/package-windows.sh](installer/package-windows.sh) with jpackage.

---

## Author

**Software created by Lucky.**

## Licence

Copyright © 2026 Lucky. All rights reserved.
No licence is granted: you may view the code, but copying, changing or redistributing it
needs written permission from the author.

The Windows setup program includes MySQL Community Server for the "This PC only" mode. MySQL is made by Oracle
and licensed under the GNU GPL version 2; its licence is in the installed `app\mysql\LICENSE`, and its source code
is available at https://github.com/mysql/mysql-server.
