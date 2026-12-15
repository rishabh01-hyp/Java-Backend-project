# Unit VI — repair shop project and viva guide

## Data model

- `repair_jobs`: vehicle details and normalized registration, issue, booking and pickup dates, labour charge and assigned mechanic.
- `job_contacts`: optional name and phone for a job card.
- `job_tasks`: multiple checklist items per job. The CLI displays job-local numbering starting at 1 and uses the actual task ID for updates.
- `job_progress`: current status; no row means Received.
- `spare_parts`: part ID, name, stock count, unit price and minimum stock level.
- `part_usage`: consumption entries, each with a snapshot of the part name and unit price.
- `mechanics`: roster of mechanics for assignment and workload reports.
- `shop_accounts`: CLI username, role, and a salted PBKDF2 password hash.

Deleting an eligible job removes its checklist, contact and status. Usage keeps
foreign-key references to both jobs and inventory, preventing deletion of
records that are needed for history. Cancellation changes status only.

## Walkthrough

1. `Main` reads input and dispatches to a menu action.
2. `Shop.java` validates IDs and models. `Database` uses prepared statements
   to query or update MySQL and maps results back to objects.
3. Recording a part locks the stock row (`FOR UPDATE`), checks availability,
   deducts stock and inserts the usage record with the current name and price in one transaction. On a failure,
   rollback prevents a partial update. Job creation and CSV import also group
   related writes in transactions.
4. A job card combines the job, contact, status, checklist and named parts used.
   `Billing` computes exact totals from the recorded usage prices and labour.
   Pickup records the status and date together. `WorkshopReports` groups billed
   revenue by pickup month, excluding cancelled and incomplete records. The app
   is intended for a single instance; automatic inventory backup is optional.

## Demonstration checks

Use a separate test database:

1. Create a bike job with air filter and engine oil checklist items. Open the
   card and find the job by vehicle or customer.
2. Start the repair. Try to mark Ready before finishing the checklist; it must
   fail. Toggle both items done, then mark Ready successfully.
3. While in repair, record two different parts. Try to consume more than is
   available. Stock and the job card must remain unchanged after the failure.
4. Verify that a Ready job rejects new usage, then mark it Delivered. Restart
   and make sure contact details, checklist, quantities and status persist.
5. Delete an unused job with a checklist. Try deleting a job with usage and
   its referenced part; both must fail. Cancel an unfinished job with usage
   and check that the stock and history are unchanged.
6. Export inventory and usage. Import new parts from a CSV, then import the same
   file again; the second import must not add any records.
7. With labour of 20.00, use two units at 10.25 each, edit the part price to 11.00,
   then use one more unit. Verify a total of 51.50, two usage lines, and the same
   total after changing the catalogue again. Verify that an alert appears when
   consumption drops stock strictly below the configured minimum.
8. Pick up the job and check the daily bookings/pickups and monthly billed
   revenue. Find the job by a variant of its registration and verify that the
   assigned mechanic's workload includes it. Run a mechanic login and verify
   that stock, price, roster and account management options are absent.

Run `javac --release 17 -d out *.java` and `java -cp out CliTests` for the
no-database checks.
