import java.io.IOException;
import java.sql.SQLException;
import java.util.*;

/** Terminal entry point. Main handles prompts; Database owns persistence. */
public class Main {
    private final Scanner input = new Scanner(System.in);
    private final Database db;
    private final AutoBackup backup;

    Main(Database db) {
        this.db = db;
        this.backup = new AutoBackup(db);
    }

    public static void main(String[] args) {
        try (Database db = new Database()) {
            new Main(db).run();
        } catch (SQLException | IllegalArgumentException e) {
            System.err.println("Could not open the shop database: " + e.getMessage());
            System.err.println("Check that MySQL is running and your login is correct.");
            System.exit(1);
        } catch (NoSuchElementException e) {
            System.out.println("Input ended. Saved changes are kept.");
        }
    }

    private void run() {
        try {
            menu("Repair shop", "Exit", option("Jobs", this::jobs), option("Parts", this::inventory),
                    option("Reports and files", this::reports));
            System.out.println("Goodbye.");
        } finally {
            backup.stop();
        }
    }

    private void jobs() {
        menu("Jobs", "Back", option("New job", this::createJob),
                option("Find and open a job", this::findJobs), option("Delete a job", this::deleteJob));
    }

    private void createJob() throws SQLException {
        String id = id("Job ID: ");
        String device = text("What needs repair? ");
        String customer = text("Customer name (optional): ");
        String phone = text("Customer phone (optional): ");
        List<String> tasks = new ArrayList<>();
        tasks.add(Entity.required(text("What's wrong? ")));
        for (String task; !(task = text("Another problem? (Enter to save): ")).isEmpty();) tasks.add(task);
        db.addJob(new RepairJob(id, device, tasks.get(0)), customer, phone, tasks);
        showJob(id);
    }

    private void findJobs() throws SQLException {
        String query = text("Search jobs (Enter to see all): ");
        List<Database.JobCard> cards = db.jobs().stream().filter(card -> {
            RepairJob job = card.job();
            return matches(query, job.getId(), job.getDevice(), card.customer(), card.phone(), job.getIssue());
        }).toList();
        if (cards.isEmpty()) {
            System.out.println("No jobs found. To add one, choose New job.");
            return;
        }
        cards.forEach(c -> System.out.println(c.job().description() + " | " + statusLabel(c.status())));
        String id = text("Job ID to open (Enter to go back): ");
        if (!id.isEmpty()) openJob(Entity.validId(id));
    }

    private void openJob(String id) throws SQLException {
        showJob(id);
        while (true) {
            String status = db.job(id).status();
            List<Option> options = new ArrayList<>();
            options.add(option("Show job details", () -> showJob(id)));
            if (Database.isOpen(status)) {
                options.add(option("Add a problem", () -> {
                    db.addTask(id, text("Problem: "));
                    showJob(id);
                }));
                options.add(option("Mark a problem fixed or not fixed", () -> {
                    db.toggleTask(id, Long.parseLong(text("Problem number shown on the job: ")));
                    showJob(id);
                }));
                options.add(option("Add a part used", () -> usePart(id)));
            }
            String next = nextAction(status);
            if (next != null) {
                options.add(option(next, () -> {
                    if (!status.equals("READY") || confirm("Has the customer picked it up?")) {
                        db.advanceJob(id);
                        showJob(id);
                    }
                }));
                options.add(option("Cancel this job", () -> {
                    if (confirm("Cancel this job? Parts already used won't go back into stock.")) {
                        db.cancelJob(id);
                        showJob(id);
                    }
                }));
            }
            if (!choose("Job " + id + " - " + statusLabel(status), "Back", options)) return;
        }
    }

    static String nextAction(String status) {
        return switch (status) {
            case "RECEIVED" -> "Start repair";
            case "IN_REPAIR" -> "Mark ready for pickup";
            case "READY" -> "Mark picked up";
            default -> null;
        };
    }

    private void usePart(String id) throws SQLException {
        List<Part> parts = db.parts().stream().filter(part -> part.getQuantity() > 0).toList();
        if (parts.isEmpty()) {
            System.out.println("No parts in stock. Go to Parts to add or restock them.");
            return;
        }
        showStock(parts);
        String part = text("Part ID from the list (Enter to go back): ");
        if (part.isEmpty()) return;
        int remaining = db.usePart(id, Entity.validId(part), number("How many did you use? "));
        System.out.println("Part added to job. Left in stock: " + remaining);
    }

    private void showJob(String id) throws SQLException {
        Database.JobCard card = db.job(id);
        System.out.println("\n=== " + id + " | " + card.job().getDevice() + " | " + statusLabel(card.status()) + " ===");
        if (!card.customer().isEmpty()) System.out.println("Customer: " + card.customer());
        if (!card.phone().isEmpty()) System.out.println("Phone: " + card.phone());
        List<Database.Task> tasks = db.tasks(id);
        String issue = card.job().getIssue();
        if (tasks.stream().noneMatch(t -> t.description().equals(issue))) System.out.println("Reported problem: " + issue);
        if (!tasks.isEmpty()) {
            System.out.println("Problems:");
            tasks.forEach(t -> System.out.println(t.number() + ". " + t.description() + (t.done() ? " (fixed)" : " (not fixed)")));
        }
        List<Database.Usage> usage = db.usage(id);
        if (usage.isEmpty()) System.out.println("No parts used yet.");
        else {
            System.out.println("Parts used:");
            usage.forEach(u -> System.out.println(u.part() + " | " + u.name() + " x" + u.quantity()));
        }
    }

    private void deleteJob() throws SQLException {
        String id = id("Job ID: ");
        showJob(id);
        if (confirm("Permanently delete " + id + "?")) {
            db.deleteJob(id);
            System.out.println("Job deleted.");
        }
    }

    private void inventory() {
        menu("Parts", "Back", option("See all parts", () -> {
            String query = text("Search parts (Enter to see all): ");
            showStock(db.parts().stream().filter(p -> matches(query, p.getId(), p.getName())).toList());
        }), option("Add a new part", () -> {
            db.addParts(List.of(new Part(id("New part ID: "), text("Part name: "), number("How many are in stock? "))));
            System.out.println("Part saved.");
        }), option("Add stock to an existing part", () -> {
            db.restock(id("Part ID: "), number("How many did you receive? "));
            System.out.println("Stock updated.");
        }), option("Delete a part", () -> {
            String id = id("Part ID: ");
            if (confirm("Permanently delete " + id + " and its remaining stock?")) {
                db.deletePart(id);
                System.out.println("Part deleted.");
            }
        }));
    }

    private void reports() {
        menu("Reports and files", "Back", option("Shop summary", () -> {
            List<Database.JobCard> jobs = db.jobs();
            List<Part> parts = db.parts();
            System.out.println("Awaiting repair: " + count(jobs, "RECEIVED") + " | In repair: " + count(jobs, "IN_REPAIR")
                    + " | Ready for pickup: " + count(jobs, "READY"));
            System.out.println("Picked up: " + count(jobs, "DELIVERED") + " | Cancelled: " + count(jobs, "CANCELLED"));
            System.out.println("Stock units: " + parts.stream().mapToLong(Part::getQuantity).sum()
                    + " | Out-of-stock parts: " + parts.stream().filter(p -> p.getQuantity() == 0).count());
        }), option("Parts running low", () -> {
            int limit = Entity.nonnegative(number("Show parts with this many or fewer left: "));
            List<Part> parts = db.parts().stream().filter(p -> p.getQuantity() <= limit)
                    .sorted(Comparator.comparingInt(Part::getQuantity).thenComparing(Part::getId)).toList();
            showStock(parts);
            export(inventoryRows(parts));
        }), option("Parts used on jobs", () -> {
            List<Database.Usage> usage = db.usage(null);
            printRows(usage.stream().map(u -> u.job() + " | " + u.part() + " | " + u.name() + " | " + u.quantity()).toList());
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[]{"job_id", "part_id", "quantity"});
            usage.forEach(u -> rows.add(new String[]{u.job(), u.part(), Long.toString(u.quantity())}));
            export(rows);
        }), option("Stock files (CSV)", () -> menu("Stock files", "Back",
                option("Import parts from a file", this::importParts),
                option("Save stock to a file", () -> export(inventoryRows(db.parts()))))),
                option("More tools", this::tools));
    }

    private void tools() {
        menu("More tools", "Back", option("See waiting jobs (urgent first)", () -> Features.nextJob(db)),
                option("Mark a waiting job urgent", () -> {
                    db.markUrgent(id("Job ID: "));
                    System.out.println("Job marked urgent.");
                }), option("Show repair summary", () -> Features.receipt(db, id("Job ID: "))),
                option("See stock and usage statistics", () -> Features.analytics(db)),
                option("Add stock from a text file", () -> Features.batchRestock(db, text("File path: "))),
                option("Turn automatic stock backups on/off", backup::toggle));
    }

    private void importParts() throws IOException, SQLException {
        List<String[]> rows = Csv.read(text("Import file: "));
        if (rows.isEmpty() || !Arrays.equals(rows.remove(0), new String[]{"id", "name", "quantity"})) {
            throw new ShopException("Expected header: id,name,quantity");
        }
        List<Part> parts = new ArrayList<>();
        for (String[] row : rows) {
            if (row.length != 3) throw new ShopException("Each row needs three columns.");
            parts.add(new Part(row[0], row[1], Integer.parseInt(row[2].trim())));
        }
        db.addParts(parts);
        System.out.println("Imported " + parts.size() + " parts.");
    }

    static List<String[]> inventoryRows(List<Part> parts) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"id", "name", "quantity"});
        parts.forEach(p -> rows.add(new String[]{p.getId(), p.getName(), String.valueOf(p.getQuantity())}));
        return rows;
    }

    private void export(List<String[]> rows) throws IOException {
        String path = text("Save to file (Enter to skip): ");
        if (!path.isEmpty() && (!java.nio.file.Files.exists(java.nio.file.Path.of(path)) || confirm("Replace " + path + "?"))) {
            Csv.write(path, rows);
        }
    }

    private static long count(List<Database.JobCard> jobs, String status) {
        return jobs.stream().filter(c -> c.status().equals(status)).count();
    }

    static boolean matches(String query, String... fields) {
        return String.join(" ", fields).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    static String statusLabel(String status) {
        return switch (status) {
            case "RECEIVED" -> "Waiting for repair";
            case "IN_REPAIR" -> "In repair";
            case "READY" -> "Ready for pickup";
            case "DELIVERED" -> "Picked up";
            case "CANCELLED" -> "Cancelled";
            default -> status;
        };
    }

    private static void showStock(List<Part> parts) {
        printRows(parts.stream().map(Part::description).toList());
    }

    private static void printRows(List<String> lines) {
        if (lines.isEmpty()) System.out.println("No records.");
        lines.forEach(System.out::println);
    }

    private String text(String prompt) { System.out.print(prompt); return input.nextLine().trim(); }
    private String id(String prompt) { return Entity.validId(text(prompt)); }
    private int number(String prompt) { return Integer.parseInt(text(prompt)); }
    private boolean confirm(String prompt) { return text(prompt + " [y/N]: ").equalsIgnoreCase("y"); }

    @FunctionalInterface private interface Action { void run() throws SQLException, IOException; }
    private record Option(String label, Action action) {}
    private static Option option(String label, Action action) { return new Option(label, action); }

    private void menu(String title, String back, Option... options) {
        List<Option> choices = List.of(options);
        while (choose(title, back, choices)) { /* Show the same menu after each action. */ }
    }

    private boolean choose(String title, String back, List<Option> choices) {
        System.out.println("\n" + title);
        for (int i = 0; i < choices.size(); i++) System.out.println((i + 1) + ". " + choices.get(i).label());
        System.out.println("0. " + back);
        try {
            int choice = number("Enter a number: ");
            if (choice == 0) return false;
            if (choice < 1 || choice > choices.size()) throw new ShopException("Pick a number from 0 to " + choices.size() + ".");
            choices.get(choice - 1).action().run();
        } catch (NumberFormatException e) {
            System.out.println("Please enter a whole number.");
        } catch (SQLException | IOException | IllegalArgumentException e) {
            System.out.println("Could not do that: " + e.getMessage());
        }
        return true;
    }
}
