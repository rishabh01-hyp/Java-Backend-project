import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;

/** Optional tools kept separate from the everyday repair menu. */
class AutoBackup {
    private static final Path FOLDER = Path.of("reports");
    private static final Path FILE = FOLDER.resolve("backup-inventory.csv");
    private final Database db;
    private Thread thread;

    AutoBackup(Database db) { this.db = db; }

    void toggle() {
        if (thread != null && thread.isAlive()) { stop(); return; }
        thread = new Thread(() -> {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    save();
                    Thread.sleep(60_000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (SQLException | IOException e) {
                System.out.println("Backup stopped: " + e.getMessage());
            }
        }, "auto-backup");
        thread.setDaemon(true);
        thread.start();
        System.out.println("Automatic backups on. Files go in " + FOLDER + ".");
    }

    void stop() {
        if (thread == null) return;
        thread.interrupt();
        boolean interrupted = false;
        while (thread.isAlive()) {
            try { thread.join(); }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
        thread = null;
        System.out.println("Automatic backups off.");
    }

    private void save() throws SQLException, IOException {
        Files.createDirectories(FOLDER);
        Csv.save(FILE.toString(), Main.inventoryRows(db.parts()));
        try (FileInputStream in = new FileInputStream(FILE.toFile());
             FileOutputStream out = new FileOutputStream(FILE + ".bak")) {
            in.transferTo(out);
        }
    }
}

class Features {
    static void nextJob(Database db) throws SQLException {
        Set<String> urgent = db.urgentJobs();
        Comparator<RepairJob> order = Comparator.comparing((RepairJob j) -> !urgent.contains(j.getId()))
                .thenComparing(RepairJob::getId);
        PriorityQueue<RepairJob> queue = new PriorityQueue<>(order);
        for (Database.JobCard card : db.jobs()) {
            if (card.status().equals("RECEIVED")) queue.add(card.job());
        }
        if (queue.isEmpty()) System.out.println("No vehicles waiting for service.");
        while (!queue.isEmpty()) {
            RepairJob job = queue.poll();
            System.out.println((urgent.contains(job.getId()) ? "[URGENT] " : "") + job.description());
        }
    }

    static void analytics(Database db) throws SQLException {
        List<Part> parts = db.parts();
        List<RepairJob> jobs = db.jobs().stream().map(Database.JobCard::job).toList();
        List<Database.Usage> usage = db.usage(null);
        Map<String, Long> used = new HashMap<>();
        usage.forEach(row -> used.merge(row.part(), row.quantity(), Long::sum));
        System.out.println("Total units in stock: " + parts.stream().mapToLong(Part::getQuantity).sum());
        System.out.println("Most-used parts:");
        used.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(5)
                .forEach(e -> System.out.println(e.getKey() + ": " + e.getValue()));
        System.out.println("Vehicles: " + jobs.stream().map(RepairJob::getDevice).distinct().toList());
        TreeMap<Integer, List<String>> byStock = new TreeMap<>();
        parts.forEach(p -> byStock.computeIfAbsent(p.getQuantity(), k -> new ArrayList<>()).add(p.getId()));
        System.out.println("Part IDs grouped by stock count: " + byStock);
        List<String> jobIds = jobs.stream().map(RepairJob::getId).toList();
        List<String> partIds = parts.stream().map(Part::getId).toList();
        if (jobIds.isEmpty() || partIds.isEmpty()) return;
        if ((long) jobIds.size() * partIds.size() > 1000) {
            System.out.println("Job-by-part table skipped. See Parts used on jobs instead.");
            return;
        }
        long[][] matrix = new long[jobIds.size()][partIds.size()];
        for (Database.Usage row : usage) {
            matrix[jobIds.indexOf(row.job())][partIds.indexOf(row.part())] += row.quantity();
        }
        System.out.println("Parts per job, in this order: " + partIds);
        for (int i = 0; i < matrix.length; i++) System.out.println(jobIds.get(i) + " " + Arrays.toString(matrix[i]));
    }

    static void receipt(Database db, String id) throws SQLException {
        Database.JobCard card = db.job(id);
        StringBuffer text = new StringBuffer("\nVehicle service summary (not an invoice)\n");
        text.append(card.job().description()).append('\n').append(Main.statusLabel(card.status())).append('\n');
        for (Database.Usage row : db.usage(id)) {
            text.append(row.name()).append(" x").append(row.quantity()).append('\n');
        }
        System.out.print(text);
    }

    static void batchRestock(Database db, String path) throws IOException, SQLException {
        try (Reader reader = new FileReader(path, StandardCharsets.UTF_8)) {
            StreamTokenizer tokens = new StreamTokenizer(reader);
            tokens.resetSyntax();
            tokens.wordChars(33, 255);
            tokens.whitespaceChars(0, 32);
            while (tokens.nextToken() != StreamTokenizer.TT_EOF) {
                String id = Entity.validId(tokens.sval);
                if (tokens.nextToken() == StreamTokenizer.TT_EOF) throw new ShopException("Missing quantity for " + id);
                db.restock(id, Integer.parseInt(tokens.sval));
                System.out.println("Restocked " + id);
            }
        }
    }
}
