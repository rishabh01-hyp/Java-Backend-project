import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

final class WorkshopReports {
    static boolean pending(Database.JobCard card) {
        return Database.isOpen(card.status()) || card.status().equals("READY");
    }

    static void daily(Database db, LocalDate date) throws SQLException {
        List<List<String>> rows = new ArrayList<>();
        for (Database.JobCard card : db.jobs()) {
            if (date.equals(card.booked())) rows.add(dailyRow(card, "Booked"));
            if (date.equals(card.pickedUp())) rows.add(dailyRow(card, "Picked up"));
        }
        if (rows.isEmpty()) System.out.println("No recorded bookings or pickups on " + date + ".");
        else Terminal.table(List.of("Event on " + date, "Job ID", "Vehicle", "Current status"), rows);
    }

    private static List<String> dailyRow(Database.JobCard card, String event) {
        return List.of(event, card.job().getId(), card.job().getDevice(), Main.statusLabel(card.status()));
    }

    static void pendingJobs(Database db, LocalDate today) throws SQLException {
        List<List<String>> rows = db.jobs().stream().filter(WorkshopReports::pending)
                .sorted(Comparator.comparing(Database.JobCard::booked, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(c -> List.of(c.job().getId(), c.job().getDevice(), Main.statusLabel(c.status()),
                        c.booked() == null ? "Unknown" : Long.toString(ChronoUnit.DAYS.between(c.booked(), today))))
                .toList();
        if (rows.isEmpty()) System.out.println("No pending jobs.");
        else Terminal.table(List.of("Job ID", "Vehicle", "Status", "Days pending"), rows);
    }

    static void monthly(Database db, YearMonth month) throws SQLException {
        Map<String, List<Database.Usage>> parts = db.usage(null).stream().collect(Collectors.groupingBy(Database.Usage::job));
        BigDecimal revenue = BigDecimal.ZERO.setScale(2);
        int billed = 0, missingCharges = 0, missingDate = 0;
        for (Database.JobCard card : db.jobs()) {
            if (!card.status().equals("DELIVERED")) continue;
            if (card.pickedUp() == null) { missingDate++; continue; }
            if (!YearMonth.from(card.pickedUp()).equals(month)) continue;
            BigDecimal total = Billing.total(card.labour(), parts.getOrDefault(card.job().getId(), List.of()));
            if (total == null) { missingCharges++; continue; }
            revenue = revenue.add(total);
            billed++;
        }
        Terminal.panel("Monthly billed revenue: " + month, List.of("Total: " + Money.display(revenue),
                "Complete bills picked up this month: " + billed,
                "Pickups this month excluded (missing charges): " + missingCharges,
                "Historical pickups excluded (no recorded date): " + missingDate,
                "Based on pickup dates, not payments received."));
    }

    static void workload(Database db) throws SQLException {
        List<Database.JobCard> jobs = db.jobs();
        List<List<String>> rows = new ArrayList<>();
        for (Database.Mechanic mechanic : db.mechanics()) {
            rows.add(workloadRow(mechanic.id(), mechanic.name(), jobs));
        }
        rows.add(workloadRow(null, "Unassigned", jobs));
        Terminal.table(List.of("ID", "Mechanic", "Waiting", "In service", "Ready", "Picked up", "Cancelled"), rows);
    }

    private static List<String> workloadRow(String id, String name, List<Database.JobCard> jobs) {
        Map<String, Long> counts = jobs.stream().filter(job -> Objects.equals(id, job.mechanicId()))
                .collect(Collectors.groupingBy(Database.JobCard::status, Collectors.counting()));
        List<String> row = new ArrayList<>(List.of(Objects.toString(id, "-"), name));
        for (String status : List.of("RECEIVED", "IN_REPAIR", "READY", "DELIVERED", "CANCELLED")) {
            row.add(counts.getOrDefault(status, 0L).toString());
        }
        return row;
    }
}
