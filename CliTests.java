/** Dependency-free checks: java -cp out CliTests. */
public class CliTests {
    private static int checks;
    static void check(boolean condition) {
        checks++;
        if (!condition) throw new AssertionError("Check " + checks + " failed");
    }
    static void rejects(Runnable operation) {
        boolean rejected = false;
        try { operation.run(); } catch (IllegalArgumentException e) { rejected = true; }
        check(rejected);
    }
    public static void main(String[] args) {
        check(Main.matches("battery", "P1", "Battery Pack"));
        check(Main.matches("NO POWER", "J1", "Phone", "No power"));
        check(Main.matches("", "J1", "Phone", "No power"));
        check(!Main.matches("screen", "J1", "Phone", "No power"));
        check(Database.isOpen("RECEIVED"));
        check(Database.isOpen("IN_REPAIR"));
        check(!Database.isOpen("READY"));
        check(!Database.isOpen("DELIVERED"));
        check(!Database.isOpen("CANCELLED"));
        check(Main.statusLabel("RECEIVED").equals("Waiting for repair"));
        check(Main.statusLabel("IN_REPAIR").equals("In repair"));
        check(Main.statusLabel("READY").equals("Ready for pickup"));
        check(Main.statusLabel("DELIVERED").equals("Picked up"));
        check(Main.statusLabel("CANCELLED").equals("Cancelled"));
        check(Main.nextAction("RECEIVED").equals("Start repair"));
        check(Main.nextAction("IN_REPAIR").equals("Mark ready for pickup"));
        check(Main.nextAction("READY").equals("Mark picked up"));
        check(Main.nextAction("DELIVERED") == null);
        check(Main.nextAction("CANCELLED") == null);
        rejects(() -> Entity.validId("../escape"));
        rejects(() -> Entity.validId(null));
        rejects(() -> new Part("P1", " ", 0));
        rejects(() -> new Part("P1", "Battery", -1));
        rejects(() -> new Part("P1", "x".repeat(256), 1));
        rejects(() -> new RepairJob("J1", "", "Broken"));
        rejects(() -> Entity.positive(0));
        check(new Part(" P1 ", " Battery ", 0).getName().equals("Battery"));
        check(new Part("P1", "Battery", Integer.MAX_VALUE).getQuantity() == Integer.MAX_VALUE);
        System.out.println("Passed " + checks + " checks.");
    }
}
