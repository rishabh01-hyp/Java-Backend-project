import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/** Local single-shop web adapter. No external web framework required. */
public class WebServer {
    static String json(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> { if (c < 32) out.append(String.format("\\u%04x", (int)c)); else out.append(c); }
            }
        }
        return out.append('"').toString();
    }
    static Map<String,String> form(String body) {
        Map<String,String> result = new HashMap<>();
        for (String field : body.split("&")) {
            String[] pair = field.split("=", 2);
            result.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                    pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "");
        }
        return result;
    }
    static void send(HttpExchange x, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; frame-ancestors 'none'; base-uri 'none'");
        x.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = x.getResponseBody()) { out.write(bytes); }
    }
    static String snapshot(Database db) throws SQLException {
        synchronized (db) {
            List<Part> parts = db.parts();
            String inventory = parts.stream().map(p -> "{\"id\":" + json(p.getId()) + ",\"name\":" + json(p.getName()) + ",\"quantity\":" + p.getQuantity() + "}").collect(Collectors.joining(","));
            List<String> jobs = new ArrayList<>();
            for (RepairJob j : db.jobs()) jobs.add("{\"id\":" + json(j.getId()) + ",\"device\":" + json(j.getDevice()) + ",\"issue\":" + json(j.getIssue()) + ",\"status\":" + json(db.status(j.getId())) + "}");
            String usage = db.usageRows().stream().skip(1).map(r -> "[" + Arrays.stream(r).map(WebServer::json).collect(Collectors.joining(",")) + "]").collect(Collectors.joining(","));
            return "{\"parts\":[" + inventory + "],\"jobs\":[" + String.join(",", jobs) + "],\"usage\":[" + usage + "]}";
        }
    }
    public static void main(String[] args) throws Exception {
        Database db = new Database();
        int port = Integer.parseInt(System.getenv().getOrDefault("REPAIR_WEB_PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        server.setExecutor(pool);
        server.createContext("/", x -> {
            try {
                String path = x.getRequestURI().getPath();
                if (path.equals("/api/state") && x.getRequestMethod().equals("GET")) {
                    send(x, 200, "application/json", snapshot(db)); return;
                }
                if (path.equals("/api/action") && x.getRequestMethod().equals("POST")) {
                    // Browser mutations must originate on this server; reject cross-site form submissions.
                    String expected = "http://127.0.0.1:" + port;
                    if (!expected.equals(x.getRequestHeaders().getFirst("Origin"))) {
                        send(x, 403, "application/json", "{\"error\":\"Open the app using " + expected + "\"}"); return;
                    }
                    byte[] bytes = x.getRequestBody().readNBytes(65537);
                    if (bytes.length > 65536) { send(x, 413, "application/json", "{\"error\":\"Request too large\"}"); return; }
                    Map<String,String> f = form(new String(bytes, StandardCharsets.UTF_8));
                    String id = Entity.validId(f.get("id"));
                    synchronized (db) {
                        switch (f.getOrDefault("action", "")) {
                            case "part" -> db.addParts(List.of(new Part(id, f.get("name"), Integer.parseInt(f.get("quantity")))));
                            case "job" -> db.addJob(new RepairJob(id, f.get("device"), f.get("issue")));
                            case "restock" -> db.restock(id, Integer.parseInt(f.get("quantity")));
                            case "delete" -> db.deletePart(id);
                            case "advance" -> db.advanceJob(id);
                            case "use" -> db.usePart(id, Entity.validId(f.get("part")), Integer.parseInt(f.get("quantity")));
                            default -> throw new ShopException("Unknown action.");
                        }
                    }
                    send(x, 200, "application/json", "{\"ok\":true}"); return;
                }
                Map<String,String> assets = Map.of("/", "index.html", "/app.js", "app.js", "/style.css", "style.css");
                if (!x.getRequestMethod().equals("GET") || !assets.containsKey(path)) { send(x, 404, "text/plain", "Not found"); return; }
                String type = path.endsWith(".js") ? "text/javascript" : path.endsWith(".css") ? "text/css" : "text/html";
                send(x, 200, type, Files.readString(Path.of("web", assets.get(path))));
                } catch (InsufficientStockException e) {
                send(x, 400, "application/json", "{\"error\":" + json(e.getMessage()) + "}");
            } catch (IllegalArgumentException e) {
                send(x, 400, "application/json", "{\"error\":" + json(e instanceof NumberFormatException ? "Enter a whole number within the supported range." : e.getMessage()) + "}");
            } catch (SQLException e) {
                System.err.println("Database request failed: " + e.getMessage());
                send(x, 409, "application/json", "{\"error\":\"Database operation failed. Check duplicate IDs, references, stock limits, or database availability.\"}");
            } catch (Exception e) {
                System.err.println(e);
                send(x, 500, "application/json", "{\"error\":\"Unexpected server error. Please retry.\"}");
            } finally { x.close(); }
        });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(2); pool.shutdown();
            try { pool.awaitTermination(20, TimeUnit.SECONDS); db.close(); } catch (Exception e) { System.err.println(e); }
        }));
        server.start();
        System.out.println("Repair Shop: http://127.0.0.1:" + port + " (Ctrl+C to stop)");
    }
}
