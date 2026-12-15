import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/** JDBC repository. One CLI process per shop; related writes commit together. */
class Database implements AutoCloseable {
    record JobCard(RepairJob job, String status, String customer, String phone, String registration,
                   LocalDate booked, LocalDate pickedUp, BigDecimal labour, String mechanicId, String mechanicName) {}
    record Task(long number, String description, boolean done) {}
    record Usage(String job, String part, String name, long quantity, BigDecimal unitPrice) {
        BigDecimal subtotal() { return unitPrice == null ? null : unitPrice.multiply(BigDecimal.valueOf(quantity)); }
    }
    record Mechanic(String id, String name) {}
    record StockChange(int remaining, int minimum) {
        boolean low() { return remaining < minimum; }
    }

    private final Connection connection;

    Database() throws SQLException {
        Map<String, String> env = System.getenv();
        String user = env.getOrDefault("REPAIR_DB_USER", "repair_app");
        String password = env.get("REPAIR_DB_PASSWORD");
        if (password == null) {
            java.io.Console console = System.console();
            if (console == null) throw new ShopException("Run run-local.cmd in a terminal to enter your MySQL login.");
            user = env.getOrDefault("REPAIR_DB_USER", "root");
            String entered = console.readLine("MySQL username [%s]: ", user);
            char[] secret = console.readPassword("MySQL password: ");
            if (entered == null || secret == null) throw new ShopException("Login cancelled.");
            if (!entered.isBlank()) user = entered.trim();
            password = new String(secret);
            Arrays.fill(secret, '\0');
        }
        connection = DriverManager.getConnection(env.getOrDefault("REPAIR_DB_URL",
                "jdbc:mysql://localhost:3306/repair_shop?connectTimeout=5000&socketTimeout=15000"), user, password);
        try (Statement sql = connection.createStatement()) {
            String engine = " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin";
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS spare_parts (id VARCHAR(64) PRIMARY KEY, "
                    + "name VARCHAR(255) NOT NULL, quantity INT NOT NULL CHECK(quantity >= 0))" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS repair_jobs (id VARCHAR(64) PRIMARY KEY, "
                    + "device VARCHAR(255) NOT NULL, issue TEXT NOT NULL)" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS part_usage (usage_id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "job_id VARCHAR(64) NOT NULL, part_id VARCHAR(64) NOT NULL, "
                    + "quantity INT NOT NULL CHECK(quantity > 0), FOREIGN KEY(job_id) REFERENCES repair_jobs(id), "
                    + "FOREIGN KEY(part_id) REFERENCES spare_parts(id))" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS job_id_sequence (sequence_key TINYINT PRIMARY KEY, "
                    + "next_number BIGINT NOT NULL)" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS job_progress (job_id VARCHAR(64) PRIMARY KEY, "
                    + "status VARCHAR(32) NOT NULL, FOREIGN KEY(job_id) REFERENCES repair_jobs(id))" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS job_tasks (task_id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                    + "job_id VARCHAR(64) NOT NULL, description VARCHAR(255) NOT NULL, done BOOLEAN NOT NULL DEFAULT FALSE, "
                    + "FOREIGN KEY(job_id) REFERENCES repair_jobs(id) ON DELETE CASCADE)" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS job_contacts (job_id VARCHAR(64) PRIMARY KEY, "
                    + "customer VARCHAR(255) NOT NULL, phone VARCHAR(64) NOT NULL, "
                    + "FOREIGN KEY(job_id) REFERENCES repair_jobs(id) ON DELETE CASCADE)" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS urgent_jobs (job_id VARCHAR(64) PRIMARY KEY, "
                    + "FOREIGN KEY(job_id) REFERENCES repair_jobs(id))" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS mechanics (id VARCHAR(64) PRIMARY KEY, name VARCHAR(255) NOT NULL)" + engine);
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS shop_accounts (username VARCHAR(64) PRIMARY KEY, "
                    + "account_role VARCHAR(16) NOT NULL, salt BINARY(16) NOT NULL, password_hash BINARY(32) NOT NULL)" + engine);
            addColumn(sql, "spare_parts", "unit_price", "DECIMAL(12,2) NULL");
            addColumn(sql, "spare_parts", "minimum_stock", "INT NOT NULL DEFAULT 0 CHECK(minimum_stock >= 0)");
            addColumn(sql, "repair_jobs", "registration", "VARCHAR(32) NULL");
            addColumn(sql, "repair_jobs", "booked_on", "DATE NULL");
            addColumn(sql, "repair_jobs", "picked_up_on", "DATE NULL");
            addColumn(sql, "repair_jobs", "labour_charge", "DECIMAL(12,2) NULL");
            addColumn(sql, "repair_jobs", "mechanic_id", "VARCHAR(64) NULL, ADD FOREIGN KEY (mechanic_id) REFERENCES mechanics(id)");
            addColumn(sql, "part_usage", "unit_price", "DECIMAL(12,2) NULL");
            addColumn(sql, "part_usage", "part_name", "VARCHAR(255) NULL");
            try (ResultSet rows = sql.executeQuery("SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() "
                    + "AND TABLE_NAME IN ('spare_parts','repair_jobs','part_usage','job_progress','job_tasks','job_contacts','urgent_jobs','mechanics','shop_accounts','job_id_sequence')")) {
                while (rows.next()) if (!"InnoDB".equalsIgnoreCase(rows.getString(1))) {
                    throw new SQLException("Shop tables must use InnoDB.");
                }
            }
            sql.executeUpdate("INSERT INTO job_id_sequence(sequence_key,next_number) "
                    + "SELECT 1, seed FROM (SELECT COALESCE(MAX(CAST(SUBSTRING(id,5) AS UNSIGNED)),0)+1 AS seed "
                    + "FROM repair_jobs WHERE id REGEXP '^JOB-[0-9]{1,18}$') AS existing_ids "
                    + "ON DUPLICATE KEY UPDATE next_number=GREATEST(next_number,seed)");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    private void addColumn(Statement sql, String table, String column, String declaration) throws SQLException {
        try (ResultSet existing = connection.getMetaData().getColumns(connection.getCatalog(), null, table, "%")) {
            while (existing.next()) if (column.equalsIgnoreCase(existing.getString("COLUMN_NAME"))) return;
        }
        sql.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + declaration);
    }

    boolean hasAccounts() throws SQLException {
        return !select("SELECT 1 FROM shop_accounts LIMIT 1", row -> row.getInt(1)).isEmpty();
    }

    void addAccount(Accounts.Account account) throws SQLException {
        update("INSERT INTO shop_accounts(username,account_role,salt,password_hash) VALUES (?,?,?,?)",
                account.username(), account.role().name(), account.salt(), account.hash());
    }

    Accounts.Account account(String username) throws SQLException {
        return select("SELECT username,account_role,salt,password_hash FROM shop_accounts WHERE username=?",
                row -> new Accounts.Account(row.getString(1), Accounts.Role.valueOf(row.getString(2)),
                        row.getBytes(3), row.getBytes(4)), username).stream().findFirst().orElse(null);
    }

    private static final String CARDS = "SELECT j.id,j.device,j.issue,COALESCE(p.status,'RECEIVED'), "
            + "COALESCE(c.customer,''),COALESCE(c.phone,''),j.registration,j.booked_on,j.picked_up_on,j.labour_charge, "
            + "j.mechanic_id,m.name FROM repair_jobs j LEFT JOIN job_progress p ON p.job_id=j.id "
            + "LEFT JOIN job_contacts c ON c.job_id=j.id LEFT JOIN mechanics m ON m.id=j.mechanic_id";

    private static JobCard card(ResultSet row) throws SQLException {
        return new JobCard(new RepairJob(row.getString(1), row.getString(2), row.getString(3)),
                row.getString(4), row.getString(5), row.getString(6), row.getString(7),
                row.getObject(8, LocalDate.class), row.getObject(9, LocalDate.class), row.getBigDecimal(10),
                row.getString(11), row.getString(12));
    }

    List<JobCard> history(String registration) throws SQLException {
        return select(CARDS + " WHERE j.registration=? ORDER BY j.booked_on DESC,j.id", Database::card, registration);
    }

    List<Mechanic> mechanics() throws SQLException {
        return select("SELECT id,name FROM mechanics ORDER BY id", row -> new Mechanic(row.getString(1), row.getString(2)));
    }

    void addMechanic(String id, String name) throws SQLException {
        update("INSERT INTO mechanics(id,name) VALUES (?,?)", Entity.validId(id), Entity.required(name));
    }

    void assignMechanic(String jobId, String mechanicId) throws SQLException {
        requireOpen(job(jobId).status());
        if (mechanicId != null && !referenced("SELECT 1 FROM mechanics WHERE id=?", mechanicId)) {
            throw new ShopException("Unknown mechanic: " + mechanicId);
        }
        update("UPDATE repair_jobs SET mechanic_id=? WHERE id=?", mechanicId, jobId);
    }

    void editJob(String id, String device, String registration, String customer, String phone) throws SQLException {
        transaction(() -> {
            RepairJob existing = job(id).job();
            String validatedDevice = new RepairJob(id, device, existing.getIssue()).getDevice();
            update("UPDATE repair_jobs SET device=?,registration=? WHERE id=?", validatedDevice, registration, id);
            update("INSERT INTO job_contacts(job_id,customer,phone) VALUES (?,?,?) "
                    + "ON DUPLICATE KEY UPDATE customer=?,phone=?", id, customer, phone, customer, phone);
            return null;
        });
    }

    void setLabour(String id, BigDecimal labour) throws SQLException {
        String status = job(id).status();
        if (!isOpen(status) && !status.equals("READY")) throw new ShopException("Labour is locked on closed jobs.");
        update("UPDATE repair_jobs SET labour_charge=? WHERE id=?", labour, id);
    }

    List<JobCard> jobs() throws SQLException {
        return select(CARDS + " ORDER BY j.id", Database::card);
    }

    JobCard job(String id) throws SQLException {
        return first(select(CARDS + " WHERE j.id=?", Database::card, id), "Unknown job: " + id);
    }

    static String jobId(long number) {
        return String.format(Locale.ROOT, "JOB-%06d", number);
    }

    String addJob(String vehicle, String registration, String customer, String phone, BigDecimal labour,
                  List<String> tasks) throws SQLException {
        return transaction(() -> {
            long number = first(select("SELECT next_number FROM job_id_sequence WHERE sequence_key=1 FOR UPDATE",
                    row -> row.getLong(1)), "Job number sequence is missing.");
            String id = jobId(number);
            RepairJob job = new RepairJob(id, vehicle, tasks.get(0));
            update("INSERT INTO repair_jobs(id,device,issue,registration,booked_on,labour_charge) VALUES (?,?,?,?,?,?)",
                    id, job.getDevice(), job.getIssue(), registration, LocalDate.now(), labour);
            update("INSERT INTO job_contacts(job_id,customer,phone) VALUES (?,?,?)", id, customer, phone);
            for (String task : tasks) insertTask(id, task);
            update("UPDATE job_id_sequence SET next_number=next_number+1 WHERE sequence_key=1");
            return id;
        });
    }

    List<Task> tasks(String id) throws SQLException {
        return select("SELECT task_id,description,done FROM job_tasks WHERE job_id=? ORDER BY task_id",
                row -> new Task(row.getLong(1), row.getString(2), row.getBoolean(3)), id);
    }

    private void insertTask(String id, String description) throws SQLException {
        description = Entity.required(description);
        if (description.length() > 255) throw new ShopException("A service item must be at most 255 characters.");
        update("INSERT INTO job_tasks(job_id,description) VALUES (?,?)", id, description);
    }

    void addTask(String id, String description) throws SQLException {
        requireOpen(job(id).status());
        insertTask(id, description);
    }

    void toggleTask(String id, long number) throws SQLException {
        requireOpen(job(id).status());
        if (update("UPDATE job_tasks SET done=NOT done WHERE job_id=? AND task_id=?", id, number) == 0) {
            throw new ShopException("That service item number isn't on this job.");
        }
    }

    static boolean isOpen(String status) {
        return status.equals("RECEIVED") || status.equals("IN_REPAIR");
    }

    private static void requireOpen(String status) {
        if (!isOpen(status)) throw new ShopException("Only received or in-repair jobs can be edited.");
    }

    void advanceJob(String id) throws SQLException {
        String next = switch (job(id).status()) {
            case "RECEIVED" -> "IN_REPAIR";
            case "IN_REPAIR" -> "READY";
            case "READY" -> "DELIVERED";
            default -> throw new ShopException("This job is closed.");
        };
        if (next.equals("READY") && tasks(id).stream().anyMatch(task -> !task.done())) {
            throw new ShopException("Finish all service items before marking the vehicle ready.");
        }
        transaction(() -> {
            saveStatus(id, next);
            if (next.equals("DELIVERED")) update("UPDATE repair_jobs SET picked_up_on=? WHERE id=?", LocalDate.now(), id);
            return null;
        });
    }

    void cancelJob(String id) throws SQLException {
        String status = job(id).status();
        if (!isOpen(status) && !status.equals("READY")) throw new ShopException("This job is closed.");
        saveStatus(id, "CANCELLED");
    }

    private void saveStatus(String id, String status) throws SQLException {
        update("INSERT INTO job_progress(job_id,status) VALUES (?,?) ON DUPLICATE KEY UPDATE status=?", id, status, status);
    }

    void markUrgent(String id) throws SQLException {
        if (!job(id).status().equals("RECEIVED")) throw new ShopException("Only jobs waiting for service can be marked urgent.");
        update("INSERT INTO urgent_jobs(job_id) VALUES (?) ON DUPLICATE KEY UPDATE job_id=?", id, id);
    }

    Set<String> urgentJobs() throws SQLException {
        return new HashSet<>(select("SELECT job_id FROM urgent_jobs", row -> row.getString(1)));
    }

    void deleteJob(String id) throws SQLException {
        transaction(() -> {
            if (job(id).status().equals("DELIVERED") || referenced("SELECT 1 FROM part_usage WHERE job_id=? LIMIT 1", id)) {
                throw new ShopException("You can't delete a job that's been picked up or has parts used. You can cancel an unfinished job instead.");
            }
            update("DELETE FROM urgent_jobs WHERE job_id=?", id);
            update("DELETE FROM job_progress WHERE job_id=?", id);
            update("DELETE FROM repair_jobs WHERE id=?", id); // Cascades to checklist and contact only.
            return null;
        });
    }

    private static final String PARTS = "SELECT id,name,quantity,unit_price,minimum_stock FROM spare_parts";

    private static Part part(ResultSet row) throws SQLException {
        return new Part(row.getString(1), row.getString(2), row.getInt(3), row.getBigDecimal(4), row.getInt(5));
    }

    List<Part> parts() throws SQLException { return select(PARTS + " ORDER BY id", Database::part); }

    Part part(String id) throws SQLException {
        return first(select(PARTS + " WHERE id=?", Database::part, id), "Unknown part: " + id);
    }

    void editPart(Part part) throws SQLException {
        update("UPDATE spare_parts SET name=?,unit_price=?,minimum_stock=? WHERE id=?",
                part.getName(), part.getUnitPrice(), part.getMinimum(), part.getId());
    }

    void addParts(List<Part> parts) throws SQLException {
        transaction(() -> {
            for (Part part : parts) update("INSERT INTO spare_parts(id,name,quantity,unit_price,minimum_stock) VALUES (?,?,?,?,?)",
                    part.getId(), part.getName(), part.getQuantity(), part.getUnitPrice(), part.getMinimum());
            return null;
        });
    }

    StockChange usePart(String jobId, String part, int quantity) throws SQLException {
        Entity.positive(quantity);
        return transaction(() -> {
            requireOpen(job(jobId).status());
            Part current = first(select(PARTS + " WHERE id=? FOR UPDATE", Database::part, part), "Part not found: " + part);
            int available = current.getQuantity();
            if (quantity > available) throw new ShopException("Insufficient stock. Available: " + available);
            if (current.getUnitPrice() == null) throw new ShopException("An admin must set a price for this part first.");
            int remaining = available - quantity;
            update("UPDATE spare_parts SET quantity=? WHERE id=?", remaining, part);
            update("INSERT INTO part_usage(job_id,part_id,quantity,unit_price,part_name) VALUES (?,?,?,?,?)",
                    jobId, part, quantity, current.getUnitPrice(), current.getName());
            return new StockChange(remaining, current.getMinimum());
        });
    }

    List<Usage> usage(String job) throws SQLException {
        String sql = "SELECT u.job_id,u.part_id,COALESCE(u.part_name,p.name),u.quantity,u.unit_price "
                + "FROM part_usage u JOIN spare_parts p ON p.id=u.part_id";
        return select(sql + (job == null ? "" : " WHERE u.job_id=?") + " ORDER BY u.job_id,u.usage_id",
                row -> new Usage(row.getString(1), row.getString(2), row.getString(3), row.getLong(4), row.getBigDecimal(5)),
                job == null ? new Object[0] : new Object[]{job});
    }

    void restock(String id, int amount) throws SQLException {
        Entity.positive(amount);
        if (update("UPDATE spare_parts SET quantity=quantity+? WHERE id=? AND quantity<=?",
                amount, id, Integer.MAX_VALUE - amount) == 0) throw new ShopException("Unknown part or stock exceeds integer range.");
    }

    void deletePart(String id) throws SQLException {
        if (referenced("SELECT 1 FROM part_usage WHERE part_id=? LIMIT 1", id)) {
            throw new ShopException("This part is on a job card and cannot be deleted.");
        }
        if (update("DELETE FROM spare_parts WHERE id=?", id) == 0) throw new ShopException("Unknown part: " + id);
    }

    private boolean referenced(String sql, String id) throws SQLException {
        return !select(sql, row -> row.getInt(1), id).isEmpty();
    }

    private static <T> T first(List<T> rows, String missing) {
        if (rows.isEmpty()) throw new ShopException(missing);
        return rows.get(0);
    }

    private PreparedStatement prepare(String sql, Object[] args) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            return statement;
        } catch (SQLException e) {
            statement.close();
            throw e;
        }
    }

    private synchronized int update(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = prepare(sql, args)) { return statement.executeUpdate(); }
    }

    private interface Row<T> { T read(ResultSet row) throws SQLException; }
    private synchronized <T> List<T> select(String sql, Row<T> mapper, Object... args) throws SQLException {
        List<T> result = new ArrayList<>();
        try (PreparedStatement statement = prepare(sql, args); ResultSet rows = statement.executeQuery()) {
            while (rows.next()) result.add(mapper.read(rows));
        }
        return result;
    }

    private interface Work<T> { T run() throws SQLException; }
    private synchronized <T> T transaction(Work<T> work) throws SQLException {
        connection.setAutoCommit(false);
        T result;
        try {
            result = work.run();
            connection.commit();
        } catch (SQLException | RuntimeException failure) {
            try {
                connection.rollback();
                connection.setAutoCommit(true);
            } catch (SQLException cleanup) {
                failure.addSuppressed(cleanup);
                closeAfterFailure(failure);
            }
            throw failure;
        }
        try { connection.setAutoCommit(true); }
        catch (SQLException e) { closeAfterFailure(e); throw e; }
        return result;
    }

    private void closeAfterFailure(Exception failure) {
        try { close(); } catch (SQLException e) { failure.addSuppressed(e); }
    }

    @Override public synchronized void close() throws SQLException { connection.close(); }
}
