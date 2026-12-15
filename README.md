# Repair Shop — bike and car service desk

A Java 17 / MySQL CLI for a bike and car workshop. The admin main menu has nine
options, including direct access to bills, vehicle history, low-stock alerts,
and revenue. Mechanics see the service job workspace.

## Run on Windows

Install a JDK (17+) and MySQL Server (8+). Start MySQL and create the database as
an administrator:

```sql
CREATE DATABASE IF NOT EXISTS repair_shop CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
```

Use an existing MySQL account, or create a dedicated one (replace the password):

```sql
CREATE USER IF NOT EXISTS 'repair_app'@'localhost' IDENTIFIED BY 'YOUR_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, REFERENCES ON repair_shop.* TO 'repair_app'@'localhost';
```

From PowerShell, run `.\run-local.cmd` from the project directory and enter your
MySQL credentials. The password prompt is hidden. To run non-interactively, set
`REPAIR_DB_USER` and `REPAIR_DB_PASSWORD`. Use `REPAIR_DB_URL` to override the
JDBC URL (default database: `repair_shop` on localhost).

The app creates missing tables and adds columns to older databases. If upgrading,
back up the database first and make sure the MySQL account has the `ALTER` privilege.
Existing jobs, stock, statuses and usage stay in place. Old dates and charges are
shown as not recorded, not guessed from current prices. Set prices on older parts
before recording new usage. Use one app instance per database.

The first launch prompts you to create a shop admin login (password length: 12–128
characters). This is separate from the MySQL login. Use a terminal for hidden
password entry. Admins create staff logins in **Mechanics and accounts**. Mechanic
logins can view and update job checklists, use parts, and move jobs through pickup;
they cannot edit prices, manage stock or accounts, or run workshop reports. The
mechanic roster is for job assignments and is separate from login accounts.
If you run the shop alone, just use the admin account; you don't need a mechanic
login. These roles apply to the CLI; restrict direct MySQL access to trusted users.

Manual build and launch (use `:` instead of `;` on Linux/macOS):

```powershell
javac -encoding UTF-8 --release 17 -d out *.java
java -cp "out;lib/*" Main
```

## Which option do I pick?

| Feature | Where to use it |
| --- | --- |
| 1. Billing | Enter the **unit price** when adding a part and the **labour charge** when booking a job. **Add a part used** copies the current price to the usage record. The bill totals each quantity × its saved price, plus labour. **Show itemized bill** displays it; admins can also save a text copy. |
| 2. Booking and pickup dates | **Book a service job** saves today's date. Finish the checklist, mark the job ready, then choose **Mark picked up** to save the pickup date and display the final bill. |
| 3. Record corrections | Open a job to **Edit customer or vehicle details**. In **Spare parts**, edit the part name, current price, or stock minimum. |
| 4. Vehicle history | Enter the registration separately when booking. **Vehicle job history** finds all jobs with that registration, ignoring spaces, hyphens, and letter case. |
| 5. Mechanic assignment | Add a mechanic to the roster in **Mechanics and accounts**, then assign them from an open job. **Mechanic workload** groups job counts by status. |
| 6. Low stock | Set the minimum per part. A usage entry below that minimum prints an alert. **Low-stock alerts** lists all such parts. |
| 7. Role-based login | An admin manages stock, prices, and logins; mechanics work through **Service jobs**. |
| 8. Daily activity and pending days | **Daily activity and pending jobs** has both reports. |
| 9. Monthly billed revenue | **Monthly billed revenue** totals complete bills by pickup month. It excludes jobs without pickup dates or complete charges and does not track payments. |

Each job's checklist starts at **1**. Use those on-screen numbers to toggle items,
regardless of when the job was created. Bills on active jobs are provisional.
Labour stops being editable on pickup or cancellation, and catalog price and name
changes don't affect usage lines recorded with snapshots.

The app doesn't load any sample records. It keeps existing MySQL records.

**Delete a job** is only available for jobs that haven't been picked up and have
no parts used. Use **Cancel this job** to stop an unfinished repair and keep its
history. Cancellation doesn't return parts to stock. **Delete a part** is only
allowed if the part has never been used on a job.

To import or save stock CSVs, go to **Workshop summary, CSV and tools → Stock files (CSV)**.
The stock CSV header is `id,name,quantity,unit_price,minimum_stock`. The older
`id,name,quantity` format still imports, with no price and a minimum of zero.
Imports add new IDs only and are all-or-nothing. Exports ask before replacing a file. Treat exported text as data
when opening it in spreadsheet software.

**Workshop summary, CSV and tools → More tools** has the urgent-job list, vehicle service summaries,
stock statistics, batch restocking, and automatic inventory backups. Batch
restocking reads `PART_ID QUANTITY` pairs and saves each pair as it is read.
Automatic backups are off by default and save inventory snapshots in `reports/`
while the app is running.

## Code walkthrough and checks

| File | Role |
| --- | --- |
| `Main.java` | Menus, job-card display, inventory and reports |
| `Terminal.java` | Bordered menus and aligned output tables |
| `Shop.java` | Part/job models and validation |
| `Database.java` | Prepared SQL, persistence and stock transactions |
| `Csv.java` | CSV reading and writing |
| `Extras.java` | Optional reports and inventory tools |
| `Billing.java` | Itemized bills and exact decimal totals |
| `WorkshopReports.java` | Daily activity, pending days, revenue and workload |
| `Accounts.java` | Shop roles and salted password hashing |

```powershell
javac --release 17 -d out *.java
java -cp out CliTests
```

See [Unit VI notes](docs/UNIT_VI.md) for the data model and integration checks.
Bills are local workshop records; the app does not track taxes or payments.
