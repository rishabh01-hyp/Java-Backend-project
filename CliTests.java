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
        check(Database.jobId(1).equals("JOB-000001"));
        check(Database.jobId(1000000).equals("JOB-1000000"));
        check(Database.isOpen("RECEIVED"));
        check(Database.isOpen("IN_REPAIR"));
        check(!Database.isOpen("READY"));
        check(!Database.isOpen("DELIVERED"));
        check(!Database.isOpen("CANCELLED"));
        check(Main.statusLabel("RECEIVED").equals("Waiting for service"));
        check(Main.statusLabel("IN_REPAIR").equals("In service"));
        check(Main.statusLabel("READY").equals("Ready for pickup"));
        check(Main.statusLabel("DELIVERED").equals("Picked up"));
        check(Main.statusLabel("CANCELLED").equals("Cancelled"));
        check(Main.nextAction("RECEIVED").equals("Start service"));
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
        check(RepairJob.registration(" ka-01 ab 1234 ").equals("KA01AB1234"));
        rejects(() -> RepairJob.registration(" -- "));
        rejects(() -> RepairJob.registration("ABC/123"));
        check(Money.parse("0").toPlainString().equals("0.00"));
        check(Money.parse("9999999999.99").toPlainString().equals("9999999999.99"));
        rejects(() -> Money.parse("-1.00"));
        rejects(() -> Money.parse("1.234"));
        rejects(() -> Money.parse("10000000000.00"));
        rejects(() -> Money.parse("1e2"));
        var priced = java.util.List.of(new Database.Usage("J1", "P1", "Oil", 2, Money.parse("10.25")),
                new Database.Usage("J1", "P1", "Oil", 1, Money.parse("11.00")));
        check(Billing.total(Money.parse("20"), priced).toPlainString().equals("51.50"));
        check(Billing.total(null, priced) == null);
        check(Billing.total(Money.parse("20"), java.util.List.of(new Database.Usage("J1", "P1", "Oil", 1, null))) == null);
        check(Billing.total(Money.parse("20"), java.util.List.of()).toPlainString().equals("20.00"));
        check(!new Part("P1", "Oil", 3, Money.parse("1"), 3).isLow());
        check(new Part("P1", "Oil", 2, Money.parse("1"), 3).isLow());
        check(new Database.StockChange(0, 1).low());
        var tasks = java.util.List.of(new Database.Task(4, "First", false), new Database.Task(9, "Second", false));
        check(Main.checklistItem(tasks, 1).number() == 4);
        check(Main.checklistItem(tasks, 2).number() == 9);
        rejects(() -> Main.checklistItem(tasks, 0));
        rejects(() -> Main.checklistItem(tasks, 4));
        var account = Accounts.create("test", Accounts.Role.MECHANIC, "example secret phrase".toCharArray());
        check(Accounts.matches(account, "example secret phrase".toCharArray()));
        check(!Accounts.matches(account, "example wrong phrase".toCharArray()));
        rejects(() -> Accounts.create("test", Accounts.Role.ADMIN, "short".toCharArray()));
        String banner = Terminal.banner();
        check(banner.contains("Repair Shop - Bike & Car Service"));
        check(banner.lines().noneMatch(line -> line.length() > 76));
        String menu = Terminal.menuText("Repair Shop Main Menu", java.util.List.of("1. Jobs", "0. Exit"));
        check(menu.contains("= REPAIR SHOP MAIN MENU ="));
        check(menu.contains("\n1. Jobs\n0. Exit\n" + "=".repeat(76)));
        var stock = Terminal.render(java.util.List.of("Part ID", "In stock"),
                java.util.List.of(java.util.List.of("P1", "12")));
        check(stock.contains("+---------+----------+"));
        check(stock.contains("| P1      | 12       |"));
        var wrapped = Terminal.render(java.util.List.of("Notes"), java.util.List.of(java.util.List.of("x".repeat(90))));
        check(wrapped.lines().noneMatch(line -> line.length() > 80));
        check(wrapped.contains("| " + "x".repeat(14)));
        System.out.println("Passed " + checks + " checks.");
    }
}
