import java.math.BigDecimal;

class ShopException extends IllegalArgumentException {
    ShopException(String message) { super(message); }
}

abstract class Entity {
    private final String id;

    Entity(String id) { this.id = validId(id); }
    public String getId() { return id; }
    public abstract String description();

    static String validId(String value) {
        value = required(value);
        if (!value.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new ShopException("ID needs 1-64 letters, digits, underscores or hyphens.");
        }
        return value;
    }

    static String required(String value) {
        if (value == null || value.trim().isEmpty()) throw new ShopException("Text cannot be empty.");
        return value.trim();
    }

    static int nonnegative(int value) {
        if (value < 0) throw new ShopException("Quantity cannot be negative.");
        return value;
    }

    static int positive(int value) {
        if (value <= 0) throw new ShopException("Quantity must be positive.");
        return value;
    }
}

class Money {
    static BigDecimal parse(String text) {
        if (!text.matches("[0-9]{1,10}(\\.[0-9]{1,2})?")) {
            throw new ShopException("Enter a nonnegative amount with up to 10 digits and 2 decimal places (e.g. 125.50).");
        }
        return new BigDecimal(text).setScale(2);
    }

    static String display(BigDecimal amount) {
        return amount == null ? "Not recorded" : amount.toPlainString();
    }
}

class Part extends Entity {
    private final String name;
    private final int quantity;
    private final BigDecimal unitPrice;
    private final int minimum;

    Part(String id, String name, int quantity, BigDecimal unitPrice, int minimum) {
        super(id);
        this.unitPrice = unitPrice == null ? null : Money.parse(unitPrice.toPlainString());
        this.minimum = nonnegative(minimum);
        this.name = required(name);
        this.quantity = nonnegative(quantity);
        if (this.name.length() > 255) throw new ShopException("Part name is too long.");
    }

    Part(String id, String name, int quantity) { this(id, name, quantity, null, 0); }

    public BigDecimal getUnitPrice() { return unitPrice; }
    public int getMinimum() { return minimum; }
    public boolean isLow() { return quantity < minimum; }
    public String getName() { return name; }
    public int getQuantity() { return quantity; }
    @Override public String description() { return getId() + " | " + name + " | Stock: " + quantity; }
}

class RepairJob extends Entity {
    private final String device;
    private final String issue;

    RepairJob(String id, String device, String issue) {
        super(id);
        this.device = required(device);
        this.issue = required(issue);
        if (this.device.length() > 255) throw new ShopException("Vehicle details are too long.");
    }

    static String registration(String value) {
        value = required(value).toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]+", "");
        if (!value.matches("[A-Z0-9]{1,32}")) throw new ShopException("Enter a registration using letters, digits, spaces or hyphens.");
        return value;
    }

    public String getDevice() { return device; }
    public String getIssue() { return issue; }
    @Override public String description() { return getId() + " | " + device + " | " + issue; }
}
