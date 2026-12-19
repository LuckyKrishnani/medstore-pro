# MedStore Pro — Cloud Deployment (multi-branch)

```
 Branch PCs (any Wi-Fi / internet)          Cloud
 ┌──────────────┐  HTTPS   ┌─────────────────────────┐    ┌──────────────┐
 │ MedStore app │ ───────► │ MedStore API (port 8080)│ ─► │ MySQL 8      │
 │ (desktop)    │          │ login, branch rules     │    │ all branches │
 └──────────────┘          └─────────────────────────┘    └──────────────┘
```

* The desktop app contains **no database and no passwords**. It only needs the server address.
* Every record carries a `branch_code`. All branches write to the same database, so the
  **main branch (head office) always has the complete record** of every branch.
* Branch staff only see their own branch. The head-office admin can switch the
  dashboard and reports to one branch or to **All branches**, and has the
  **Branches** screen (add branches, create branch admins, branch comparison).

## What each role can do

| | Salesman | Branch admin | Head-office admin |
|---|---|---|---|
| Billing, customers | own branch | own branch | own branch |
| Stock, purchases, returns, cash flow | — | own branch | own branch |
| Reports / lists | own branch | own branch | any branch or ALL |
| Add branches, create branch admins | — | — | ✔ |
| Store name / address on receipts | — | — | ✔ |

Stock is kept **per branch**: a bill can only use the stock of the branch it is made in.
Customers, suppliers, companies and categories are shared by all branches.

## Free option — Oracle Cloud Always Free, no domain

Step by step for beginners: **[docs/FREE-SERVER.md](docs/FREE-SERVER.md)**.

## Option A — one VPS with Docker (recommended, ~US$6–12/month)

Any Linux VPS (DigitalOcean, Hetzner, Contabo, AWS Lightsail …) with 2 GB RAM.

1. Point a domain or sub-domain (e.g. `medstore.yourshop.com`) at the VPS IP.
2. On your PC build the server:
   `mvn -pl common,server -am package -DskipTests`
3. Copy the `server/` folder (with `target/medstore-server.jar`) to the VPS.
4. In that folder create `.env` (keep it secret):

   ```
   DOMAIN=medstore.yourshop.com
   DB_PASSWORD=<long random password>
   MYSQL_ROOT_PASSWORD=<another long random password>
   JWT_SECRET=<64 random characters>
   MAIN_BRANCH=BR001
   MAIN_BRANCH_NAME=Darshan Medical Store (Head Office)
   STORE_TIMEZONE=Asia/Karachi        # shop-local time on bills and reports (Asia/Kolkata for India)
   ADMIN_INITIAL_PASSWORD=<first ADMIN password, 8+ characters>
   ```

   Random values: `openssl rand -base64 48`
5. `docker compose up -d --build`
6. Open `https://medstore.yourshop.com/api/health` → `{"status":"ok"}`.
7. Remove `ADMIN_INITIAL_PASSWORD` from `.env` after the first login (it is only
   used when the database has no users).

Caddy obtains the HTTPS certificate automatically. MySQL is not reachable from the internet.

## Option B — managed database + any Java host

Use a managed MySQL 8 (Aiven, DigitalOcean Managed MySQL, AWS RDS, Azure …) and run
`java -jar medstore-server.jar` on any host (Render, Railway, Fly.io, a VM).
Put it behind HTTPS (the platform usually does this).

| Environment variable | Meaning | Default |
|---|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | MySQL connection | localhost, 3306, medstore, medstore, — |
| `DB_URL` | full JDBC URL (overrides the above) | — |
| `DB_SSL_MODE` | `REQUIRED` for managed DBs, `DISABLED` only on a private network | `REQUIRED` |
| `JWT_SECRET` | login-token key, **32+ random characters** | required |
| `JWT_HOURS` | how long a login lasts | 12 |
| `MAIN_BRANCH`, `MAIN_BRANCH_NAME` | head-office branch | `BR001` |
| `ADMIN_INITIAL_PASSWORD` | creates the first `ADMIN` if there are no users | — |
| `TRUST_PROXY` | `true` when behind a reverse proxy that sets `X-Forwarded-For` | false |
| `STORE_TIMEZONE` | shop-local time zone for bill dates, reports and the database clock | `Asia/Karachi` |
| `PORT` | HTTP port | 8080 |
| `BILL_SCAN_API_KEY` | Claude API key used by **Purchase → Scan bill** (also accepts `ANTHROPIC_API_KEY`). Lives only on the server, never on branch PCs. Without it the Scan bill button says the service is not set up. | — |
| `BILL_SCAN_MODEL`, `BILL_SCAN_EFFORT` | model and effort used to read bills | `claude-opus-5-5`, `high` |
| `BILL_SCAN_BACKUP_MODEL` | optional second model, used only when the main one is busy or down (e.g. `claude-sonnet-5-5`) | none |
| `BILL_SCANS_DIR` | folder that keeps the bill photos/PDFs attached to purchases (back it up) | `bill-scans` next to the server |

**If bill reading is unavailable** (no internet on the server, the service busy or down, the key
refused or not set), Scan bill still works:

- *Short outage*: the bill waits with its photo ("waiting for the reading service"); the server tries
  again by itself (1 min, 2, 5, 10 … up to about 6 hours) and the bill fills in when the service is back.
  **Try again now** and **Enter by hand now** are on the screen.
- *No key / key refused / unreadable photo*: the bill opens at once for entry by hand beside the photo.
- Entered by hand, the same checks apply: the lines must add up to the bill's net total, the invoice
  must not be a duplicate, expiry, MRP and price changes are checked. The photo stays with the purchase.
- A read cut off by a server restart is picked up again automatically.

The server creates/migrates all tables on start-up (existing LAN databases are upgraded
in place; old rows are assigned to the main branch).

## Moving the existing data to the cloud

From the old server PC: `mysqldump --single-transaction --routines medstore > medstore.sql`,
then load it into the cloud MySQL (`mysql -h <host> -u medstore -p medstore < medstore.sql`)
**before** the first start of the API. `Documents\MedStore-private\legacy-local-dump-2026-12-15.sql` (kept outside the project on purpose) is the
copy of the database that was bundled with the old installer (seed data only).

## Setting up the branch PCs

1. Run the MedStore installer (it includes Java; later versions arrive automatically).
2. First start → **Connect to Cloud Server** → enter `https://medstore.yourshop.com`.
3. Log in. The branch comes from the user account — nothing else to configure.

The address can be changed later in **Settings → Cloud Server**.

## Automatic updates

Branch PCs update themselves. The installer (`MedStore-<version>.exe`) puts a small
launcher, Java 21 and the app on the PC; nothing else needs installing. Each time MedStore
opens, the launcher asks the server for the newest release for that PC's branch, downloads
it with a progress bar, checks its size, SHA-256 and **signature**, and only then opens it.
Without internet it opens the version it already has and tries again next time.

**One-time setup (on the PC that builds releases, never on the server)**

    tools\release.bat genkey

This makes the signing key. The private key is saved in
`%USERPROFILE%\.medstore-release\release-private.key`. Copy it to a USB stick and keep it
somewhere safe: without it no further updates can be published. Never put it on the server
or in git. The public key goes into `launcher\src\main\resources\release-public.key` and is
built into every installer.

**The easy way (GitHub releases)**

1. Push a tag such as `v2.2.0`: GitHub Actions builds and publishes the release.
2. On the release PC run `tools/publish-update.sh 2.2.0`. It signs the app and adds
   `medstore-desktop-2.2.0.jar`, `2.2.0.release.json` and `latest.release.json` to the release.
3. On the server run `sudo bash install-server.sh` again. It upgrades the server, copies the
   signed app into the releases folder, and every PC updates at its next start.

"This PC only" installs need nothing: they read `latest.release.json` from GitHub at each start.

**Publishing a release by hand**

1. Write the notes: `release-notes\2.1.0-en.txt` (and, if you like, `2.1.0-ur.txt`).
2. Run `tools\release.bat 2.1.0` (add a minimum version and/or a branch list if needed:
   `tools\release.bat 2.1.0 2.1.0 BR001`). This builds and tests everything and signs the app.
3. Copy `dist\releases\medstore-desktop-2.1.0.jar` and `2.1.0.release.json` to the server's
   releases folder (environment variable `RELEASES_DIR`, default `releases` next to the server).
   With Docker (Option A) that is the `releases` folder next to `docker-compose.yml`.
4. Head office → **Branches → App versions → Look for new releases**.

**Controlling a release** (Branches → App versions)

- **Rollout…**: offer it to some branches first (e.g. `BR001`), then clear the list for all.
- **Minimum version…**: PCs below it get "Please update" and can't work until they update.
- **Withdraw**: PCs on that version go back to the previous one the next time they open.
- The **PCs** table shows each PC's branch and version; every change of version is in the
  Audit Log (`APP_UPDATE`).

A new version that fails to start twice is put back automatically on that PC and not
offered to it again. The app never restarts by itself: when an update is waiting a yellow
bar appears, and **Restart and update** is refused while a bill is open.

Server updates with database changes need nothing extra: migrations run when the server
starts and can safely run again. Take a database backup first.

## Adding a branch

Head-office admin → **Branches** → enter code (e.g. `BR002`) and name → **Save Branch** →
select it → **Create Branch Admin**. The branch admin then creates the salesmen of that
branch in **Salesmen**.

## Backups

* Docker option: run daily on the VPS (cron):
  `docker compose exec -T mysql sh -c 'mysqldump -umedstore -p"$MYSQL_PASSWORD" --single-transaction medstore' | gzip > backups/medstore-$(date +%F).sql.gz`
  and copy the `backups/` folder off the server (e.g. rclone to Google Drive).
* Managed database: enable the provider's automatic daily backups.

`installer/backup.bat` and `installer/setup-auto-backup.bat` belong to the old LAN setup
and no longer apply.
