import java.sql.*;
import java.util.*;

/** JDBC repository. One CLI process per shop; related writes commit together. */
class Database implements AutoCloseable {
    record JobCard(RepairJob job, String status, String customer, String phone) {}
    record Task(long number, String description, boolean done) {}
    record Usage(String job, String part, String name, long quantity) {}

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
            try (ResultSet rows = sql.executeQuery("SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() "
                    + "AND TABLE_NAME IN ('spare_parts','repair_jobs','part_usage','job_progress','job_tasks','job_contacts','urgent_jobs')")) {
                while (rows.next()) if (!"InnoDB".equalsIgnoreCase(rows.getString(1))) {
                    throw new SQLException("Shop tables must use InnoDB.");
                }
            }
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    private static final String CARDS = "SELECT j.id,j.device,j.issue,COALESCE(p.status,'RECEIVED'), "
            + "COALESCE(c.customer,''),COALESCE(c.phone,'') FROM repair_jobs j "
            + "LEFT JOIN job_progress p ON p.job_id=j.id LEFT JOIN job_contacts c ON c.job_id=j.id";

    private static JobCard card(ResultSet row) throws SQLException {
        return new JobCard(new RepairJob(row.getString(1), row.getString(2), row.getString(3)),
                row.getString(4), row.getString(5), row.getString(6));
    }

    List<JobCard> jobs() throws SQLException {
        return select(CARDS + " ORDER BY j.id", Database::card);
    }

    JobCard job(String id) throws SQLException {
        return first(select(CARDS + " WHERE j.id=?", Database::card, id), "Unknown job: " + id);
    }

    void addJob(RepairJob job, String customer, String phone, List<String> tasks) throws SQLException {
        transaction(() -> {
            update("INSERT INTO repair_jobs(id,device,issue) VALUES (?,?,?)", job.getId(), job.getDevice(), job.getIssue());
            update("INSERT INTO job_contacts(job_id,customer,phone) VALUES (?,?,?)", job.getId(), customer, phone);
            for (String task : tasks) insertTask(job.getId(), task);
            return null;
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
        saveStatus(id, next);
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

    List<Part> parts() throws SQLException {
        return select("SELECT id,name,quantity FROM spare_parts ORDER BY id",
                row -> new Part(row.getString(1), row.getString(2), row.getInt(3)));
    }

    void addParts(List<Part> parts) throws SQLException {
        transaction(() -> {
            for (Part part : parts) update("INSERT INTO spare_parts(id,name,quantity) VALUES (?,?,?)",
                    part.getId(), part.getName(), part.getQuantity());
            return null;
        });
    }

    int usePart(String jobId, String part, int quantity) throws SQLException {
        Entity.positive(quantity);
        requireOpen(job(jobId).status());
        return transaction(() -> {
            int available = first(select("SELECT quantity FROM spare_parts WHERE id=? FOR UPDATE", row -> row.getInt(1), part),
                    "Part not found: " + part + ". Use a part ID from the list.");
            if (quantity > available) throw new ShopException("Insufficient stock. Available: " + available);
            int remaining = available - quantity;
            update("UPDATE spare_parts SET quantity=? WHERE id=?", remaining, part);
            update("INSERT INTO part_usage(job_id,part_id,quantity) VALUES (?,?,?)", jobId, part, quantity);
            return remaining;
        });
    }

    List<Usage> usage(String job) throws SQLException {
        String sql = "SELECT u.job_id,u.part_id,p.name,SUM(u.quantity) FROM part_usage u JOIN spare_parts p ON p.id=u.part_id";
        return select(sql + (job == null ? "" : " WHERE u.job_id=?")
                        + " GROUP BY u.job_id,u.part_id,p.name ORDER BY u.job_id,u.part_id",
                row -> new Usage(row.getString(1), row.getString(2), row.getString(3), row.getLong(4)),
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
