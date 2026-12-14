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
        System.out.print(Terminal.banner());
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
            menu("Repair Shop Main Menu", "Exit", option("Service jobs", this::jobs), option("Spare parts", this::inventory),
                    option("Workshop reports and files", this::reports));
            System.out.println("Goodbye.");
        } finally {
            backup.stop();
        }
    }

    private void jobs() {
        menu("Service jobs", "Back", option("Book a service job", this::createJob),
                option("Find and open a job", this::findJobs), option("Delete a job", this::deleteJob));
    }

    private void createJob() throws SQLException {
        String id = id("Job ID: ");
        String vehicle = text("Vehicle (bike/car make, model, and plate if known): ");
        String customer = text("Customer name (optional): ");
        String phone = text("Customer phone (optional): ");
        List<String> tasks = new ArrayList<>();
        tasks.add(Entity.required(text("Reported issue or service needed: ")));
        for (String task; !(task = text("Another item? (Enter to save): ")).isEmpty();) tasks.add(task);
        db.addJob(new RepairJob(id, vehicle, tasks.get(0)), customer, phone, tasks);
        showJob(id);
    }

    private void findJobs() throws SQLException {
        String query = text("Search jobs (Enter to see all): ");
        List<Database.JobCard> cards = db.jobs().stream().filter(card -> {
            RepairJob job = card.job();
            return matches(query, job.getId(), job.getDevice(), card.customer(), card.phone(), job.getIssue());
        }).toList();
        if (cards.isEmpty()) {
            System.out.println("No jobs found. Choose Book a service job to add one.");
            return;
        }
        Terminal.table(List.of("Job ID", "Vehicle", "Service item", "Status"), cards.stream()
                .map(c -> List.of(c.job().getId(), c.job().getDevice(), c.job().getIssue(), statusLabel(c.status())))
                .toList());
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
                options.add(option("Add a service item", () -> {
                    db.addTask(id, text("Issue or work needed: "));
                    showJob(id);
                }));
                options.add(option("Mark a service item done or pending", () -> {
                    db.toggleTask(id, Long.parseLong(text("Service item number: ")));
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
            case "RECEIVED" -> "Start service";
            case "IN_REPAIR" -> "Mark ready for pickup";
            case "READY" -> "Mark picked up";
            default -> null;
        };
    }

    private void usePart(String id) throws SQLException {
        List<Part> parts = db.parts().stream().filter(part -> part.getQuantity() > 0).toList();
        if (parts.isEmpty()) {
            System.out.println("No parts in stock. Go to Spare parts to add or restock them.");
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
        List<String> details = new ArrayList<>();
        details.add("Vehicle: " + card.job().getDevice());
        details.add("Status: " + statusLabel(card.status()));
        if (!card.customer().isEmpty()) details.add("Customer: " + card.customer());
        if (!card.phone().isEmpty()) details.add("Phone: " + card.phone());
        List<Database.Task> tasks = db.tasks(id);
        String issue = card.job().getIssue();
        details.add("");
        if (tasks.stream().noneMatch(t -> t.description().equals(issue))) details.add("Reported issue: " + issue);
        if (!tasks.isEmpty()) {
            details.add("Service checklist");
            tasks.forEach(t -> details.add("  " + t.number() + ". " + t.description() + (t.done() ? " (done)" : " (pending)")));
        }
        List<Database.Usage> usage = db.usage(id);
        details.add("");
        if (usage.isEmpty()) details.add("No parts used yet.");
        else {
            details.add("Parts used");
            usage.forEach(u -> details.add("  " + u.name() + " (" + u.part() + ") x" + u.quantity()));
        }
        Terminal.panel("Service job card: " + id, details);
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
        menu("Spare parts", "Back", option("See all parts", () -> {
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
        menu("Workshop reports and files", "Back", option("Workshop summary", () -> {
            List<Database.JobCard> jobs = db.jobs();
            List<Part> parts = db.parts();
            Terminal.table(List.of("Workshop summary", "Count"), List.of(
                    List.of(statusLabel("RECEIVED"), Long.toString(count(jobs, "RECEIVED"))),
                    List.of(statusLabel("IN_REPAIR"), Long.toString(count(jobs, "IN_REPAIR"))),
                    List.of("Ready for pickup", Long.toString(count(jobs, "READY"))),
                    List.of("Picked up", Long.toString(count(jobs, "DELIVERED"))),
                    List.of("Cancelled", Long.toString(count(jobs, "CANCELLED"))),
                    List.of("Stock units", Long.toString(parts.stream().mapToLong(Part::getQuantity).sum())),
                    List.of("Out-of-stock parts", Long.toString(parts.stream().filter(p -> p.getQuantity() == 0).count()))));
        }), option("Parts running low", () -> {
            int limit = Entity.nonnegative(number("Show parts with this many or fewer left: "));
            List<Part> parts = db.parts().stream().filter(p -> p.getQuantity() <= limit)
                    .sorted(Comparator.comparingInt(Part::getQuantity).thenComparing(Part::getId)).toList();
            showStock(parts);
            export(inventoryRows(parts));
        }), option("Parts used on jobs", () -> {
            List<Database.Usage> usage = db.usage(null);
            if (usage.isEmpty()) System.out.println("No parts used yet.");
            else Terminal.table(List.of("Job ID", "Part ID", "Part name", "Used"), usage.stream()
                    .map(u -> List.of(u.job(), u.part(), u.name(), Long.toString(u.quantity()))).toList());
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
                }), option("Show vehicle service summary", () -> Features.receipt(db, id("Job ID: "))),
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
            case "RECEIVED" -> "Waiting for service";
            case "IN_REPAIR" -> "In service";
            case "READY" -> "Ready for pickup";
            case "DELIVERED" -> "Picked up";
            case "CANCELLED" -> "Cancelled";
            default -> status;
        };
    }

    private static void showStock(List<Part> parts) {
        if (parts.isEmpty()) System.out.println("No parts found.");
        else Terminal.table(List.of("Part ID", "Part name", "In stock"), parts.stream()
                .map(p -> List.of(p.getId(), p.getName(), Integer.toString(p.getQuantity()))).toList());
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
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < choices.size(); i++) lines.add((i + 1) + ". " + choices.get(i).label());
        lines.add("0. " + back);
        System.out.print(Terminal.menuText(title, lines));
        try {
            int choice = number("Enter your choice: ");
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
