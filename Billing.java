import java.math.BigDecimal;
import java.util.*;

final class Billing {
    static BigDecimal total(BigDecimal labour, List<Database.Usage> parts) {
        if (labour == null) return null;
        BigDecimal total = labour;
        for (Database.Usage part : parts) {
            BigDecimal subtotal = part.subtotal();
            if (subtotal == null) return null;
            total = total.add(subtotal);
        }
        return total;
    }

    static List<String> lines(Database.JobCard card, List<Database.Usage> parts) {
        List<String> lines = new ArrayList<>();
        lines.add(switch (card.status()) {
            case "DELIVERED" -> "Final bill";
            case "CANCELLED" -> "Cancelled job - charges not counted as revenue";
            default -> "Provisional bill - job not yet picked up";
        });
        lines.add("Vehicle: " + card.job().getDevice());
        lines.add("Registration: " + Objects.toString(card.registration(), "Not recorded"));
        lines.add("Booked: " + Objects.toString(card.booked(), "Not recorded"));
        lines.add("Picked up: " + Objects.toString(card.pickedUp(), "Not recorded"));
        if (!card.customer().isEmpty()) lines.add("Customer: " + card.customer());
        for (Database.Usage part : parts) {
            lines.add(part.name() + " (" + part.part() + "): " + part.quantity() + " x "
                    + Money.display(part.unitPrice()) + " = " + Money.display(part.subtotal()));
        }
        if (parts.isEmpty()) lines.add("No parts used.");
        lines.add("Labour: " + Money.display(card.labour()));
        BigDecimal total = total(card.labour(), parts);
        lines.add(total == null ? "TOTAL: Unavailable (historical charges missing)" : "TOTAL: " + Money.display(total));
        return lines;
    }
}
