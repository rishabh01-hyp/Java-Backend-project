# Repair Shop — bike and car service desk

A Java 17 / MySQL CLI for a bike and car workshop. The main menu has three areas:
**Service jobs**, **Spare parts**, and **Workshop reports and files**.

## Run on Windows

Install a JDK (17+) and MySQL Server (8+). Start MySQL and create the database as
an administrator:

```sql
CREATE DATABASE IF NOT EXISTS repair_shop CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
```

Use an existing MySQL account, or create a dedicated one (replace the password):

```sql
CREATE USER IF NOT EXISTS 'repair_app'@'localhost' IDENTIFIED BY 'YOUR_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, REFERENCES ON repair_shop.* TO 'repair_app'@'localhost';
```

From PowerShell, run `.\run-local.cmd` from the project directory and enter your
MySQL credentials. The password prompt is hidden. To run non-interactively, set
`REPAIR_DB_USER` and `REPAIR_DB_PASSWORD`. Use `REPAIR_DB_URL` to override the
JDBC URL (default database: `repair_shop` on localhost).

The app creates missing tables. Existing jobs, status, stock and usage stay in
place. Older jobs retain their reported issue; if the job is still open, use
**Add problem** to give it a checklist. Use one app instance per database.

Manual build and launch (use `:` instead of `;` on Linux/macOS):

```powershell
javac -encoding UTF-8 --release 17 -d out *.java
java -cp "out;lib/*" Main
```

## Which option do I pick?

| I want to… | Pick |
| --- | --- |
| Book a bike or car service | **Service jobs → Book a service job**. Enter the vehicle details and list each service item separately, such as an oil change or brake inspection. |
| Open a job card | **Service jobs → Find and open a job**. Press Enter to see all jobs, then type the job ID. |
| Record a part I used | Open the job, then pick **Add a part used**. Stock updates right away. |
| Move a job along | Open the job and pick **Start service**, **Mark ready for pickup**, or **Mark picked up**, whichever is shown. Finish all service items before marking the vehicle ready. |
| Add or check stock | **Spare parts**. Choose **Add a new part**, **Add stock to an existing part**, or **See all parts**. |
| Check low stock or use a CSV | **Workshop reports and files**. |

The app doesn't load any sample records. It keeps existing MySQL records.

**Delete a job** is only available for jobs that haven't been picked up and have
no parts used. Use **Cancel this job** to stop an unfinished repair and keep its
history. Cancellation doesn't return parts to stock. **Delete a part** is only
allowed if the part has never been used on a job.

To import or save stock CSVs, go to **Workshop reports and files → Stock files (CSV)**.
The stock CSV header is `id,name,quantity`. Imports add new IDs only and are
all-or-nothing. Exports ask before replacing a file. Treat exported text as data
when opening it in spreadsheet software.

**Workshop reports and files → More tools** has the urgent-job list, vehicle service summaries,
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

```powershell
javac --release 17 -d out *.java
java -cp out CliTests
```

See [Unit VI notes](docs/UNIT_VI.md) for the data model and integration checks.
This is a local repair-workflow app, not a point-of-sale or invoicing system.
