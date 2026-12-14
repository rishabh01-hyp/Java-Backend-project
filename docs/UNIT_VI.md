# Unit VI — repair shop project and viva guide

## Data model

- `repair_jobs`: job ID, vehicle/device, first reported issue.
- `job_contacts`: optional name and phone for a job card.
- `job_tasks`: multiple numbered checklist items per job, each done or open.
- `job_progress`: current status; no row means Received.
- `spare_parts`: part ID, name and stock count.
- `part_usage`: each time stock was consumed on a job. Reports aggregate quantities.

Deleting an eligible job removes its checklist, contact and status. Usage keeps
foreign-key references to both jobs and inventory, preventing deletion of
records that are needed for history. Cancellation changes status only.

## Walkthrough

1. `Main` reads input and dispatches to a menu action.
2. `Shop.java` validates IDs and models. `Database` uses prepared statements
   to query or update MySQL and maps results back to objects.
3. Recording a part locks the stock row (`FOR UPDATE`), checks availability,
   deducts stock and inserts the usage record in one transaction. On a failure,
   rollback prevents a partial update. Job creation and CSV import also group
   related writes in transactions.
4. A job card combines the job, contact, status, checklist and named parts used.
   The CLI no longer uses a background worker; every action reports its result
   before the next prompt. The app is intended for a single operator/instance.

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

Run `javac --release 17 -d out *.java` and `java -cp out CliTests` for the
no-database checks.
