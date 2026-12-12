# Unit VI — project plan and viva guide

## Problem and scope
A small repair workshop needs reliable stock counts and a clear repair queue.
The operator checks in devices, records consumed parts, receives supplies and
hands completed repairs back. A browser interface replaces memorized menu choices.

Implemented use cases: create job; advance job; add/search parts; restock;
consume parts against an open job; reject insufficient stock; inspect low stock;
export inventory/usage; prevent deletion of referenced parts.

Future iterations: customer/contact records and consent, technician assignment,
prices and tax invoices, dated audit events, cancellation/returns, backups,
authentication/authorization, pagination and multi-instance transaction locking.
Do not treat this prototype as an invoicing or customer-data system.

## Structure and data flow
- `Shop.java`: entities, shared validation, custom exception, CLI queue worker.
- `Database.java`: synchronized JDBC repository, SQL transactions and workflow.
- `WebServer.java`: loopback HTTP server, bounded request bodies, request parsing,
  JSON serialization, controlled static assets, safe error responses.
- `web/index.html`, `web/style.css`, `web/app.js`: accessible forms, responsive
  views, search, reports and downloads; dynamic values are HTML-escaped.
- `Main.java`, `Csv.java`: original CLI and file import/export.

Browser form → URL-encoded POST → server validation → repository → prepared SQL
→ commit/rollback → response → refreshed snapshot → rendered registers.
ArrayLists hold snapshots; Maps hold form fields; Streams map snapshot values
and format report payloads. MySQL, rather than browser storage, is authoritative.
Usage aggregation happens in SQL; low-stock filtering/sorting happens in the
browser. The CLI demonstrates the producer/consumer worker separately.

## Data model
- spare_parts: id PK, name, nonnegative quantity.
- repair_jobs: id PK, device, issue.
- part_usage: usage_id PK, job_id FK, part_id FK, positive quantity.
- job_progress: job_id PK/FK, status. Missing row means RECEIVED for legacy jobs.
One job has many usages; one part has many usages; a job has at most one progress
record. Foreign keys preserve history. Quantities are integer units, not money.

Stock allocation locks its part row (`FOR UPDATE`), checks availability, deducts
stock and inserts usage in one transaction. Failures roll back. Synchronized
repository access serializes this application's concurrent HTTP requests over
one connection. Eight request threads serve the browser. This is not a connection
pool or a multi-server design. A deployment with multiple application instances
needs transactional job-state locking/version checks and a pooled repository.

## Validation and refinement
IDs permit only 1–64 letters/digits/_/-. Names are required and length-limited.
Quantities are whole integers with overflow checks on restock. Browser validation
improves feedback; server/model validation remains authoritative. Database errors
are logged on the server, not exposed as raw SQL in the browser. No arbitrary
file paths are served. CSV export quotes fields and neutralizes spreadsheet
formula prefixes. Confirmations protect deletion and lifecycle advancement.

## Repeatable test evidence
Run:
```
javac --release 17 -d out Main.java Shop.java Database.java Csv.java WebServer.java WebTests.java
java -cp out WebTests
```
`WebTests` covers JSON escaping, Unicode, form decoding, invalid IDs, required
fields, quantity boundaries and name length. These tests do not require MySQL.

Manual integration checklist (requires a separate test database):
1. Add P-DEMO / Battery / 5; create J-DEMO / Phone / No power.
2. Start repair; consume 2 units. Stock becomes 3; usage report shows 2.
3. Consume 4 units: rejected; stock and history remain unchanged.
4. In two tabs attempt to consume the final 3 units: only one succeeds.
5. Mark ready, then request more parts: rejected. Hand over; no next action.
6. Restock by 2; reject zero, negative and overflowing quantities.
7. Duplicate an ID: rejected without a partial record.
8. Delete a used part: rejected by the FK. Delete an unused part: succeeds.
9. Search text containing HTML: rendered as text, not executable markup.
10. Export both CSV reports; check commas, quotes and formula-prefix names.
11. Restart server: jobs, progress, stock and usage persist.
12. Test keyboard navigation and a narrow mobile viewport; inspect empty states.
13. Stop MySQL: errors should be visible without claiming a successful save.

Record screenshots and observed values when running these scenarios. The automated
checks are not evidence that MySQL/browser integration has been exercised.

## Viva prompts
Explain why JDBC beats a CSV file for concurrent stock changes; distinguish client
validation from server validation; walk through rollback after failed usage;
explain FK deletion protection; describe synchronized versus database row locking;
show how escaping prevents stored HTML injection; identify why local operation
is not equivalent to production readiness.
