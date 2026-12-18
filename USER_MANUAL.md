# MedStore Pro — Complete User Manual

> **Note:** this is the older, longer manual (written for version 1). The current illustrated guide is
> **[docs/MedStore-Pro-User-Guide.pdf](docs/MedStore-Pro-User-Guide.pdf)**.
### Darshan Medical Store | Version 1.0.0

---

## TABLE OF CONTENTS

1. [Getting Started — First Login](#1-getting-started--first-login)
2. [Understanding the Dashboard](#2-understanding-the-dashboard)
3. [Daily Billing (POS)](#3-daily-billing-pos)
4. [Inventory Management](#4-inventory-management)
5. [Purchase Management](#5-purchase-management)
6. [Smart Orders — Auto Reorder](#6-smart-orders--auto-reorder)
7. [Sale Returns](#7-sale-returns)
8. [Udhar (Credit / Khata)](#8-udhar-credit--khata)
9. [Supplier Management](#9-supplier-management)
10. [Supplier Returns](#10-supplier-returns)
11. [Company Master](#11-company-master)
12. [Hospital Supply Module](#12-hospital-supply-module)
13. [Reports](#13-reports)
14. [Cash Flow Ledger](#14-cash-flow-ledger)
15. [Purchase Analytics](#15-purchase-analytics)
16. [Counter Closing (Shift End)](#16-counter-closing-shift-end)
17. [Salesman Management](#17-salesman-management)
18. [Bill Lookup & Bill Edit](#18-bill-lookup--bill-edit)
19. [Bill Scanning (OCR)](#19-bill-scanning-ocr)
20. [Settings & Configuration](#20-settings--configuration)
21. [Keyboard Shortcuts](#21-keyboard-shortcuts)
22. [Roles & Permissions](#22-roles--permissions)
23. [Backup & Data Safety](#23-backup--data-safety)
24. [Troubleshooting](#24-troubleshooting)

---

## 1. Getting Started — First Login

### How to Open the App

Launch **MedStore Pro** from the desktop shortcut or Start Menu.

### Login Screen

| Field | What to enter |
|---|---|
| **User ID** | `ADMIN` (for admin/owner) or your salesman ID e.g. `SM-001` |
| **Password** | Your password (set during setup or changed in Settings) |

Press **Enter** or click **Login**.

- **ADMIN** → goes to Admin Dashboard (full access)
- **Salesman** → goes to Salesman Dashboard (billing + inventory only)

> **Wrong password?** The screen shows an error message. Try again. There is no lockout by default.

### First-Time Setup (if screen shows a Setup Wizard)

If this is a brand-new installation, a Setup Wizard appears:

1. **Store Details** — Enter your store name, address, owner name, phone
2. **Database** — Usually pre-filled; click "Test Connection" to verify
3. **Create Admin Account** — Set a strong password (remember this — no recovery without database access)
4. **Add Counter Staff** — Optionally add salesman accounts now (can be done later)
5. **Receipt Settings** — Enter what should print at the top/bottom of every bill
6. **Finish** — App restarts and shows the login screen

---

## 2. Understanding the Dashboard

### Admin Dashboard

After login as ADMIN, the main screen has three parts:

```
┌─────────────────────────────────────────────────────────────┐
│  TOPBAR: [Search]  [Branch: BR001]  [🔔 Notifications]  [Logout] │
├──────────┬──────────────────────────────────────────────────┤
│          │                                                  │
│ SIDEBAR  │              MAIN CONTENT AREA                  │
│ (Menu)   │         (Changes with each module)               │
│          │                                                  │
└──────────┴──────────────────────────────────────────────────┘
```

#### Sidebar Menu (14 sections)

| Section | Menu Item | What it does |
|---|---|---|
| MAIN MENU | POS Billing | Open billing/checkout screen |
| | Inventory | Manage all medicines & stock |
| | Bill Lookup | Search any past bill |
| TRANSACTIONS | Purchase | Record goods received from suppliers |
| | Udhar | Customer credit / khata ledger |
| | Supplier Return | Return goods back to distributor |
| MASTER DATA | Suppliers | Add/edit distributors |
| | Companies | Add/edit pharmaceutical companies |
| | Salesmen | Manage counter staff accounts |
| ANALYTICS | Reports | Sales, stock, expiry reports |
| | Cash Flow | Full income & expense ledger |
| | Purchase Analytics | Analyse purchase history |
| | Smart Orders | Auto-generate purchase orders |
| HOSPITAL SUPPLY | Hospital Customers | Manage hospital/clinic accounts |
| | Create Invoice | Bill a hospital for bulk medicines |
| | Invoices & Payments | Track hospital invoices & collections |
| SYSTEM | Counter Closing | Open/close counter, count cash |
| | Settings | Configure store, printer, backup |

#### Dashboard KPI Cards (6 boxes at the top)

| Card | What it shows |
|---|---|
| Today's Sales (₹) | Total billing amount for today |
| Month Sales (₹) | This month's cumulative sales |
| Cash Balance (₹) | Current net cash (sales minus purchases) |
| Bills Today | Number of bills created today |
| Low Stock Items | Count of medicines below minimum level |
| Expiring ≤60 Days | Medicines expiring within 2 months |

#### Notifications Panel (Bell icon)

Click 🔔 to see:
- Medicines with very low stock (below minimum)
- Medicines expiring within 6 days (critical, shown in red)
- System status (Redis, printer, etc.)

#### Quick Action Tiles

Six large buttons for the most used screens: POS Billing, Purchase, Inventory, Suppliers, Udhar, Reports.

#### Counter Activity Table

Shows today's counter opening/closing records — who opened which counter at what time, how many bills, and whether it is still open.

---

## 3. Daily Billing (POS)

This is the most-used screen. Press **F1** anywhere or click **POS Billing** in the sidebar.

### Screen Layout

```
┌──────────────────────┬──────────────────────────────────────────┐
│   MEDICINE SEARCH    │           BILLING AREA                   │
│                      │                                          │
│  [Search box]        │  Selected Medicine Info Strip            │
│  [Company filter ▼]  │  ─────────────────────────────────────── │
│  [Distributor ▼]     │  Add Item: [Qty] [Pack] [Disc%] [+Add]   │
│  [Clear filters]     │  ─────────────────────────────────────── │
│                      │  CART TABLE                              │
│  Search results      │  (Item | Qty | Rate | Disc% | Total | ✕) │
│  (click to select)   │  ─────────────────────────────────────── │
│                      │  Subtotal: ₹____                         │
│                      │  Discount: ₹____                         │
│                      │  TOTAL:    ₹____                         │
│                      │  ─────────────────────────────────────── │
│                      │  Customer: [Name] [Phone]                │
│                      │  Payment: [CASH ▼] Paid: [₹] Change: [₹] │
│                      │  [Save & Print F10]  [Clear Esc]         │
└──────────────────────┴──────────────────────────────────────────┘
```

### Step-by-Step: How to Sell

**Step 1 — Find the medicine**

Type the medicine name (or generic name, or company name) in the search box on the left. Results appear instantly. You can also scan the barcode — the cursor should be in the search box when you scan.

Use the **Company** or **Distributor** dropdowns to narrow results.

Click on a medicine from the list to select it.

**Step 2 — Check medicine details**

After selecting, a strip appears showing:
- Medicine name, company, distributor
- Available stock (quantity in hand)
- Sale price, MRP, batch number, expiry date

> If the expiry date is near or the stock is very low, the strip shows a warning.

**Step 3 — Add to cart**

Fill in the fields:

| Field | What to enter |
|---|---|
| **Quantity** | How many packets or pieces |
| **Pack Size** | Pieces per packet (auto-fills from inventory; change if selling loose) |
| **Packet / Loose** | Toggle button — "Packet" if selling full strips/boxes; "Loose" if selling individual tablets |
| **Discount %** | Optional discount on this item (0 by default) |

Click **Add to Cart** (or press Enter if cursor is in quantity field).

> The system checks stock. If not enough, it shows an error and does not add the item.

**Step 4 — Add more items**

Repeat Steps 1–3 for each medicine the customer wants. All items accumulate in the cart table on the right.

To remove an item from the cart, click the **✕** button in that row.

**Step 5 — Fill customer info (optional)**

- For **walk-in** customers: Type name and phone (optional, for record only)
- For **credit (Udhar) customers**: Start typing the customer's name in the credit search box; matching existing customers appear. Click to select — the bill will be linked to their ledger.

**Step 6 — Payment**

| Field | What to do |
|---|---|
| **Payment Method** | Choose CASH, CARD, UPI, or CREDIT from dropdown |
| **Amount Paid** | Type how much cash the customer gives (for CASH method) |
| **Change** | System calculates automatically (shown in green) |

> If payment method is **CREDIT**, no "amount paid" is needed — the full bill goes to the customer's Udhar account.

**Step 7 — Save & Print**

Click **Save & Print [F10]** or press **F10**.

The system will:
1. Generate a unique invoice number (e.g. INV-2026-06-00042)
2. Deduct stock for all items
3. Record the payment in cash flow
4. Open the print preview → click Print to get the 80mm thermal receipt

The cart clears automatically after saving. You are ready for the next customer.

**To cancel** the current bill without saving: press **Esc** or click **Clear**.

### Useful Tips for Billing

- **Barcode scanner** — Keep cursor in the search box and scan; item loads automatically
- **F8** — Repeat the last added item (useful for selling same medicine again)
- **F10** — Save & Print (works from anywhere on billing screen)
- **Enter key** on barcode field — Adds item to cart immediately

---

## 4. Inventory Management

Click **Inventory** in the sidebar or press **F2**.

### Screen Layout

```
┌─────────────────────────────────────────────────────────────────┐
│ [Search name...] [Company ▼] [Distributor ▼]                   │
│ [Refresh] [Print] [Export Excel] [Import CSV] [Clear All] [New] │
├──────────────────────────────────┬──────────────────────────────┤
│   MEDICINE LIST TABLE            │   MEDICINE DETAIL FORM       │
│                                  │                              │
│ Barcode | Name | Company | Stock │  Barcode: [___________]      │
│ Price   | Expiry | Batch         │  Name*: [_______________]    │
│                                  │  Generic: [_____________]    │
│ (click any row to edit on right) │  Company*: [___________▼]   │
│                                  │  Category: [___________▼]   │
│                                  │  Unit: [PCS ▼]              │
│                                  │  Purchase Price: [______]    │
│                                  │  Sale Price: [_______]      │
│                                  │  MRP: [__________]          │
│                                  │  Tax %: [____]              │
│                                  │  Stock Qty: [_______]       │
│                                  │  Min Stock Level: [_____]   │
│                                  │  Expiry Date: [📅]          │
│                                  │  Batch No: [__________]     │
│                                  │  Active: [✓]                │
│                                  │  [Save] [New] [Delete][Reset]│
└──────────────────────────────────┴──────────────────────────────┘
```

### How to Add a New Medicine

1. Click **New Medicine** button (top right)
2. Fill in the form on the right:
   - **Name** (required) — full brand name e.g. "Paracetamol 500mg"
   - **Generic Name** — e.g. "Paracetamol"
   - **Company** (required) — select from dropdown (add company first if not listed)
   - **Category** — Tablet, Syrup, Injection, Cream, etc.
   - **Purchase Price** — what you pay the distributor (per strip/pack)
   - **Sale Price** — what you charge the customer
   - **MRP** — printed maximum retail price
   - **Tax %** — GST applicable
   - **Stock Qty** — current quantity in hand
   - **Min Stock Level** — when stock falls below this, alert is raised
   - **Expiry Date** — batch expiry
   - **Batch No** — batch number from the box
3. Click **Save**

### How to Edit an Existing Medicine

Click any row in the left table. The form on the right fills with that medicine's details. Make changes and click **Save**.

### How to Delete a Medicine

Click the medicine row → click **Delete**. A confirmation dialog appears. Deleting removes it from inventory (won't appear in billing search).

> Safe to delete only if the medicine has no pending stock. The system warns if stock > 0.

### Search & Filter

- Type in the **Search** box to filter by name, generic name, or company in real time
- Use the **Company** dropdown to show only one company's products
- Use **Distributor** dropdown to filter by where you buy from
- Click **Clear All** button to reset filters (shows everything)

### Export & Import

- **Export Excel** — Downloads the current filtered list as a .xlsx file (useful for stock audits)
- **Import CSV** — Bulk-import medicines from a spreadsheet (useful when setting up for first time)
  - CSV must have columns: Name, Generic, Company, Category, Purchase Price, Sale Price, MRP, Stock Qty, Min Stock, Expiry, Batch

### Print Stock List

Click **Print** to get a formatted printout of the current medicine list.

---

## 5. Purchase Management

When you receive stock from a distributor, record it here. Click **Purchase** in the sidebar.

### Screen Layout

```
┌───────────────────┬──────────────────────────────────────────────┐
│  MEDICINE SEARCH  │           PURCHASE INVOICE                   │
│                   │                                              │
│ [Search box]      │  Distributor: [Select ▼]  Date: [📅]        │
│                   │  Invoice Ref#: [________]  Payment: [CASH ▼] │
│ Medicine results  │  ─────────────────────────────────────────── │
│                   │  [📷 Scan Bill Photo]                        │
│                   │  ─────────────────────────────────────────── │
│                   │  Barcode: [____________] (scan here)         │
│ [+ Register new   │  ─────────────────────────────────────────── │
│   medicine]       │  Description: [__]  Pack: [__]  Company: [__]│
│                   │  Batch: [__]  MFG: [Oct-22]  Exp: [Oct-27]  │
│                   │  Qty: [__]  Trade Price: [__]  Bonus: [__]   │
│                   │  [Add Item]                                  │
│                   │  ─────────────────────────────────────────── │
│                   │  ITEMS TABLE                                 │
│                   │  Desc | Batch | Expiry | TP | Qty | Bonus | ₹│
│                   │  ─────────────────────────────────────────── │
│                   │  Subtotal: ₹___  Discount%: [_]  Tax%: [_]  │
│                   │  TOTAL: ₹___                                 │
│                   │  [Save Purchase]  [Clear]  [Purchase History] │
└───────────────────┴──────────────────────────────────────────────┘
```

### How to Record a Purchase (Manual Entry)

1. Select the **Distributor** from the dropdown (add supplier first if not listed)
2. Set the **Date** (defaults to today)
3. Enter the **Invoice Ref #** — the invoice number printed on the distributor's bill
4. Select **Payment** method (CASH, CREDIT, CHEQUE, UPI)
5. For each medicine on the distributor's bill:
   - Search by name on the left, OR scan its barcode
   - Fill in: Description, Pack size, Company, Batch #, MFG Date, Expiry Date, Qty, Trade Price, Bonus
   - Click **Add Item**
   - Item appears in the table below
6. Add all medicines
7. Enter **Discount %** if the distributor gave a scheme discount
8. Click **Save Purchase**

The system will:
- Add the stock qty to each medicine in inventory
- Record the purchase amount as a debit in cash flow
- Save all item details (batch, expiry, price) for reports

### How to Record a Purchase Using Bill Scan (OCR)

1. Take a clear photo of the distributor's invoice
2. Click **📷 Scan Bill Photo** button
3. Select the image file from your computer
4. Click **Run OCR** — the system reads the bill and extracts items
5. Review extracted items in the table (check medicine name, batch, expiry, price, qty)
6. Correct any errors (OCR may misread some values)
7. Click **Import** — all items move to the purchase form
8. Verify the total and click **Save Purchase**

> OCR works best with clear, well-lit, flat photos of printed bills. Handwritten bills may need more corrections.

### View Past Purchases

Click **Purchase History** to see all past purchase invoices with date, supplier, and total.

---

## 6. Smart Orders — Auto Reorder

The system automatically finds medicines running low and generates purchase orders. Click **Smart Orders** in the sidebar.

### Tab 1: Analyse & Generate

When you open this screen, the system scans all medicines and identifies those with stock ≤ minimum stock level.

**LEFT PANEL — Supplier Conflicts (yellow box)**

These are medicines that have multiple distributors. The system cannot automatically choose — you must select which supplier to order from:
- A dropdown appears next to each medicine
- Select the preferred distributor for this order

**RIGHT PANEL — Auto-Resolved (blue box)**

These are medicines where the system already knows which supplier to use (only one supplier, or you previously marked one as preferred):
- Shows medicine name, recommended order quantity, and supplier
- You can adjust quantities if needed

Click **Generate Purchase Orders** when done.

### Tab 2: Draft Orders

Shows all generated orders grouped by supplier. For each draft order:
- **Edit** — change quantities before sending
- **Delete** — remove if not needed
- **Send to Supplier** — mark as sent (and optionally email/WhatsApp the PO)
- When goods arrive, use the Purchase screen to record receipt

---

## 7. Sale Returns

When a customer returns medicines. Click **Sale Return** (via Bill Lookup or sidebar).

### How to Process a Return

1. In the **Lookup** field, enter the original Invoice #, Customer Name, or Phone
2. Click **Fetch** — original bill details load on the right
3. Select which items the customer is returning and enter the return quantity
4. Select the **Reason** (Damaged, Expired, Wrong Item, Customer Request, etc.)
5. Choose the **Refund Method** (CASH or CREDIT NOTE)
6. Click **Process Return**

The system will:
- Add back stock for returned medicines
- Record a cash refund in cash flow (if cash refund)
- Reduce the customer's Udhar balance (if credit customer)
- Generate a return receipt

### Return History

The left panel shows all past returns with date, original invoice, customer, amount, and refund method.

---

## 8. Udhar (Credit / Khata)

Tracks customers who buy on credit. Click **Udhar** in the sidebar.

### Main Screen

The screen shows a table of all credit customers with:

| Column | Meaning |
|---|---|
| Customer Name | Name as saved in system |
| Phone | Contact number |
| Total Given | Total credit sales to this customer (lifetime) |
| Paid | Amount collected so far |
| Balance Outstanding | What they still owe |
| Last Transaction | Date of last sale or payment |
| Aging | How many days since last payment |

**Summary Cards at top:**
- Total Outstanding (₹) — entire ledger balance
- Customers with Dues — count of people who owe money
- Highest Single Debt — biggest individual balance
- Cleared Customers — those who have paid fully

### Collect a Payment

1. Find the customer in the table
2. Click **Collect** button in their row
3. Enter the **amount paid** and **payment method** (Cash / Cheque / UPI)
4. Click Save — balance reduces, history recorded

### View Customer History

Click **View History** in a customer's row to see all transactions (sales and payments) in chronological order.

### Send WhatsApp Reminders

Click **Send Reminders** (top of screen). The system:
- Identifies customers with overdue balances
- Sends a WhatsApp message to their registered phone number
- Message includes outstanding amount and last payment date

> Requires WhatsApp integration to be configured in Settings.

### Void (Write Off)

Click **Void** on a customer's row to mark an unpayable debt as written off. Use only when the debt is genuinely unrecoverable (the amount is removed from Outstanding total).

---

## 9. Supplier Management

Manage your distributors/companies that you buy from. Click **Suppliers** in the sidebar.

### Add a New Supplier

1. Click **New** button
2. Fill in the form:
   - **Name** (required) — distributor name e.g. "Sunrise Pharma Distributors"
   - **Contact Person** — salesman/rep name
   - **Registered Company Name** — official company name for bills
   - **Email, Phone, City, Address** — contact details
   - **GST Number** — for tax compliance
   - **Credit Days** — how many days after purchase you pay (e.g. 30)
   - **Terms & Conditions** — notes about return policy, scheme, etc.
3. Click **Save**

The **Code** is auto-generated (e.g. SUP-001).

### Balance Column

The **Balance (₹)** in the list shows how much you currently owe that supplier (unpaid credit purchases).

---

## 10. Supplier Returns

When you return medicines to a distributor (expired, damaged, excess). Click **Supplier Return** in sidebar.

### How to Create a Return

1. Select the **Supplier** from dropdown
2. Set the **Return Date** and enter the **Purchase Invoice Reference** (which invoice you're returning against)
3. Select the **Refund Method** (CASH, CREDIT NOTE, CHEQUE)
4. Search and add medicines to return, with quantity and reason
5. The total and refund amount calculate automatically
6. Click **Save Return**

The system will:
- Reduce the medicine stock (returned goods leave your inventory)
- Adjust your outstanding balance with that supplier
- Record the transaction in cash flow

---

## 11. Company Master

Add pharmaceutical manufacturers (used in medicine and purchase records). Click **Companies** in sidebar.

### Add a Company

1. Click **New** → Enter company name (e.g. "Sun Pharma", "Cipla")
2. Add a description or notes (optional)
3. Click **Save**

The **Product Count** column shows how many medicines in your inventory belong to that company.

> You must add a company here before you can assign it to a medicine in Inventory.

---

## 12. Hospital Supply Module

For bulk sales to hospitals, clinics, or nursing homes. Three screens under the "Hospital Supply" menu section.

### 12a. Hospital Customers

Add institutions that buy in bulk.

1. Click **Hospital Customers**
2. Click **Add/Edit Customer**
3. Fill in: Name, Contact Person, Address, City, Phone, NTN (tax number), Credit Limit
4. Save

Each customer has a running **Balance (₹)** showing unpaid invoice total.

### 12b. Create Invoice (Hospital Billing)

Similar to POS Billing but for bulk/institutional orders.

1. Select **Hospital Customer** from dropdown
2. Enter date, reference number, hospital PO number
3. Select patient type (Ward / General / IPD)
4. Add medicines (search by name or scan barcode)
5. For each item: fill description, batch, expiry, quantity, rate, discount
6. Review totals (subtotal, discount, tax, grand total)
7. Click **Save Invoice [F10]** or **Print Preview** first

### 12c. Invoices & Payments

**Tab 1 — Invoices:**
- See all hospital invoices with their status (Pending, Partial, Paid)
- Filter by customer or status
- Actions per invoice: Edit, Print, Void, Record Payment

**Tab 2 — Payments:**
- See all payments received from hospitals
- Filter by customer
- Shows date, invoice #, amount, method, reference

**Recording a Payment:**
1. Find the invoice in Tab 1
2. Click **Record Payment**
3. Enter amount received, date, method (Cheque, NEFT, Cash)
4. Click Save — invoice status updates (Partial or Paid)

---

## 13. Reports

Generate reports for analysis. Click **Reports** in the sidebar.

### How to Run a Report

1. Select **Report Type** from the dropdown:

| Report | What it shows |
|---|---|
| Daily Sales Summary | All bills for a specific day |
| Monthly Sales Trend | Month-by-month sales totals |
| Product-wise Sales | Which medicines sold most |
| Customer-wise Sales | Top customers by purchase value |
| Stock Status | Current stock qty for all medicines |
| Expiry Forecast | Medicines expiring soon |
| Top Selling Medicines | Best sellers ranked by qty or revenue |
| Low Stock Alert | Medicines below min stock level |
| Supplier Performance | Purchases by distributor |
| Payment Reconciliation | Cash vs. credit vs. UPI breakdown |

2. Set the **Date Range** (From and To dates)
3. Click **Run Report**
4. Table populates with results
5. Click **Print** to print the report, or **Export Excel** to download as .xlsx

---

## 14. Cash Flow Ledger

Complete financial record of every money movement. Click **Cash Flow** in the sidebar.

### Main Ledger Table Columns

| Column | Meaning |
|---|---|
| Date / Time | When the transaction happened |
| Type | SALE, PURCHASE, RETURN, PAYMENT, EXPENSE, etc. |
| Reference | Bill #, Invoice #, or other identifier |
| Description | Short note about the transaction |
| Credit (₹) | Money coming IN (green) |
| Debit (₹) | Money going OUT (red) |
| Running Balance | Balance after each entry |

### Filters

Set **From** and **To** dates and click **Filter** to see a specific period.

### Summary Strip

Below the table:
- **Total Credit** — all income in the period
- **Total Debit** — all expenses in the period
- **Closing Balance** — net position

### Manual Entry

To record an expense, salary, or other payment not from billing/purchase:

1. Click the manual entry form (usually a collapsible section)
2. Select **Entry Type** (Expense, Other Income, etc.)
3. Enter Description, Reference, and the Credit or Debit amount
4. Click **Save**

### Export

Click **Export Excel** to download the ledger for the selected period.

---

## 15. Purchase Analytics

Deep analysis of your buying patterns. Click **Purchase Analytics** in the sidebar.

### Stat Cards (top row)

| Card | Meaning |
|---|---|
| Total Invoices | Number of purchase invoices in filtered period |
| Total Purchase (₹) | Total amount spent |
| This Month Total (₹) | Current month spending |
| Top Distributor | Which supplier you buy from most |
| Expiring ≤30 Days | Medicines in stock expiring very soon |

### Search & Filters

- **Universal Search** — type anything: medicine name, distributor, company, batch, invoice #, or date
- **Date Range** — set From and To dates
- **Distributor Filter** — show only one supplier's purchases
- **Company Filter** — show only one manufacturer's items

### Tables

- **Invoice-wise Summary** — each purchase invoice with date, supplier, total
- **Medicine-wise Consumption** — how much of each medicine you've bought
- **Distributor Totals** — spending per distributor in the period
- **Expiry Tracking** — items by expiry date (highlight near-expiry)

---

## 16. Counter Closing (Shift End)

Reconcile your cash drawer at the end of each shift. Click **Counter Closing** in the sidebar.

### Daily Workflow

**At the Start of Shift:**

1. Open **Counter Closing**
2. Select your **Counter number** (e.g. Counter 1)
3. Select your **Shift** (Morning or Night)
4. Click **Open Counter** — the counter turns green (OPEN)
5. All sales made now are tracked under this counter + shift

**At the End of Shift:**

1. Open **Counter Closing** again
2. Your counter should show as OPEN with today's figures:
   - Bills Count (number of bills made)
   - Total Sale Value (₹)
   - Discount Total (₹)
   - Expected Cash in Drawer (₹)
3. Physically count all notes/coins in your cash drawer
4. Enter the **Actual Cash** amount in the field
5. System calculates **Variance** = Actual − Expected
   - 🟢 GREEN — cash matches (within ±₹10)
   - 🟡 YELLOW — small difference (±₹50)
   - 🔴 RED — large difference (needs investigation)
6. If all good, click **Close Counter**
7. Counter locks — no more billing on this shift

> If there is a large variance, recount the cash. If still different, check if any bill was voided or a manual expense was taken from the drawer.

### Multiple Counters

Large stores can have Counter 1, Counter 2, etc. Each counter is tracked independently. Each salesman is assigned to their counter.

---

## 17. Salesman Management

Create and manage counter staff. Click **Salesmen** in sidebar.

### Add a New Salesman

1. Click **New**
2. Fill in:
   - **User ID** — auto-generated (e.g. SM-001, SM-002)
   - **Full Name** — the person's name
   - **Counter Number** — which counter they work at
   - **New Password** and **Confirm Password** — they will use this to login
   - **Account Active** — keep checked (uncheck to disable without deleting)
3. Click **Save Salesman**

### Edit or Disable

Click a salesman's row → edit their details on the right → click Save.

To **disable** a salesman (e.g. they left): uncheck **Active** and Save. They cannot login but records remain.

To **change password**: click their row, enter new password in the password fields, click Save.

---

## 18. Bill Lookup & Bill Edit

### Bill Lookup

Click **Bill Lookup** in sidebar to search any past bill.

**Search by:**
- **Invoice Number** — type the exact invoice number (e.g. INV-2026-06-00042)
- **Phone Number** — find all bills for a customer's phone
- **Customer Name** — search by name

Results appear in the left table. Click any bill to see its full details on the right (all items, quantities, prices, payment).

**Actions on a bill:**
- **Print** — reprint the receipt
- **Edit** — modify the bill (opens Bill Edit screen)
- **Void** — cancel the bill (stock is restored, payment reversed)
- **Refund** — shortcut to create a sale return for this bill

### Bill Edit

When you open a past bill for editing:
- Search and add new medicines to the bill
- Adjust quantities with the Qty field
- Remove items with Delete key or Remove button
- Click **Save** to update the bill

> Editing a bill updates stock accordingly (adds back items removed, deducts newly added items).

---

## 19. Bill Scanning (OCR)

Automatically read distributor invoices from a photo. Accessed via the **📷 Scan Bill Photo** button in the Purchase screen.

### How It Works

1. Take a clear photo of the distributor's paper invoice
2. Click **📷 Scan Bill Photo** in the Purchase screen
3. Click **Choose File** → select the photo from your computer
4. The image preview appears on the left
5. Click **Run OCR** — system reads the bill (takes a few seconds)
6. Extracted items appear in the table on the right:
   - Medicine name
   - Company
   - Batch number
   - Expiry date
   - Trade price
   - Quantity
   - Bonus qty
7. Review each row — correct any OCR errors by clicking the cell
8. Tick the checkboxes for items you want to import (or use **Select All**)
9. Click **Import** — items move to the purchase form

> **Best photo tips:** Use natural light, hold the camera straight above the bill, make sure text is sharp. Avoid shadows across the bill.

---

## 20. Settings & Configuration

Click **Settings** in the sidebar. Only available to ADMIN.

### Store Information

| Field | Example |
|---|---|
| Store Name | Darshan Medical Store |
| Address | 12 Main Road, City |
| Phone | 9876543210 |
| Email | darshan@email.com |
| GSTIN | 24XXXXX1234X1ZX |
| Currency Symbol | ₹ |
| Branch Code | BR001 |
| Receipt Footer Text | "Thank you for shopping with us!" |
| Cold Archive Path | D:\Archives\MedStore |

Click **Save** after changes.

### Database Connection

If you move your MySQL server or change the password, update here:
- Host, Port, Database Name, Username, Password
- Click **Test Connection** to verify before saving

### Thermal Printer

- Select your **Printer Name** from the dropdown (all Windows printers listed)
- Set receipt width in mm (usually 80mm or 48mm)
- Click **Test Print** to print a sample receipt

### Backup & Archive

Choose where to send automatic backups:
- **USB Drive** — backs up to plugged-in USB
- **Google Drive** — syncs to your Google Drive
- **OneDrive** — syncs to your OneDrive

Click **Backup Now** to run an immediate backup.

Archive policy:
- **Hot Storage** — last 12 months in the main MySQL database (fast)
- **Warm Storage** — 1–2 year old records (slightly slower)
- **Cold Storage** — 3–5 years old, compressed files on disk

### Regional & Compliance

| Setting | Purpose |
|---|---|
| Default Tax Rate | Applied to new medicines if not specified |
| Udhar Reminder Schedule | How often to send WhatsApp reminders |
| Expiry Alert Threshold | Days before expiry to show warning (default 60) |
| Low Stock Threshold | Below this qty, show low-stock alert |

---

## 21. Keyboard Shortcuts

| Key | Action |
|---|---|
| **F1** | Open POS Billing screen |
| **F2** | Open Inventory screen |
| **F3** | Open Reports screen |
| **F5** | Refresh current screen |
| **F8** | Repeat last item in billing cart |
| **F9** | Edit selected bill (in Bill Lookup) |
| **F10** | Save & Print bill |
| **Esc** | Clear cart / Cancel current operation |
| **Enter** | In barcode field: add to cart; In forms: submit |
| **Tab** | Move to next field |
| **Shift+Tab** | Move to previous field |
| **Delete** | Remove selected row in cart or inventory |

---

## 22. Roles & Permissions

### ADMIN (Owner / Manager)

Has full access to every screen and function:
- All billing operations
- All inventory operations
- Purchase recording
- Supplier and company management
- Salesman account creation
- All reports and analytics
- Cash flow and financial data
- Settings and configuration
- Counter opening and closing
- Hospital supply module

### SALESMAN (Counter Staff)

Restricted to only:
- POS Billing (create bills)
- Inventory (view stock, no add/delete)
- Dashboard (limited KPIs: today's sales, bills, low stock, counter status)
- Counter Closing (their own counter only)

Salesmen **cannot** access: Reports, Cash Flow, Purchase, Udhar, Suppliers, Companies, Settings, or other Salesmen's data.

---

## 23. Backup & Data Safety

### What is Backed Up

Everything in the MySQL database:
- All bills and bill items
- All inventory and stock levels
- All purchases
- Cash flow ledger
- Customer and supplier records
- Salesman accounts and settings

### Recommended Backup Practice

1. **Daily** — let automatic backup to USB run every evening
2. **Weekly** — verify Google Drive/OneDrive backup has current date
3. **Monthly** — download a copy to a pen drive stored off-site

### How to Restore (if needed)

In case of computer failure:
1. Install MedStore Pro on a new computer
2. Restore the MySQL database from the backup file (contact your IT person or the software provider)
3. Copy `config/app.properties` from backup to new installation

---

## 24. Troubleshooting

### App Does Not Open

- Check that MySQL service is running (search "Services" in Windows, find "MySQL80", click Start)
- Ensure the database password in `config/app.properties` matches your MySQL installation

### "Wrong Password" on Login

- Passwords are case-sensitive. Make sure Caps Lock is off.
- If completely forgotten: Ask the admin to reset via the Salesmen screen (for salesman), or contact technical support (for ADMIN reset requiring database access)

### Bill Does Not Print

- Check that the thermal printer is turned on and connected
- Verify the correct printer is selected in Settings → Thermal Printer
- Try **Test Print** in Settings to verify communication
- Check if paper is loaded correctly in the printer

### Stock Not Deducting After Sale

- Check if the billing completed (invoice number was generated)
- If no invoice number appeared, the sale was not saved — try again

### Red "Low Stock" or "Expiry" Notifications

- These are informational alerts. Click the notification bell (🔔) to see the list
- Go to Inventory to update stock or remove expired medicines
- The alerts disappear once stock is above minimum or medicines are removed

### Redis Warning on Startup

The warning "Redis unavailable — using DB fallback" is **not an error**. Invoice numbers still generate correctly from the database. Redis is optional.

### Cash Variance on Counter Closing

1. Recount the physical cash carefully
2. Check if any bill was voided after the sale (which credits back cash)
3. Check if any expense was taken from the drawer (add a manual cash flow entry)
4. Document the variance with a note in the closing remarks

### Cannot Connect to Database (Client PC)

- Verify the Server PC is running and on the same network
- Check that the IP address in Settings → Database matches the Server PC's IP
- Click **Test Connection** to confirm

---

## Quick Reference Card

```
DAILY WORKFLOW SUMMARY
─────────────────────────────────────────────
MORNING:
  1. Open Counter (Counter Closing → Open)
  2. Start billing customers (F1)

DURING DAY:
  3. Record purchases when goods arrive
  4. Collect Udhar payments as customers visit
  5. Process returns if any

EVENING:
  6. Count cash in drawer
  7. Close Counter (enter actual cash)
  8. Admin: Check Dashboard KPIs
  9. Admin: Check notifications for low stock / expiry
 10. Run Daily Sales Report if needed

WEEKLY:
  - Review Udhar list, send reminders
  - Run Smart Orders for replenishment
  - Export Cash Flow to Excel

MONTHLY:
  - Monthly Sales Report
  - Purchase Analytics review
  - Verify backup is running
─────────────────────────────────────────────
```

---

*MedStore Pro v1.0.0 — For support, contact your system administrator.*
