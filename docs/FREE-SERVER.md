# Free server for MedStore Pro (no domain needed)

This guide sets up the MedStore server at no cost. It uses Oracle Cloud's **Always Free** plan and a free
address made from the server's IP number (sslip.io). The address works with HTTPS, and you don't buy anything.

**Time:** about 30 minutes, once.
**You need:**
- an email address;
- a mobile number;
- a debit or credit card, used only to check that you are a real person.

Oracle's Always Free resources do not charge the card.

> Oracle's screens change from time to time, so a button may have a slightly different name.
> The free limits are set by Oracle and can change. At the time of writing the free Arm server allows
> 2 CPUs and 12 GB memory in total, which is more than MedStore needs.

---

## Step 1: Create the Oracle Cloud account

1. Open **https://www.oracle.com/cloud/free/** and click **Start for free**.
2. Fill in your details.
   - For **Home Region**, choose the one nearest to you, for example **UAE East (Dubai)** or **India West (Mumbai)**.
   - You cannot change the home region later.
3. Verify the card. Wait for the email that says your account is ready, then sign in.

## Step 2: Create the server

1. In the Oracle console, open the menu ☰ and go to **Compute → Instances**, then click **Create instance**.
2. **Name:** `medstore`
3. **Image and shape:** click **Edit**.
   - **Image:** click **Change image** and choose **Canonical Ubuntu** (24.04 or 22.04).
   - **Shape:** click **Change shape**, choose **Ampere**, then **VM.Standard.A1.Flex**.
     Set **2 OCPUs** and **12 GB** memory. It shows the label "Always Free-eligible".
4. **Networking:** keep the defaults, and make sure **Assign a public IPv4 address** is on.
5. **Add SSH keys:** choose **Generate a key pair for me**, then click **Save private key**.
   Keep this file safe: it is the key to your server.
6. Click **Create**. When the status turns green (**Running**), copy the **Public IP address**, for example `152.67.10.20`.

If Oracle says it is **out of capacity** for Ampere, try again later, or pick another
**Availability domain** in the placement section.

## Step 3: Open the web ports

1. On the instance page, click the **subnet** link under *Primary VNIC*.
2. Click the **Default Security List**, then click **Add Ingress Rules**.
3. Fill in:
   - **Source CIDR:** `0.0.0.0/0`
   - **IP Protocol:** TCP
   - **Destination Port Range:** `80,443`
4. Click **Add Ingress Rules**.

## Step 4: Install MedStore on the server

1. On your Windows PC, open **PowerShell** in the folder where the private key was saved.
2. Make the key private (Windows refuses keys that other users can read):

   ```powershell
   icacls .\ssh-key-*.key /inheritance:r /grant:r "$($env:USERNAME):R"
   ```

3. Connect, using your own key file name and IP address:

   ```powershell
   ssh -i .\ssh-key-2026-12-19.key ubuntu@152.67.10.20
   ```

   Type `yes` the first time.
4. On the server, run:

   ```bash
   curl -fsSLO https://github.com/LuckyKrishnani/medstore-pro/releases/latest/download/install-server.sh
   sudo bash install-server.sh
   ```

5. Answer the questions:
   - **Domain:** just press **Enter**. The script makes a free address such as `152-67-10-20.sslip.io`.
   - **Main branch name** and **time zone:** press Enter for the defaults, or type your own.
   - **First ADMIN password:** choose one, at least 8 characters.
6. At the end the script prints your server address, for example **`https://152-67-10-20.sslip.io`**.
   Write it down. To test it, open `https://152-67-10-20.sslip.io/api/health` in a browser.
   It should show `{"status":"ok"}` (the first time it can take a minute).

## Step 5: Connect the PCs

On **every** PC, this one and the others:

1. Download **MedStore-Pro-Setup** from https://github.com/LuckyKrishnani/medstore-pro/releases/latest and run it.
   If Windows warns you, click **More info**, then **Run anyway**.
2. Open **MedStore Pro**. In **Cloud Server**, type the address from step 4, for example `https://152-67-10-20.sslip.io`.
3. Sign in as **ADMIN** with the password you chose.
   - Change it in **Settings** straight away.
   - Create an account for each person in **Staff & Users**.
   - On the other PCs, people sign in with their own accounts.

After the first sign-in, delete the first-password line on the server:

```bash
sudo sed -i '/^ADMIN_INITIAL_PASSWORD=/d' /opt/medstore/.env
```

---

## Keep your data safe

- **Oracle can reclaim idle free servers.** Oracle may take back an Always Free server that stays almost idle
  (under 20% CPU) for 7 days. A medical-store server is often that quiet. Two protections:
  1. Turn on the daily backup below, and copy backups off the server now and then.
  2. Optionally upgrade the account to **Pay As You Go** (Billing → Upgrade). Idle reclaiming applies to
     free-only accounts. Always Free resources stay free, but anything you create beyond the free limits
     would be charged, so create nothing else.
- **Daily backup** (on the server, once):

  ```bash
  sudo tee /etc/cron.d/medstore-backup >/dev/null <<'EOF'
  30 23 * * * root cd /opt/medstore && docker compose exec -T mysql sh -c 'mysqldump -umedstore -p"$MYSQL_PASSWORD" --single-transaction medstore' | gzip > backups/medstore-$(date +\%F).sql.gz && find backups -name "*.sql.gz" -mtime +30 -delete
  EOF
  ```

  Copy the backups to your PC from Windows PowerShell:

  ```powershell
  scp -i .\ssh-key-2026-12-19.key -r ubuntu@152.67.10.20:/opt/medstore/backups .
  ```

- **Upgrading MedStore later:** connect as in step 4 and run `sudo bash install-server.sh` again. Your data and settings are kept.

## If something does not work

| Problem | What to do |
|---|---|
| `/api/health` does not open | Check the ingress rule in step 3 (ports `80,443`). Wait a minute and try again. |
| The PC app says it cannot connect | Check the address starts with `https://` and has dashes, for example `https://152-67-10-20.sslip.io`. |
| `ssh` says the key permissions are too open | Run the `icacls` command from step 4 again, in the folder that has the key. |
| The server's IP address changed | That happens only if the instance is deleted and recreated. Run the script again and give each PC the new address (Settings → Cloud Server). |
| Logs | `cd /opt/medstore && sudo docker compose logs api --tail 100` |
