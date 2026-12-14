import java.util.*;

/** Plain-text borders that work in Windows terminals without color or Unicode line art. */
final class Terminal {
    private static final String RULE = "=".repeat(76);

    private Terminal() {}

    static String banner() {
        return "\n" + """
                 ____                       _          ____   _
                |  _ \\   ___  _ __    __ _ (_) _ __   / ___| | |__    ___   _ __
                | |_) | / _ \\| '_ \\  / _` || || '__|  \\___ \\ | '_ \\  / _ \\ | '_ \\
                |  _ < |  __/| |_) || (_| || || |      ___) || | | || (_) || |_) |
                |_| \\_\\ \\___|| .__/  \\__,_||_||_|     |____/ |_| |_| \\___/ | .__/
                             |_|                                           |_|

                    Repair Shop - Jobs, Parts & Reports
                    Database: MySQL (JDBC)
                """ + RULE + "\n";
    }

    static String menuText(String title, List<String> lines) {
        String label = " " + clean(title).toUpperCase(Locale.ROOT) + " ";
        int padding = RULE.length() - label.length();
        String heading = padding < 4 ? RULE + "\n" + label.strip()
                : "=".repeat(padding / 2) + label + "=".repeat(padding - padding / 2);
        return "\n" + heading + "\n" + String.join("\n", lines) + "\n" + RULE + "\n";
    }

    static void panel(String title, List<String> lines) {
        table(List.of(title), lines.stream().map(List::of).toList());
    }

    static void table(List<String> headings, List<List<String>> rows) {
        System.out.print(render(headings, rows));
    }

    static String render(List<String> headings, List<List<String>> rows) {
        int columns = headings.size();
        int maxWidth = (79 - 3 * columns) / columns;
        int[] widths = new int[columns];
        for (int column = 0; column < columns; column++) {
            int width = clean(headings.get(column)).length();
            for (List<String> row : rows) width = Math.max(width, clean(row.get(column)).length());
            widths[column] = Math.max(1, Math.min(width, maxWidth));
        }
        StringBuilder border = new StringBuilder("+");
        for (int width : widths) border.append("-".repeat(width + 2)).append('+');
        String rule = border + "\n";
        StringBuilder output = new StringBuilder("\n").append(rule);
        appendRow(output, headings, widths);
        output.append(rule);
        for (List<String> row : rows) appendRow(output, row, widths);
        if (!rows.isEmpty()) output.append(rule);
        return output.toString();
    }

    private static void appendRow(StringBuilder output, List<String> row, int[] widths) {
        List<List<String>> cells = new ArrayList<>();
        for (int i = 0; i < widths.length; i++) cells.add(wrap(clean(row.get(i)), widths[i]));
        int height = cells.stream().mapToInt(List::size).max().orElse(0);
        for (int line = 0; line < height; line++) {
            output.append('|');
            for (int i = 0; i < widths.length; i++) {
                List<String> cell = cells.get(i);
                String value = line < cell.size() ? cell.get(line) : "";
                output.append(' ').append(value).append(" ".repeat(widths[i] - value.length() + 1)).append('|');
            }
            output.append('\n');
        }
    }

    private static String clean(String text) {
        return text.replaceAll("\\p{Cntrl}", " ");
    }

    private static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        while (text.length() > width) {
            int space = text.lastIndexOf(' ', width);
            int end = space > 0 ? space : width;
            if (end > 1 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            lines.add(text.substring(0, end));
            text = text.substring(end).stripLeading();
        }
        lines.add(text);
        return lines;
    }
}
