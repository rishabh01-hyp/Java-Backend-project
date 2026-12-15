import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

/** Terminal entry point. Main handles prompts; Database owns persistence. */
public class Main {
    private final java.io.Console console = System.console();
    private final Scanner input = console == null ? new Scanner(System.in) : null;
    private final Database db;
    private final AutoBackup backup;
    private Accounts.Role role;

    Main(Database db) {
        this.db = db;
        this.backup = new AutoBackup(db);
    }

    public static void main(String[] args) {
        System.out.print(Terminal.banner());
        try (Database db = new Database()) {
            new Main(db).run();
        } catch (SQLException | IllegalArgumentException e) {
            System.err.println("Could not start the repair shop: " + e.getMessage());
            System.exit(1);
        } catch (NoSuchElementException e) {
            System.out.println("Input ended. Saved changes are kept.");
        }
    }

    private void run() throws SQLException {
        if (!signIn()) return;
        try {
            if (admin()) {
                menu("Repair Shop Main Menu - Admin", "Exit",
                        option("Service jobs", this::jobs),
                        option("Spare parts", this::inventory),
                        option("View or save a job bill", () -> bill(id("Job ID: "), true)),
                        option("Vehicle job history", this::vehicleHistory),
                        option("Low-stock alerts", this::lowStock),
                        option("Daily activity and pending jobs", this::activity),
                        option("Monthly billed revenue", this::monthlyRevenue),
                        option("Mechanics and accounts", this::manageStaff),
                        option("Workshop summary, CSV and tools", this::reports));
            } else {
                menu("Repair Shop Main Menu - Mechanic", "Exit", option("Service jobs", this::jobs));
            }
            System.out.println("Goodbye.");
        } finally {
            backup.stop();
        }
    }

    private boolean admin() { return role == Accounts.Role.ADMIN; }

    private boolean signIn() throws SQLException {
        if (!db.hasAccounts()) {
            System.out.println("First launch: create a shop admin account to manage stock, prices, and staff.");
            System.out.println("Mechanic accounts are only needed if staff should update jobs without admin access.");
            createAccount(Accounts.Role.ADMIN);
        }
        for (int tries = 0; tries < 3; tries++) {
            String username = text("Shop username (Enter to exit): ");
            if (username.isEmpty()) return false;
            char[] password = password("Shop password: ");
            try {
                Accounts.Account account = db.account(username);
                if (account != null && Accounts.matches(account, password)) {
                    role = account.role();
                    return true;
                }
            } finally {
                Arrays.fill(password, '\0');
            }
            System.out.println("Invalid username or password.");
        }
        return false;
    }

    private void createAccount(Accounts.Role newRole) throws SQLException {
        String username = id("New shop username: ");
        char[] password = password("New shop password (12-128 characters): ");
        try {
            db.addAccount(Accounts.create(username, newRole, password));
            System.out.println("Shop account created.");
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void manageStaff() {
        menu("Mechanics and accounts", "Back", option("Add a mechanic to the roster", () -> {
            db.addMechanic(id("Mechanic ID: "), text("Mechanic name: "));
            System.out.println("Mechanic saved.");
        }), option("Mechanic workload", () -> WorkshopReports.workload(db)),
                option("Create a mechanic login", () -> createAccount(Accounts.Role.MECHANIC)),
                option("Create an admin login", () -> createAccount(Accounts.Role.ADMIN)));
    }

    private void jobs() {
        if (admin()) {
            menu("Service jobs", "Back", option("Book a service job", this::createJob),
                    option("Find and open a job", this::findJobs), option("Delete a job", this::deleteJob));
        } else {
            menu("Service jobs", "Back", option("Find and open a job", this::findJobs));
        }
    }

    private void createJob() throws SQLException {
        String id = id("Job ID: ");
        String vehicle = text("Vehicle make and model: ");
        String registration = text("Registration number (optional): ");
        String customer = text("Customer name (optional): ");
        String phone = text("Customer phone (optional): ");
        BigDecimal labour = money("Labour charge: ");
        List<String> tasks = new ArrayList<>();
        tasks.add(Entity.required(text("Reported issue or service needed: ")));
        for (String task; !(task = text("Another item? (Enter to save): ")).isEmpty();) tasks.add(task);
        db.addJob(new RepairJob(id, vehicle, tasks.get(0)), registration.isEmpty() ? null : RepairJob.registration(registration),
                customer, phone, labour, tasks);
        showJob(id);
    }

    private void findJobs() throws SQLException {
        String query = text("Search jobs (Enter to see all): ");
        List<Database.JobCard> cards = db.jobs().stream().filter(card -> {
            RepairJob job = card.job();
            String registration = Objects.toString(card.registration(), "");
            String plateQuery = query.replaceAll("[\\s-]+", "");
            return matches(query, job.getId(), job.getDevice(), registration, card.customer(), card.phone(), job.getIssue())
                    || (!plateQuery.isEmpty() && registration.equalsIgnoreCase(plateQuery));
        }).toList();
        if (cards.isEmpty()) {
            System.out.println("No jobs found. Choose Book a service job to add one.");
            return;
        }
        showJobs(cards);
        String id = text("Job ID to open (Enter to go back): ");
        if (!id.isEmpty()) openJob(Entity.validId(id));
    }

    private static void showJobs(List<Database.JobCard> cards) {
        Terminal.table(List.of("Job ID", "Vehicle", "Registration", "Booked", "Pickup", "Status"), cards.stream()
                .map(c -> List.of(c.job().getId(), c.job().getDevice(), Objects.toString(c.registration(), "-"),
                        Objects.toString(c.booked(), "-"), Objects.toString(c.pickedUp(), "-"), statusLabel(c.status())))
                .toList());
    }

    private void vehicleHistory() throws SQLException {
        String registration = RepairJob.registration(text("Registration number: "));
        List<Database.JobCard> cards = db.history(registration);
        if (cards.isEmpty()) {
            System.out.println("No jobs recorded under " + registration + ".");
            return;
        }
        showJobs(cards);
        String id = text("Listed job ID to open (Enter to go back): ");
        if (id.isEmpty()) return;
        if (cards.stream().noneMatch(c -> c.job().getId().equals(id))) throw new ShopException("That job isn't listed for this vehicle.");
        openJob(id);
    }

    private void openJob(String id) throws SQLException {
        showJob(id);
        while (true) {
            Database.JobCard card = db.job(id);
            String status = card.status();
            List<Option> options = new ArrayList<>();
            options.add(option("Show job details", () -> showJob(id)));
            options.add(option("Show itemized bill" + (admin() ? " / save to file" : ""), () -> bill(id, admin())));
            if (admin()) {
                options.add(option("Edit customer or vehicle details", () -> editJob(card)));
                if (Database.isOpen(status) || status.equals("READY")) {
                    options.add(option("Update labour charge", () -> db.setLabour(id, money("Labour charge: "))));
                }
                if (Database.isOpen(status)) options.add(option("Assign or unassign mechanic", () -> assignMechanic(id)));
            }
            if (Database.isOpen(status)) {
                options.add(option("Add a service item", () -> {
                    db.addTask(id, text("Issue or work needed: "));
                    showJob(id);
                }));
                options.add(option("Mark a service item done or pending", () -> {
                    List<Database.Task> tasks = db.tasks(id);
                    if (tasks.isEmpty()) throw new ShopException("There are no service items on this job.");
                    db.toggleTask(id, checklistItem(tasks, number("Service item number: ")).number());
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
                        if (status.equals("READY")) bill(id, false);
                    }
                }));
                if (admin()) options.add(option("Cancel this job", () -> {
                    if (confirm("Cancel this job? Parts already used won't go back into stock.")) {
                        db.cancelJob(id);
                        showJob(id);
                    }
                }));
            }
            if (!choose("Job " + id + " - " + statusLabel(status), "Back", options)) return;
        }
    }

    static Database.Task checklistItem(List<Database.Task> tasks, int displayNumber) {
        if (displayNumber < 1 || displayNumber > tasks.size()) throw new ShopException("That service item number isn't on this job.");
        return tasks.get(displayNumber - 1);
    }

    private void editJob(Database.JobCard card) throws SQLException {
        String vehicle = text("Vehicle make and model (Enter to keep): ");
        String registration = text("Registration (Enter to keep, - to clear): ");
        String customer = text("Customer name (Enter to keep, - to clear): ");
        String phone = text("Customer phone (Enter to keep, - to clear): ");
        db.editJob(card.job().getId(), vehicle.isEmpty() ? card.job().getDevice() : vehicle,
                registration.isEmpty() ? card.registration() : registration.equals("-") ? null : RepairJob.registration(registration),
                optionalEdit(customer, card.customer()), optionalEdit(phone, card.phone()));
        showJob(card.job().getId());
    }

    private static String optionalEdit(String value, String old) {
        return value.isEmpty() ? old : value.equals("-") ? "" : value;
    }

    private void assignMechanic(String id) throws SQLException {
        List<Database.Mechanic> mechanics = db.mechanics();
        if (mechanics.isEmpty()) System.out.println("No mechanics on the roster. Add one in Mechanics and accounts.");
        else Terminal.table(List.of("Mechanic ID", "Name"), mechanics.stream().map(m -> List.of(m.id(), m.name())).toList());
        String mechanic = text("Mechanic ID (Enter to go back, - to unassign): ");
        if (mechanic.isEmpty()) return;
        db.assignMechanic(id, mechanic.equals("-") ? null : Entity.validId(mechanic));
        showJob(id);
    }

    private void bill(String id, boolean offerSave) throws SQLException, IOException {
        String title = "Service bill: " + id;
        List<String> lines = Billing.lines(db.job(id), db.usage(id));
        Terminal.panel(title, lines);
        if (offerSave) {
            String path = text("Save bill as a new text file (Enter to skip): ");
            if (!path.isEmpty()) {
                Files.write(Path.of(path), java.util.stream.Stream.concat(java.util.stream.Stream.of(title), lines.stream()).toList(),
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                System.out.println("Bill saved to " + path);
            }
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
        Database.StockChange stock = db.usePart(id, Entity.validId(part), number("How many did you use? "));
        System.out.println("Part added to job. Left in stock: " + stock.remaining());
        if (stock.low()) System.out.println("LOW STOCK: " + part + " is below its minimum of " + stock.minimum() + ".");
    }

    private void showJob(String id) throws SQLException {
        Database.JobCard card = db.job(id);
        List<String> details = new ArrayList<>();
        details.add("Vehicle: " + card.job().getDevice());
        details.add("Registration: " + Objects.toString(card.registration(), "Not recorded"));
        details.add("Booked: " + Objects.toString(card.booked(), "Not recorded"));
        details.add("Picked up: " + Objects.toString(card.pickedUp(), "Not recorded"));
        details.add("Mechanic: " + Objects.toString(card.mechanicName(), "Unassigned"));
        details.add("Labour: " + Money.display(card.labour()));
        details.add("Status: " + statusLabel(card.status()));
        if (!card.customer().isEmpty()) details.add("Customer: " + card.customer());
        if (!card.phone().isEmpty()) details.add("Phone: " + card.phone());
        List<Database.Task> tasks = db.tasks(id);
        String issue = card.job().getIssue();
        details.add("");
        if (tasks.stream().noneMatch(t -> t.description().equals(issue))) details.add("Reported issue: " + issue);
        if (!tasks.isEmpty()) {
            details.add("Service checklist");
            for (int i = 0; i < tasks.size(); i++) {
                Database.Task t = tasks.get(i);
                details.add("  " + (i + 1) + ". " + t.description() + (t.done() ? " (done)" : " (pending)"));
            }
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
            db.addParts(List.of(new Part(id("New part ID: "), text("Part name: "), number("How many are in stock? "),
                    money("Unit price: "), number("Minimum stock level: "))));
            System.out.println("Part saved.");
        }), option("Edit part name, price or minimum stock", () -> {
            Part part = db.part(id("Part ID: "));
            showStock(List.of(part));
            String name = text("New name (Enter to keep): ");
            String price = text("New unit price (Enter to keep): ");
            String minimum = text("New minimum stock (Enter to keep): ");
            db.editPart(new Part(part.getId(), name.isEmpty() ? part.getName() : name, part.getQuantity(),
                    price.isEmpty() ? part.getUnitPrice() : Money.parse(price),
                    minimum.isEmpty() ? part.getMinimum() : Integer.parseInt(minimum)));
            System.out.println("Part updated. Previous usage prices are unchanged.");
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

    private void lowStock() throws SQLException, IOException {
        List<Part> parts = db.parts().stream().filter(Part::isLow)
                .sorted(Comparator.comparingInt(Part::getQuantity).thenComparing(Part::getId)).toList();
        if (parts.isEmpty()) {
            System.out.println("No parts are below their stock minimum.");
            return;
        }
        showStock(parts);
        export(inventoryRows(parts));
    }

    private void activity() {
        menu("Daily activity and pending jobs", "Back", option("Daily bookings and pickups", () -> {
            String date = text("Date YYYY-MM-DD (Enter for today): ");
            WorkshopReports.daily(db, date.isEmpty() ? LocalDate.now() : LocalDate.parse(date));
        }), option("Pending jobs by age", () -> WorkshopReports.pendingJobs(db, LocalDate.now())));
    }

    private void monthlyRevenue() throws SQLException {
        String month = text("Month YYYY-MM (Enter for this month): ");
        WorkshopReports.monthly(db, month.isEmpty() ? YearMonth.now() : YearMonth.parse(month));
    }

    private void reports() {
        menu("Workshop summary, CSV and tools", "Back", option("Workshop summary", () -> {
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
        }), option("Parts used on jobs", () -> {
            List<Database.Usage> usage = db.usage(null);
            if (usage.isEmpty()) System.out.println("No parts used yet.");
            else Terminal.table(List.of("Job ID", "Part ID", "Part name", "Used", "Unit price"), usage.stream()
                    .map(u -> List.of(u.job(), u.part(), u.name(), Long.toString(u.quantity()), Money.display(u.unitPrice()))).toList());
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[]{"job_id", "part_id", "quantity", "unit_price"});
            usage.forEach(u -> rows.add(new String[]{u.job(), u.part(), Long.toString(u.quantity()), Objects.toString(u.unitPrice(), "")}));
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
        if (rows.isEmpty()) throw new ShopException("Stock file is empty.");
        String[] header = rows.remove(0);
        boolean legacy = Arrays.equals(header, new String[]{"id", "name", "quantity"});
        if (!legacy && !Arrays.equals(header, new String[]{"id", "name", "quantity", "unit_price", "minimum_stock"})) {
            throw new ShopException("Expected header: id,name,quantity,unit_price,minimum_stock (or the older three-column format).");
        }
        List<Part> parts = new ArrayList<>();
        for (String[] row : rows) {
            if (row.length != header.length) throw new ShopException("Each row must match the header column count.");
            parts.add(new Part(row[0], row[1], Integer.parseInt(row[2].trim()),
                    legacy || row[3].isBlank() ? null : Money.parse(row[3].trim()),
                    legacy ? 0 : Integer.parseInt(row[4].trim())));
        }
        db.addParts(parts);
        System.out.println("Imported " + parts.size() + " parts.");
    }

    static List<String[]> inventoryRows(List<Part> parts) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"id", "name", "quantity", "unit_price", "minimum_stock"});
        parts.forEach(p -> rows.add(new String[]{p.getId(), p.getName(), String.valueOf(p.getQuantity()),
                Objects.toString(p.getUnitPrice(), ""), Integer.toString(p.getMinimum())}));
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
        else Terminal.table(List.of("Part ID", "Part name", "In stock", "Unit price", "Minimum"), parts.stream()
                .map(p -> List.of(p.getId(), p.getName(), p.getQuantity() + (p.isLow() ? " (LOW)" : ""),
                        Money.display(p.getUnitPrice()), Integer.toString(p.getMinimum()))).toList());
    }

    private String line(String prompt) {
        if (console != null) {
            String value = console.readLine("%s", prompt);
            if (value == null) throw new NoSuchElementException();
            return value;
        }
        System.out.print(prompt);
        return input.nextLine();
    }

    private char[] password(String prompt) {
        if (console == null) return line(prompt).toCharArray();
        char[] result = console.readPassword("%s", prompt);
        if (result == null) throw new NoSuchElementException();
        return result;
    }

    private String text(String prompt) { return line(prompt).trim(); }
    private BigDecimal money(String prompt) { return Money.parse(text(prompt)); }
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
        } catch (DateTimeException e) {
            System.out.println("Enter a valid date (YYYY-MM-DD) or month (YYYY-MM), as requested.");
        } catch (SQLException | IOException | IllegalArgumentException e) {
            System.out.println("Could not do that: " + e.getMessage());
        }
        return true;
    }
}
