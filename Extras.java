import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.*;

/**
 * Provides additional repair shop features, including automatic backups,
 * inventory analytics, receipts and batch restocking.
 */

// [Exceptions] custom CHECKED exception: callers must catch or declare it
class InsufficientStockException extends Exception {
    InsufficientStockException(int available) { super("Insufficient stock: " + available); }
}

// [Threads] daemon thread with sleep, interrupt, join, priority, getState
class AutoBackup {
    private static final long INTERVAL_MS = 60_000;          // change backup frequency here
    private static final String FILE = "backup-inventory.csv";
    private final Database db;
    private Thread thread;

    AutoBackup(Database db) { this.db = db; }

    // Starts automatic inventory backups or stops an active backup.
    void toggle() {
        if (thread != null) { stop(); return; }
        thread = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    save();
                    Thread.sleep(INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();      // restore flag so the loop ends
                } catch (SQLException | IOException e) {
                    System.out.println("Backup failed: " + e.getMessage());
                    return;
                }
            }
        }, "auto-backup");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        System.out.println("State before start: " + thread.getState());
        thread.start();
        System.out.println("Backup ON, state: " + thread.getState());
    }

    // Stops the backup thread and waits for it to finish.
    void stop() {
        if (thread == null) return;
        thread.interrupt();
        try { thread.join(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        System.out.println("Backup OFF, state: " + thread.getState());
        thread = null;
    }

    // Saves the current inventory and creates a secondary backup copy.
    private void save() throws SQLException, IOException {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"id", "name", "quantity"});
        for (Part p : db.parts()) rows.add(new String[]{p.getId(), p.getName(), "" + p.getQuantity()});
        Csv.save(FILE, rows);
        // [Files] byte streams: keep a second copy
        try (FileInputStream in = new FileInputStream(FILE);
             FileOutputStream out = new FileOutputStream(FILE + ".bak")) {
            in.transferTo(out);
        }
    }
}

class Features {
    // [Collections] PriorityQueue + Comparator: urgent jobs first, then by ID
    static void nextJob(Database db) throws SQLException {
        Set<String> urgent = db.urgentJobs();
        Comparator<RepairJob> order = Comparator
                .comparing((RepairJob j) -> !urgent.contains(j.getId()))
                .thenComparing(RepairJob::getId);
        PriorityQueue<RepairJob> queue = new PriorityQueue<>(order);
        for (RepairJob j : db.jobs()) if (db.status(j.getId()).equals("RECEIVED")) queue.add(j);
        if (queue.isEmpty()) System.out.println("No waiting jobs.");
        while (!queue.isEmpty()) {
            RepairJob j = queue.poll();
            System.out.println((urgent.contains(j.getId()) ? "[URGENT] " : "") + j.description());
        }
    }

    // [Generics] upper-bounded wildcard
    static int totalStock(List<? extends Part> parts) {
        return parts.stream().mapToInt(Part::getQuantity).sum();
    }

    // Displays inventory statistics, usage summaries and job information.
    static void analytics(Database db) throws SQLException {
        List<Part> parts = db.parts();
        List<RepairJob> jobs = db.jobs();
        List<String[]> usage = db.usageRows();
        usage.remove(0);                                      // header row
        System.out.println("Total units in stock: " + totalStock(parts));

        // [Streams + LinkedHashMap] top 5 used parts
        Map<String, Integer> used = new HashMap<>();          // wrapper class Integer
        for (String[] row : usage) used.merge(row[1], Integer.parseInt(row[2]), Integer::sum);
        Map<String, Integer> top = used.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(5)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
        System.out.println("Top used parts: " + top);

        // [Streams] map + distinct
        System.out.println("Devices serviced: " + jobs.stream()
                .map(RepairJob::getDevice).distinct().collect(Collectors.toList()));

        // [TreeMap + TreeSet] automatically sorted
        TreeMap<Integer, List<String>> byStock = new TreeMap<>();
        for (Part p : parts) byStock.computeIfAbsent(p.getQuantity(), k -> new ArrayList<>()).add(p.getId());
        System.out.println("Parts by stock level: " + byStock);
        System.out.println("Parts ever used: " + new TreeSet<>(used.keySet()));

        // [Multi-dimensional arrays] job x part matrix
        List<String> jobIds = jobs.stream().map(RepairJob::getId).collect(Collectors.toList());
        List<String> partIds = parts.stream().map(Part::getId).collect(Collectors.toList());
        int[][] matrix = new int[jobIds.size()][partIds.size()];
        for (String[] row : usage)
            matrix[jobIds.indexOf(row[0])][partIds.indexOf(row[1])] = Integer.parseInt(row[2]);
        System.out.println("Matrix columns: " + partIds);
        for (int i = 0; i < matrix.length; i++)
            System.out.println(jobIds.get(i) + " " + Arrays.toString(matrix[i]));
    }

    // [Strings] StringBuffer receipt
    // Generates a receipt containing the details of a repair job.
    static void receipt(Database db, String jobId) throws SQLException {
        RepairJob job = db.job(jobId);
        StringBuffer out = new StringBuffer("\n===== REPAIR RECEIPT =====\n");
        out.append("Job: ").append(job.getId()).append("\nDevice: ").append(job.getDevice())
           .append("\nIssue: ").append(job.getIssue())
           .append("\nStatus: ").append(db.status(jobId)).append("\nParts used:\n");
        for (String[] row : db.usageRows())
            if (row[0].equals(jobId)) out.append("  ").append(row[1]).append(" x ").append(row[2]).append('\n');
        System.out.println(out);
    }

    // [Files] StreamTokenizer: file of "PARTID QUANTITY" pairs, e.g. P201 10
    // Reads part IDs and quantities from a file to update inventory stock.
    static void batchRestock(Database db, String path) throws IOException, SQLException {
        try (Reader reader = new FileReader(path, StandardCharsets.UTF_8)) {
            StreamTokenizer t = new StreamTokenizer(reader);
            t.resetSyntax();                                  // read IDs like P-1 as whole words
            t.wordChars(33, 255);
            t.whitespaceChars(0, 32);
            while (t.nextToken() != StreamTokenizer.TT_EOF) {
                String id = t.sval;
                if (t.nextToken() == StreamTokenizer.TT_EOF) throw new ShopException("Missing quantity for " + id);
                db.restock(id, Integer.parseInt(t.sval));     // each line is saved separately
                System.out.println("Restocked " + id);
            }
        }
    }

    // [Iterator] safe removal while traversing
    // Displays parts whose stock quantity is at or below the given threshold.
    static void reorderList(Database db, int threshold) throws SQLException {
        List<Part> parts = db.parts();
        for (Iterator<Part> it = parts.iterator(); it.hasNext(); )
            if (it.next().getQuantity() > threshold) it.remove();
        parts.forEach(p -> System.out.println("Reorder: " + p.description()));
    }
}