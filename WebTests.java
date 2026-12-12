import java.util.*;

/** Dependency-free checks: java -ea -cp out WebTests. */
public class WebTests {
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
        check(WebServer.json("a\"b\\c\n\t").equals("\"a\\\"b\\\\c\\n\\t\""));
        check(WebServer.json("\u0001").equals("\"\\u0001\""));
        check(WebServer.json("Battery 🔋").equals("\"Battery 🔋\""));
        check(WebServer.form("name=Battery+pack&issue=a%26b%3Dc").get("issue").equals("a&b=c"));
        check(WebServer.form("name=Battery+pack").get("name").equals("Battery pack"));
        check(WebServer.form("id=").get("id").isEmpty());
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
