package com.revature.bank.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.revature.bank.model.Models.*;
import com.revature.bank.service.*;
import com.revature.bank.service.BankService.Session;
import com.sun.net.httpserver.*;

import java.io.*;
import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Serves the frontend files and JSON API from one origin. Banking rules remain in BankService. */
public final class WebServer implements AutoCloseable {
    private static final int BODY_LIMIT = 16_384;
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);
    private final BankService bank;
    private final DemoData demo;
    private final HttpServer server;
    private final ExecutorService executor = Executors.newFixedThreadPool(16);
    private final ScheduledExecutorService janitor = Executors.newSingleThreadScheduledExecutor();
    private final ConcurrentMap<String, BrowserSession> sessions = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final ObjectMapper json;
    private final String publicOrigin;
    private final boolean secureCookie;

    private record Cached(String fingerprint, byte[] response) {}

    // Keep the service session, security token, expiry, and retry responses on the server.
    private static final class BrowserSession {
        final Session serviceSession;
        final String csrf = token();
        final Instant expires = Instant.now().plus(SESSION_TTL);
        final Map<String, Cached> requests = new HashMap<>();

        BrowserSession(Session session) {
            serviceSession = session;
        }
    }

    private static final class Attempts {
        long start = System.currentTimeMillis();
        int count;
    }

    private static final class HttpError extends RuntimeException {
        final int status;

        HttpError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    // 1. HTTP SERVER SETUP
    // Serve the browser files and API from one origin, with a bounded worker pool.
    public WebServer(
            BankService bank, InetSocketAddress address, DemoData demo, String publicOrigin)
            throws IOException {
        this.bank = bank;
        this.demo = demo;
        this.publicOrigin = publicOrigin == null ? "" : publicOrigin.replaceAll("/$", "");
        secureCookie = this.publicOrigin.startsWith("https://");
        json =
                new ObjectMapper()
                        .registerModule(new JavaTimeModule())
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        // Send money and long IDs as strings so JavaScript does not round large/exact values.
        var decimal = new SimpleModule();
        decimal.addSerializer(BigDecimal.class, ToStringSerializer.instance);
        decimal.addSerializer(Long.class, ToStringSerializer.instance);
        decimal.addSerializer(Long.TYPE, ToStringSerializer.instance);
        json.registerModule(decimal);
        server = HttpServer.create(address, 64);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        janitor.scheduleAtFixedRate(this::expire, 60, 60, TimeUnit.SECONDS);
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    // Remove expired browser sessions and revoke the corresponding service sessions.
    private void expire() {
        sessions.forEach(
                (key, value) -> {
                    if ((value.expires.isBefore(Instant.now()) || !bank.isAuthenticated(value.serviceSession))
                            && sessions.remove(key, value))
                        bank.logout(value.serviceSession);
                });
        attempts.entrySet()
                .removeIf(entry -> entry.getValue().start < System.currentTimeMillis() - 120_000);
    }

    private static String token() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // Entry point for browser requests: serve a file or route an API request to the service.
    // Validate the request here; financial rules still belong in BankService.
    // 2. REQUEST HANDLING
    // Read and validate the request before calling a route. Map failures to HTTP responses.
    private void handle(HttpExchange exchange) throws IOException {
        try {
            headers(exchange);
            String path = exchange.getRequestURI().getPath();
            if (!path.startsWith("/api/")) {
                asset(exchange, path);
                return;
            }
            if (exchange.getRequestMethod().equals("GET")) {
                send(exchange, 200, get(exchange, path));
                return;
            }
            if (!exchange.getRequestMethod().equals("POST"))
                throw new HttpError(405, "Method not allowed.");
            origin(exchange);
            if (!Optional.ofNullable(exchange.getRequestHeaders().getFirst("Content-Type"))
                    .orElse("")
                    .toLowerCase(Locale.ROOT)
                    .startsWith("application/json"))
                throw new HttpError(415, "Send a JSON request.");
            byte[] raw = exchange.getRequestBody().readNBytes(BODY_LIMIT + 1);
            if (raw.length > BODY_LIMIT) throw new HttpError(413, "Request is too large.");
            JsonNode body = raw.length == 0 ? json.createObjectNode() : json.readTree(raw);
            if (body == null || !body.isObject()) throw new HttpError(400, "Send a JSON object.");
            if (Set.of("/api/login", "/api/register", "/api/demo").contains(path)) {
                authenticate(exchange, path, body);
                return;
            }
            if (path.equals("/api/forgot-password") || path.equals("/api/reset-password")) {
                throttle(exchange, true);
                if (path.equals("/api/forgot-password"))
                    bank.requestPasswordReset(string(body, "email"));
                else bank.resetPassword(string(body, "token"), string(body, "newPassword").toCharArray());
                send(exchange, 200, wrap(true));
                return;
            }
            BrowserSession session = session(exchange);
            String csrf = exchange.getRequestHeaders().getFirst("X-CSRF-Token");
            if (csrf == null
                    || !MessageDigest.isEqual(
                            csrf.getBytes(StandardCharsets.UTF_8),
                            session.csrf.getBytes(StandardCharsets.UTF_8)))
                throw new HttpError(
                        403, "Your security token expired. Refresh the page and try again.");
            synchronized (session) {
                if (!bank.isAuthenticated(session.serviceSession))
                    throw new HttpError(401, "Your session ended. Please sign in.");
                if (path.equals("/api/logout")) {
                    sessions.values().remove(session);
                    bank.logout(session.serviceSession);
                    cookie(exchange, "", 0);
                    send(exchange, 200, wrap(Map.of("signedOut", true)));
                    return;
                }
                String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
                try {
                    UUID.fromString(key);
                } catch (RuntimeException e) {
                    throw new HttpError(400, "A valid Idempotency-Key is required.");
                }
                String fingerprint = path + ":" + Base64.getEncoder().encodeToString(digest(raw));
                // If this session already completed this request ID, return its saved response.
                // This cache is in memory; it is not a permanent guarantee across server restarts.
                Cached prior = session.requests.get(key);
                if (prior != null) {
                    if (!prior.fingerprint.equals(fingerprint))
                        throw new HttpError(
                                409, "This request key was already used for another operation.");
                    bytes(exchange, 200, prior.response);
                    return;
                }
                if (session.requests.size() >= 256)
                    throw new HttpError(409, "Please sign in again to continue this session.");
                byte[] response = json.writeValueAsBytes(post(session.serviceSession, path, body));
                if (path.equals("/api/change-password")) {
                    sessions.values().remove(session);
                    cookie(exchange, "", 0);
                } else session.requests.put(key, new Cached(fingerprint, response));
                bytes(exchange, 200, response);
            }
        } catch (HttpError e) {
            send(exchange, e.status, Map.of("error", e.getMessage()));
        } catch (JsonProcessingException
                | IllegalArgumentException
                | java.time.DateTimeException e) {
            send(exchange, 400, Map.of("error", "Check the entered values, IDs, and dates."));
        } catch (BankException e) {
            int status =
                    e.getMessage().contains("requires the") || e.getMessage().contains("do not own")
                            ? 403
                            : e.getMessage().contains("not found")
                                    ? 404
                                    : e.getCause() != null ? 503 : 400;
            if (e.getCause() instanceof java.sql.SQLException sql
                    && "23505".equals(sql.getSQLState())) status = 409;
            if (e instanceof ConflictException) status = 409;
            if (e.getCause() instanceof com.mongodb.MongoWriteException write
                    && write.getError().getCode() == 11000) status = 409;
            send(exchange, status, Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            send(
                    exchange,
                    500,
                    Map.of(
                            "error",
                            "Something went wrong. Review account activity before retrying a money"
                                    + " operation."));
        } finally {
            exchange.close();
        }
    }

    // GET requests read data, such as account balances or transaction history.
    // 3. API ROUTES
    // GET reads data. POST below requests changes. Both delegate banking rules to BankService.
    private Object get(HttpExchange x, String path) {
        if (path.equals("/api/config"))
            return wrap(Map.of("demoEnabled", demo != null, "currency", "USD",
                    "passwordRecoveryEnabled", bank.passwordRecoveryEnabled()));
        if (path.equals("/api/health")) return wrap(Map.of("status", "up"));
        BrowserSession browser = session(x);
        Session s = browser.serviceSession;
        Map<String, String> q = query(x);
        return switch (path) {
            case "/api/session" -> identity(browser);
            case "/api/accounts" -> wrap(bank.myAccounts(s));
            case "/api/profile" -> wrap(bank.profile(s));
            case "/api/tickets" -> wrap(bank.tickets(s));
            case "/api/ticket" -> wrap(bank.ticket(s, number(q.get("ticketId"))));
            case "/api/customers" -> bank.searchCustomers(s, q.getOrDefault("q", ""));
            case "/api/customer-accounts" -> bank.customerAccounts(s, number(q.get("customerId")));
            case "/api/account" -> bank.account(s, number(q.get("accountId")));
            case "/api/transactions" ->
                    bank.history(
                            s,
                            number(q.get("accountId")),
                            new TransactionFilter(
                                    enumeration(q.get("type"), TransactionType.class),
                                    instant(q.get("from")),
                                    instant(q.get("to"))));
            case "/api/notes" ->
                    bank.notes(
                            s,
                            optionalNumber(q.get("accountId")),
                            new NoteFilter(
                                    queryTags(q.get("tags")),
                                    enumeration(q.get("match"), TagMatch.class),
                                    optionalNumber(q.get("author")),
                                    instant(q.get("from")),
                                    instant(q.get("to"))));
            case "/api/logs" ->
                    bank.logs(
                            s,
                            number(q.get("accountId")),
                            new LogFilter(
                                    optionalNumber(q.get("employee")),
                                    enumeration(q.get("action"), Action.class),
                                    instant(q.get("from")),
                                    instant(q.get("to"))));
            case "/api/tags" -> wrap(bank.suggestedTags(s));
            case "/api/flags" -> bank.openFlags(s);
            case "/api/drafts" -> wrap(bank.drafts(s, optionalNumber(q.get("accountId"))));
            default -> throw new HttpError(404, "Endpoint not found.");
        };
    }

    // POST requests ask the service to make changes, such as opening an account or moving money.
    private Object post(Session s, String path, JsonNode b) {
        return switch (path) {
            case "/api/accounts" ->
                    wrap(bank.openAccount(s, requiredEnum(b, "type", AccountType.class)));
            case "/api/profile" ->
                    wrap(bank.updateProfile(s, string(b, "name"), string(b, "email")));
            case "/api/tickets" -> wrap(bank.createTicket(s, string(b, "subject"), string(b, "message")));
            case "/api/ticket-reply" ->
                    wrap(bank.replyToTicket(s, number(string(b, "ticketId")), string(b, "message")));
            case "/api/ticket-status" ->
                    wrap(bank.setTicketStatus(s, number(string(b, "ticketId")),
                            requiredEnum(b, "status", TicketStatus.class)));
            case "/api/change-password" -> {
                bank.changePassword(s, string(b, "currentPassword").toCharArray(),
                        string(b, "newPassword").toCharArray());
                yield wrap(true);
            }
            case "/api/close-account" -> wrap(bank.closeAccount(s, number(string(b, "accountId"))));
            case "/api/deposit" -> wrap(bank.deposit(s, number(string(b, "accountId")), money(b)));
            case "/api/withdraw" ->
                    wrap(bank.withdraw(s, number(string(b, "accountId")), money(b)));
            case "/api/transfer" ->
                    wrap(
                            bank.transfer(
                                    s,
                                    number(string(b, "sourceId")),
                                    number(string(b, "destinationId")),
                                    money(b)));
            case "/api/wire" ->
                    bank.wire(
                            s,
                            number(string(b, "sourceId")),
                            number(string(b, "destinationId")),
                            money(b),
                            string(b, "reason"));
            case "/api/status" ->
                    bank.changeStatus(
                            s,
                            number(string(b, "accountId")),
                            requiredEnum(b, "status", Status.class),
                            string(b, "reason"));
            case "/api/notes" ->
                    bank.addNote(
                            s,
                            number(string(b, "accountId")),
                            string(b, "text"),
                            optionalUuid(string(b, "transactionId")),
                            tags(b));
            case "/api/drafts" ->
                    bank.createDraft(
                            s,
                            number(string(b, "accountId")),
                            string(b, "text"),
                            optionalUuid(string(b, "transactionId")),
                            tags(b));
            case "/api/update-draft" ->
                    bank.updateDraft(
                            s,
                            UUID.fromString(string(b, "draftId")),
                            number(string(b, "revision")),
                            string(b, "text"),
                            optionalUuid(string(b, "transactionId")),
                            tags(b));
            case "/api/delete-draft" ->
                    bank.deleteDraft(
                            s,
                            UUID.fromString(string(b, "draftId")),
                            number(string(b, "revision")));
            case "/api/publish-draft" ->
                    bank.publishDraft(
                            s,
                            UUID.fromString(string(b, "draftId")),
                            number(string(b, "revision")));
            case "/api/resolve-flag" ->
                    bank.resolveFlag(s, UUID.fromString(string(b, "noteId")), string(b, "reason"));
            default -> throw new HttpError(404, "Endpoint not found.");
        };
    }

    private List<String> queryTags(String value) {
        return value == null || value.isBlank() ? List.of() : Arrays.asList(value.split(",", -1));
    }

    private List<String> tags(JsonNode b) {
        if (!b.has("tags")) return List.of();
        if (!b.get("tags").isArray()) throw new HttpError(400, "Tags must be a list.");
        List<String> result = new ArrayList<>();
        for (JsonNode tag : b.get("tags")) {
            if (!tag.isTextual()) throw new HttpError(400, "Each tag must be text.");
            result.add(tag.asText());
        }
        return result;
    }

    // Handle registration/sign-in and create the browser session after a successful login.
    // 4. SIGN-IN AND SESSION COOKIES
    // Login verifies the role/credentials, replaces old browser access, and sets a fresh cookie.
    private void authenticate(HttpExchange x, String path, JsonNode body) throws IOException {
        throttle(x, false);
        if (path.equals("/api/register")) {
            var customer =
                    bank.register(
                            string(body, "username"),
                            string(body, "password").toCharArray(),
                            string(body, "name"),
                            string(body, "email"));
            send(x, 201, wrap(customer));
            return;
        }
        Session authenticated;
        try {
            Role role = requiredEnum(body, "role", Role.class);
            if (path.equals("/api/demo")) {
                if (demo == null) throw new HttpError(404, "Demo access is disabled.");
                authenticated = demo.login(role);
            } else
                authenticated =
                        bank.login(
                                role,
                                string(body, "username"),
                                string(body, "password").toCharArray());
        } catch (BankException e) {
            if (e.getCause() != null) throw e;
            throw new HttpError(401, "Invalid username or password.");
        }
        expire();
        if (sessions.size() >= 1000) {
            bank.logout(authenticated);
            throw new HttpError(503, "Sign-in capacity reached. Try again shortly.");
        }
        String oldToken = cookieToken(x);
        BrowserSession old = oldToken == null ? null : sessions.remove(oldToken);
        if (old != null) bank.logout(old.serviceSession);
        String token = token();
        BrowserSession created = new BrowserSession(authenticated);
        sessions.put(token, created);
        cookie(x, token, SESSION_TTL.toSeconds());
        send(x, 200, identity(created));
    }

    private Object identity(BrowserSession browser) {
        Session s = browser.serviceSession;
        return wrap(
                Map.of(
                        "role",
                        s.role(),
                        "user",
                        s.role() == Role.CUSTOMER ? bank.profile(s) : bank.employeeProfile(s),
                        "csrfToken",
                        browser.csrf,
                        "expiresAt",
                        browser.expires));
    }

    private void throttle(HttpExchange x, boolean recovery) {
        if (attempts.size() > 10_000) expire();
        String address = x.getRemoteAddress().getAddress().getHostAddress();
        String key = (recovery ? "recovery:" : "login:") + address;
        Attempts a = attempts.computeIfAbsent(key, ignored -> new Attempts());
        synchronized (a) {
            if (System.currentTimeMillis() - a.start >= 60_000) {
                a.start = System.currentTimeMillis();
                a.count = 0;
            }
            if (++a.count > 20) {
                x.getResponseHeaders().set("Retry-After", "60");
                throw new HttpError(429, recovery
                        ? "Too many password recovery attempts. Please wait a minute."
                        : "Too many sign-in attempts. Please wait a minute.");
            }
        }
    }

    private BrowserSession session(HttpExchange x) {
        String token = cookieToken(x);
        BrowserSession s = token == null ? null : sessions.get(token);
        if (s == null || s.expires.isBefore(Instant.now()) || !bank.isAuthenticated(s.serviceSession)) {
            if (s != null && sessions.remove(token, s)) bank.logout(s.serviceSession);
            throw new HttpError(401, "Your session ended. Please sign in.");
        }
        return s;
    }

    private String cookieToken(HttpExchange x) {
        String raw = x.getRequestHeaders().getFirst("Cookie");
        if (raw == null) return null;
        for (String part : raw.split(";")) {
            String[] pair = part.strip().split("=", 2);
            if (pair.length == 2 && pair[0].equals("bank_session"))
                return pair[1].replaceAll("^\"|\"$", "");
        }
        return null;
    }

    private void cookie(HttpExchange x, String token, long age) {
        x.getResponseHeaders()
                .add(
                        "Set-Cookie",
                        "bank_session="
                                + token
                                + "; Path=/; HttpOnly; SameSite=Strict; Max-Age="
                                + age
                                + (secureCookie ? "; Secure" : ""));
    }

    // Reject mutation requests from a different browser origin.
    private void origin(HttpExchange x) {
        String origin = x.getRequestHeaders().getFirst("Origin");
        if (origin == null) return;
        String host = x.getRequestHeaders().getFirst("Host");
        boolean allowed =
                publicOrigin.isEmpty()
                        ? origin.equals("http://" + host)
                        : origin.equals(publicOrigin);
        if (!allowed) throw new HttpError(403, "Cross-origin requests are not allowed.");
    }

    // 5. BROWSER SECURITY AND STATIC FILES
    // Restrict scripts/resources to this app and disable browser caching of private pages.
    private void headers(HttpExchange x) {
        var h = x.getResponseHeaders();
        h.set("Cache-Control", "no-store");
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "DENY");
        h.set("Referrer-Policy", "same-origin");
        h.set(
                "Content-Security-Policy",
                "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:;"
                    + " font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none';"
                    + " frame-ancestors 'none'; form-action 'self'");
        h.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    }

    private void asset(HttpExchange x, String path) throws IOException {
        if (!x.getRequestMethod().equals("GET") && !x.getRequestMethod().equals("HEAD"))
            throw new HttpError(405, "Method not allowed.");
        String file =
                switch (path) {
                    case "/", "/index.html" -> "index.html";
                    case "/app.js" -> "app.js";
                    case "/styles.css" -> "styles.css";
                    case "/favicon.svg" -> "favicon.svg";
                    default -> throw new HttpError(404, "Page not found.");
                };
        try (var in = getClass().getResourceAsStream("/web/" + file)) {
            if (in == null) throw new HttpError(404, "Page not found.");
            byte[] content = in.readAllBytes();
            x.getResponseHeaders()
                    .set(
                            "Content-Type",
                            file.endsWith(".html")
                                    ? "text/html; charset=utf-8"
                                    : file.endsWith(".js")
                                            ? "text/javascript; charset=utf-8"
                                            : file.endsWith(".css")
                                                    ? "text/css; charset=utf-8"
                                                    : "image/svg+xml");
            x.sendResponseHeaders(200, x.getRequestMethod().equals("HEAD") ? -1 : content.length);
            if (!x.getRequestMethod().equals("HEAD")) x.getResponseBody().write(content);
        }
    }

    // 6. RESPONSE AND INPUT HELPERS
    // Keep API responses consistent, and parse IDs, amounts, enums, and dates in one place.
    private Object wrap(Object value) {
        return Map.of("value", value, "warnings", List.of());
    }

    private void send(HttpExchange x, int status, Object body) throws IOException {
        bytes(x, status, json.writeValueAsBytes(body));
    }

    private void bytes(HttpExchange x, int status, byte[] data) throws IOException {
        x.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        x.sendResponseHeaders(status, data.length);
        x.getResponseBody().write(data);
    }

    private static byte[] digest(byte[] raw) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(raw);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String string(JsonNode b, String key) {
        JsonNode value = b.get(key);
        if (value == null || value.isNull()) return "";
        if (!value.isValueNode() || value.isBoolean())
            throw new HttpError(400, "Invalid " + key + ".");
        return value.asText();
    }

    private static long number(String value) {
        return Validation.id(Long.parseLong(value));
    }

    private static Long optionalNumber(String value) {
        return value == null || value.isBlank() ? null : number(value);
    }

    private static BigDecimal money(JsonNode b) {
        return new BigDecimal(string(b, "amount"));
    }

    private static Instant instant(String value) {
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }

    private static UUID optionalUuid(String value) {
        return value == null || value.isBlank() ? null : UUID.fromString(value);
    }

    private static <E extends Enum<E>> E enumeration(String value, Class<E> type) {
        return value == null || value.isBlank() ? null : Enum.valueOf(type, value);
    }

    private static <E extends Enum<E>> E requiredEnum(JsonNode b, String key, Class<E> type) {
        return Validation.required(enumeration(string(b, key), type), key);
    }

    private static Map<String, String> query(HttpExchange x) {
        Map<String, String> result = new HashMap<>();
        String raw = x.getRequestURI().getRawQuery();
        if (raw != null)
            for (String part : raw.split("&")) {
                String[] p = part.split("=", 2);
                result.put(
                        URLDecoder.decode(p[0], StandardCharsets.UTF_8),
                        p.length > 1 ? URLDecoder.decode(p[1], StandardCharsets.UTF_8) : "");
            }
        return result;
    }

    @Override
    public void close() {
        server.stop(1);
        janitor.shutdownNow();
        executor.shutdownNow();
        sessions.values().forEach(s -> bank.logout(s.serviceSession));
        sessions.clear();
    }
}
