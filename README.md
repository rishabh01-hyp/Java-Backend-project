# Repair Shop: Inventory and Job Cards

A Java and MySQL application for a small repair workshop. It tracks spare parts, repair jobs and part usage through a console menu or a local web page.

## Features

**Console and web**
- Add, list, restock and delete spare parts
- Create repair jobs and record the parts used
- Low-stock report and CSV export
- Job stages: Received → In repair → Ready → Delivered

**Console only**
- Urgent jobs and priority waiting queue
- Analytics: top used parts, stock levels, job-by-part matrix
- Repair receipt and reorder list
- CSV import and batch restock from a file
- Background auto-backup of inventory

## Requirements
- JDK 17 or later
- MySQL Server 8 or later
- MySQL Connector/J (included in `lib/`)

## Setup

Create the database once:

```sql
CREATE DATABASE IF NOT EXISTS repair_shop CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
```

The application creates the tables on startup. It asks for your MySQL login unless `REPAIR_DB_PASSWORD` is set.

## Run (Windows)

```powershell
.\run-local.cmd     # console
.\run-web.cmd       # web, then open http://127.0.0.1:8080
```

Do not run both against the same database at once.

## Environment variables

| Variable | Purpose | Default |
| --- | --- | --- |
| `REPAIR_DB_USER` | MySQL username | `repair_app` (or `root` when prompted) |
| `REPAIR_DB_PASSWORD` | MySQL password (skips terminal prompt) | None |
| `REPAIR_DB_URL` | JDBC connection URL | `jdbc:mysql://localhost:3306/repair_shop?connectTimeout=5000&socketTimeout=15000` |
| `REPAIR_WEB_PORT` | Local HTTP port for `WebServer` | `8080` |

## Test

```powershell
javac -encoding utf8 --release 17 -d out *.java
java -cp out WebTests
```

The 15 checks cover validation, JSON escaping and form decoding. They do not test the database.

## Project structure

The project is organised into Java source files and supporting web resources.

| File / Folder | Description |
| --- | --- |
| `Main.java` | Handles the console menu and user input |
| `Shop.java` | Contains core models, custom exceptions and worker thread |
| `Database.java` | Manages database connections, tables and transactions |
| `Extras.java` | Contains additional features such as analytics, receipts and automatic backups |
| `Csv.java` | Handles CSV file reading and writing |
| `WebServer.java` | Manages the local web server |
| `web/` | Contains the HTML, CSS and JavaScript resources |
| `WebTests.java` | Contains automated tests for web-related functionality |

## Syllabus coverage

| Topic | Where |
| --- | --- |
| Inheritance, abstraction, interfaces | `Entity`, `Part`, `RepairJob`, `UsageTask` |
| Checked and unchecked exceptions | `InsufficientStockException`, `ShopException` |
| Collections and Comparator | `PriorityQueue`, `TreeMap`, `TreeSet`, `LinkedHashMap` |
| Threads and synchronization | `UsageWorker`, `AutoBackup` |
| JDBC and transactions | `Database` |
| Lambdas, streams, generics | `Features`, `Main` |
| File handling | `Csv`, `AutoBackup`, `batchRestock` |
| Multi-dimensional arrays, StringBuffer | `analytics`, `receipt` |

## Limitations
- Single-user local prototype with no login system
- Batch restock saves each line separately, so an error does not undo earlier lines