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

class Part extends Entity {
    private final String name;
    private final int quantity;

    Part(String id, String name, int quantity) {
        super(id);
        this.name = required(name);
        this.quantity = nonnegative(quantity);
        if (this.name.length() > 255) throw new ShopException("Part name is too long.");
    }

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
        if (this.device.length() > 255) throw new ShopException("Vehicle/device name is too long.");
    }

    public String getDevice() { return device; }
    public String getIssue() { return issue; }
    @Override public String description() { return getId() + " | " + device + " | " + issue; }
}
