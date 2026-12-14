import java.sql.*;
import java.util.*;

/** JDBC only: one connection, with synchronized methods for safe thread access. */
class Database implements AutoCloseable {
    private final Connection connection;

    public Database() throws SQLException {
        Map<String, String> env = System.getenv();
        String user = env.getOrDefault("REPAIR_DB_USER", "repair_app");
        String password = env.get("REPAIR_DB_PASSWORD");
        if (password == null) {
            java.io.Console console = System.console();
            if (console == null) throw new ShopException("Run run-local.cmd in a terminal to enter your MySQL login.");
            user = env.getOrDefault("REPAIR_DB_USER", "root");
            String enteredUser = console.readLine("MySQL username [%s]: ", user);
            if (enteredUser == null) throw new ShopException("Login cancelled.");
            if (!enteredUser.trim().isEmpty()) user = enteredUser.trim();
            char[] enteredPassword = console.readPassword("MySQL password: ");
            if (enteredPassword == null) throw new ShopException("Login cancelled.");
            password = new String(enteredPassword);
            Arrays.fill(enteredPassword, '\0');
        }
        connection = DriverManager.getConnection(
                env.getOrDefault("REPAIR_DB_URL", "jdbc:mysql://localhost:3306/repair_shop?connectTimeout=5000&socketTimeout=15000"),
                user, password);
        try (Statement statement = connection.createStatement()) {
            String suffix = " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin";
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS spare_parts ("
                    + "id VARCHAR(64) PRIMARY KEY, name VARCHAR(255) NOT NULL, "
                    + "quantity INT NOT NULL CHECK(quantity >= 0))" + suffix);
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS repair_jobs ("
                    + "id VARCHAR(64) PRIMARY KEY, device VARCHAR(255) NOT NULL, issue TEXT NOT NULL)" + suffix);
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS part_usage ("
                    + "usage_id BIGINT AUTO_INCREMENT PRIMARY KEY, job_id VARCHAR(64) NOT NULL, "
                    + "part_id VARCHAR(64) NOT NULL, quantity INT NOT NULL CHECK(quantity > 0), "
                    + "FOREIGN KEY(job_id) REFERENCES repair_jobs(id), "
                    + "FOREIGN KEY(part_id) REFERENCES spare_parts(id))" + suffix);
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS job_progress ("
                    + "job_id VARCHAR(64) PRIMARY KEY, status VARCHAR(32) NOT NULL, "
                    + "FOREIGN KEY(job_id) REFERENCES repair_jobs(id))" + suffix);
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS urgent_jobs ("
                    + "job_id VARCHAR(64) PRIMARY KEY, FOREIGN KEY(job_id) REFERENCES repair_jobs(id))" + suffix);
            try (ResultSet rows = statement.executeQuery("SELECT ENGINE FROM information_schema.TABLES "
                    + "WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('spare_parts','repair_jobs','part_usage')")) {
                while (rows.next()) {
                    if (!"InnoDB".equalsIgnoreCase(rows.getString(1))) throw new SQLException("Tables must use InnoDB.");
                }
            }
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }
	// Retrieves the current progress status of a repair job.
    public synchronized String status(String id) throws SQLException {
        job(id);
        try (PreparedStatement query = connection.prepareStatement("SELECT status FROM job_progress WHERE job_id=?")) {
            query.setString(1, id);
            try (ResultSet rows = query.executeQuery()) { return rows.next() ? rows.getString(1) : "RECEIVED"; }
        }
    }
// Moves a repair job to its next progress stage.
    public synchronized void advanceJob(String id) throws SQLException {
        String current = status(id);
        String next = switch (current) {
            case "RECEIVED" -> "IN_REPAIR";
            case "IN_REPAIR" -> "READY";
            case "READY" -> "DELIVERED";
            default -> throw new ShopException("Delivered jobs are read-only.");
        };
        try (PreparedStatement query = connection.prepareStatement(
                "INSERT INTO job_progress(job_id,status) VALUES (?,?) ON DUPLICATE KEY UPDATE status=?")) {
            query.setString(1, id); query.setString(2, next); query.setString(3, next); query.executeUpdate();
        }
    }


    public synchronized void markUrgent(String id) throws SQLException {
    job(id);

    try (PreparedStatement query = connection.prepareStatement(
            "INSERT IGNORE INTO urgent_jobs VALUES (?)")) {
        query.setString(1, id);
        query.executeUpdate();
    }
}

    public synchronized Set<String> urgentJobs() throws SQLException {
    Set<String> ids = new HashSet<>();

    try (Statement statement = connection.createStatement();
         ResultSet rows = statement.executeQuery(
                 "SELECT job_id FROM urgent_jobs")) {
        while (rows.next()) {
            ids.add(rows.getString(1));
        }
    }

    return ids;
}


    public synchronized List<RepairJob> jobs() throws SQLException {
        List<RepairJob> result = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT id,device,issue FROM repair_jobs ORDER BY id")) {
            while (rows.next()) result.add(new RepairJob(rows.getString(1), rows.getString(2), rows.getString(3)));
        }
        return result;
    }
// Retrieves all spare parts currently stored in the database.
    public synchronized List<Part> parts() throws SQLException {
        List<Part> parts = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT id,name,quantity FROM spare_parts")) {
            while (rows.next()) parts.add(new Part(rows.getString(1), rows.getString(2), rows.getInt(3)));
        }
        Collections.sort(parts);
        return parts;
    }
// Inserts multiple spare parts using a database transaction.
    public synchronized void addParts(List<Part> parts) throws SQLException {
        connection.setAutoCommit(false);
        try {
            try (PreparedStatement query = connection.prepareStatement("INSERT INTO spare_parts VALUES (?,?,?)")) {
                for (Part part : parts) {
                    query.setString(1, part.getId());
                    query.setString(2, part.getName());
                    query.setInt(3, part.getQuantity());
                    query.executeUpdate();
                }
            }
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            rollbackAfterFailure(e);
            throw e;
        }
        restoreAutoCommit();
    }

    public synchronized void addJob(RepairJob job) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("INSERT INTO repair_jobs VALUES (?,?,?)")) {
            query.setString(1, job.getId());
            query.setString(2, job.getDevice());
            query.setString(3, job.getIssue());
            query.executeUpdate();
        }
    }

    public synchronized RepairJob job(String id) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("SELECT device,issue FROM repair_jobs WHERE id=?")) {
            query.setString(1, id);
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) throw new ShopException("Unknown job: " + id);
                return new RepairJob(id, rows.getString(1), rows.getString(2));
            }
        }
    }
// Records part usage and updates stock within a transaction.
    public synchronized int usePart(String job, String part, int quantity)
        throws SQLException, InsufficientStockException {
    Entity.positive(quantity);
    String state = status(job);
    if (state.equals("READY") || state.equals("DELIVERED")) {
        throw new ShopException("Ready/delivered jobs are read-only.");
    }

    connection.setAutoCommit(false);          // start transaction
    int available;
    try {
        // lock the part row and read its stock
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT quantity FROM spare_parts WHERE id=? FOR UPDATE")) {
            query.setString(1, part);
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) throw new ShopException("Unknown part: " + part);
                available = rows.getInt(1);
            }
        }

        if (quantity > available) throw new InsufficientStockException(available);

        
        try (PreparedStatement query = connection.prepareStatement(
                "UPDATE spare_parts SET quantity=? WHERE id=?")) {
            query.setInt(1, available - quantity);
            query.setString(2, part);
            query.executeUpdate();
        }

        
        try (PreparedStatement query = connection.prepareStatement(
                "INSERT INTO part_usage(job_id,part_id,quantity) VALUES (?,?,?)")) {
            query.setString(1, job);
            query.setString(2, part);
            query.setInt(3, quantity);
            query.executeUpdate();
        }

        connection.commit();
    } catch (SQLException | InsufficientStockException | RuntimeException e) {
        rollbackAfterFailure(e);              
        throw e;
    }
    restoreAutoCommit();
    return available - quantity;             
}

    private void rollbackAfterFailure(Exception failure) {
        try {
            connection.rollback();
        } catch (SQLException e) {
            failure.addSuppressed(e);
            closeAfterFailure(failure);
            return;
        }
        try {
            restoreAutoCommit();
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
    }

    private void restoreAutoCommit() throws SQLException {
        try {
            connection.setAutoCommit(true);
        } catch (SQLException e) {
            closeAfterFailure(e);
            throw e;
        }
    }

    private void closeAfterFailure(Exception failure) {
        try {
            connection.close();
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
    }

    public synchronized List<String[]> usageRows() throws SQLException {
        List<String[]> result = new ArrayList<>();
        result.add(new String[]{"job_id", "part_id", "quantity"});
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT job_id,part_id,SUM(quantity) FROM part_usage "
                     + "GROUP BY job_id,part_id ORDER BY job_id,part_id")) {
            while (rows.next()) result.add(new String[]{rows.getString(1), rows.getString(2), rows.getString(3)});
        }
        return result;
    }
// Increases the available quantity of an existing spare part.
    public synchronized void restock(String id, int amount) throws SQLException {
        Entity.positive(amount);
        try (PreparedStatement query = connection.prepareStatement("UPDATE spare_parts SET quantity=quantity+? WHERE id=? AND quantity<=?")) {
            query.setInt(1, amount);
            query.setString(2, id);
            query.setInt(3, Integer.MAX_VALUE - amount);
            if (query.executeUpdate() != 1) throw new ShopException("Unknown part or stock exceeds integer range.");
        }
    }
// Removes a spare part from the inventory.
    public synchronized void deletePart(String id) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("DELETE FROM spare_parts WHERE id=?")) {
            query.setString(1, id);
            if (query.executeUpdate() != 1) throw new ShopException("Unknown part: " + id);
        }
    }

    @Override public synchronized void close() throws SQLException { connection.close(); }
}
