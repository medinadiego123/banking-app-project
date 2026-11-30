package com.revature.bank;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.revature.bank.dao.*;
import com.revature.bank.model.Models.*;
import com.revature.bank.service.*;
import com.revature.bank.web.WebServer;

import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.time.Instant;
import java.util.*;

// Starts a local HTTP server with mock DAOs to check cookies, roles, requests, and responses.
class WebServerTest {
    static final String PASSWORD = TestSecrets.password();
    static final String HASH = Passwords.hash(PASSWORD.toCharArray());
    final ObjectMapper json = new ObjectMapper();
    BankingDao dao;
    NoteDao notes;
    ActivityDao logs;
    BankService service;
    WebServer server;
    HttpClient client;
    String base, csrf;

    @BeforeEach
    void setup() throws Exception {
        dao = mock(BankingDao.class);
        notes = mock(NoteDao.class);
        logs = mock(ActivityDao.class);
        when(dao.customerCredential("alice")).thenReturn(Optional.of(new Credential(10, HASH)));
        when(dao.employeeCredential("staff")).thenReturn(Optional.of(new Credential(30, HASH)));
        when(dao.customer(10))
                .thenReturn(
                        Optional.of(
                                new Customer(10, "alice", "Alice Morgan", "alice@example.test")));
        when(dao.employee(30)).thenReturn(Optional.of(new Employee(30, "staff", "Jordan Ellis")));
        var a = new Account(1, 10, AccountType.CHECKING, Status.ACTIVE, new BigDecimal("100.00"));
        when(dao.account(1)).thenReturn(Optional.of(a));
        when(dao.accounts(10)).thenReturn(List.of(a));
        when(dao.move(
                        anyLong(),
                        nullable(Long.class),
                        any(),
                        any(),
                        nullable(Long.class),
                        nullable(Long.class)))
                .thenAnswer(
                        inv ->
                                List.of(
                                        new Transaction(
                                                UUID.randomUUID(),
                                                UUID.randomUUID(),
                                                1,
                                                null,
                                                inv.getArgument(3),
                                                inv.getArgument(2),
                                                new BigDecimal("110.00"),
                                                Instant.now(),
                                                null)));
        service = new BankService(dao, notes, logs);
        server = new WebServer(service, new InetSocketAddress("127.0.0.1", 0), null, null);
        server.start();
        base = "http://127.0.0.1:" + server.port();
        client =
                HttpClient.newBuilder()
                        .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                        .build();
    }

    @AfterEach
    void cleanup() {
        server.close();
    }

    HttpResponse<String> get(String path) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String path, String body, String token, String key, String origin)
            throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create(base + path))
                        .header("Content-Type", "application/json");
        if (token != null) request.header("X-CSRF-Token", token);
        if (key != null) request.header("Idempotency-Key", key);
        if (origin != null) request.header("Origin", origin);
        return client.send(
                request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> login(String role, String username) throws Exception {
        var response =
                post(
                        "/api/login",
                        "{\"role\":\""
                                + role
                                + "\",\"username\":\""
                                + username
                                + "\",\"password\":\""
                                + PASSWORD
                                + "\"}",
                        null,
                        null,
                        base);
        assertEquals(200, response.statusCode(), response.body());
        csrf = json.readTree(response.body()).path("value").path("csrfToken").asText();
        return response;
    }

    @Test
    void staticApplicationAndSecurityHeadersAreServed() throws Exception {
        var page = get("/");
        assertEquals(200, page.statusCode());
        assertTrue(page.body().contains("/app.js"));
        assertTrue(
                page.headers()
                        .firstValue("Content-Security-Policy")
                        .orElseThrow()
                        .contains("frame-ancestors 'none'"));
        assertEquals("nosniff", page.headers().firstValue("X-Content-Type-Options").orElseThrow());
        assertEquals(200, get("/app.js").statusCode());
        assertEquals(200, get("/styles.css").statusCode());
        assertEquals(404, get("/application.properties").statusCode());
        assertEquals(404, get("/missing.js").statusCode());
        assertEquals(401, get("/api/accounts").statusCode());
    }

    @Test
    void loginReturnsProfileAndOpaqueProtectedCookie() throws Exception {
        var result = login("CUSTOMER", "alice");
        String cookie = result.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("SameSite=Strict"));
        assertFalse(result.body().contains(HASH));
        assertFalse(result.body().contains(PASSWORD));
        assertEquals(
                "Alice Morgan",
                json.readTree(result.body()).path("value").path("user").path("name").asText());
        assertEquals(200, get("/api/session").statusCode());
        assertEquals(
                "100.00",
                json.readTree(get("/api/accounts").body())
                        .path("value")
                        .get(0)
                        .path("balance")
                        .asText());
        assertTrue(
                json.readTree(get("/api/accounts").body())
                        .path("value")
                        .get(0)
                        .path("id")
                        .isTextual());
    }

    @Test
    void crossOriginAuthenticationAndDisabledDemoAreRejected() throws Exception {
        assertEquals(
                403, post("/api/login", "{}", null, null, "https://attacker.example").statusCode());
        assertEquals(
                404, post("/api/demo", "{\"role\":\"CUSTOMER\"}", null, null, base).statusCode());
        assertFalse(
                json.readTree(get("/api/config").body())
                        .path("value")
                        .path("demoEnabled")
                        .asBoolean());
    }

    @Test
    void mutationsRequireCsrfOriginAndIdempotencyKey() throws Exception {
        login("CUSTOMER", "alice");
        String body = "{\"accountId\":\"1\",\"amount\":\"10.00\"}",
                key = UUID.randomUUID().toString();
        assertEquals(403, post("/api/deposit", body, null, key, base).statusCode());
        assertEquals(403, post("/api/deposit", body, "wrong", key, base).statusCode());
        assertEquals(
                403,
                post("/api/deposit", body, csrf, key, "https://attacker.example").statusCode());
        assertEquals(400, post("/api/deposit", body, csrf, null, base).statusCode());
        verify(dao, never()).move(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void duplicateRequestReturnsOriginalReceiptAndMovesMoneyOnce() throws Exception {
        login("CUSTOMER", "alice");
        String key = UUID.randomUUID().toString(),
                body = "{\"accountId\":\"1\",\"amount\":\"10.00\"}";
        var first = post("/api/deposit", body, csrf, key, base);
        var second = post("/api/deposit", body, csrf, key, base);
        assertEquals(200, first.statusCode());
        assertEquals(first.body(), second.body());
        assertEquals(
                409,
                post("/api/deposit", body.replace("10.00", "20.00"), csrf, key, base).statusCode());
        verify(dao, times(1))
                .move(1, null, new BigDecimal("10.00"), TransactionType.DEPOSIT, 10L, null);
    }

    @Test
    void customerCannotReachEmployeeEndpointsOrOtherCustomerAccounts() throws Exception {
        login("CUSTOMER", "alice");
        when(dao.account(2))
                .thenReturn(
                        Optional.of(
                                new Account(
                                        2,
                                        20,
                                        AccountType.CHECKING,
                                        Status.ACTIVE,
                                        BigDecimal.ZERO)));
        assertEquals(403, get("/api/flags").statusCode());
        assertEquals(403, get("/api/notes?accountId=1").statusCode());
        assertEquals(403, get("/api/account?accountId=2").statusCode());
        assertEquals(
                403,
                post(
                                "/api/status",
                                "{\"accountId\":\"1\",\"status\":\"FROZEN\",\"reason\":\"x\"}",
                                csrf,
                                UUID.randomUUID().toString(),
                                base)
                        .statusCode());
        verifyNoInteractions(notes, logs);
    }

    @Test
    void employeeSessionHasEmployeeIdentityAndCannotUseCustomerBanking() throws Exception {
        var login = login("EMPLOYEE", "staff");
        assertTrue(login.body().contains("Jordan Ellis"));
        assertEquals(403, get("/api/accounts").statusCode());
        assertEquals(200, get("/api/flags").statusCode());
        assertEquals(
                403,
                post(
                                "/api/deposit",
                                "{\"accountId\":\"1\",\"amount\":\"1\"}",
                                csrf,
                                UUID.randomUUID().toString(),
                                base)
                        .statusCode());
    }

    @Test
    void badJsonOversizedBodiesInvalidDatesAndInvalidMoneyAreRejected() throws Exception {
        login("CUSTOMER", "alice");
        String key = UUID.randomUUID().toString();
        assertEquals(400, post("/api/deposit", "[1]", csrf, key, base).statusCode());
        assertEquals(400, post("/api/deposit", "{broken", csrf, key, base).statusCode());
        assertEquals(
                413,
                post("/api/deposit", "{\"x\":\"" + "a".repeat(17000) + "\"}", csrf, key, base)
                        .statusCode());
        assertEquals(
                400,
                post("/api/deposit", "{\"accountId\":\"1\",\"amount\":\"-1\"}", csrf, key, base)
                        .statusCode());
        assertEquals(400, get("/api/transactions?accountId=1&from=not-a-date").statusCode());
    }

    @Test
    void logoutRevokesCookieAndUnderlyingServiceSession() throws Exception {
        login("CUSTOMER", "alice");
        assertEquals(200, post("/api/logout", "{}", csrf, null, base).statusCode());
        assertEquals(401, get("/api/session").statusCode());
        assertEquals(401, get("/api/accounts").statusCode());
    }

    @Test
    void databaseOutageDuringLoginIsReportedWithoutCredentialDetails() throws Exception {
        when(dao.customerCredential("alice"))
                .thenThrow(
                        new BankException(
                                "Banking database is unavailable.",
                                new java.sql.SQLException("private-driver-details", "08001")));
        var response =
                post(
                        "/api/login",
                        "{\"role\":\"CUSTOMER\",\"username\":\"alice\",\"password\":\""
                                + PASSWORD
                                + "\"}",
                        null,
                        null,
                        base);
        assertEquals(503, response.statusCode());
        assertTrue(response.body().contains("unavailable"));
        assertFalse(response.body().contains("private-driver-details"));
    }

    @Test
    void loginAttemptsAreRateLimited() throws Exception {
        for (int i = 0; i < 20; i++)
            assertEquals(
                    401,
                    post(
                                    "/api/login",
                                    "{\"role\":\"CUSTOMER\",\"username\":\"alice\",\"password\":\"wrong\"}",
                                    null,
                                    null,
                                    base)
                            .statusCode());
        assertEquals(
                429, post("/api/login", "{\"role\":\"CUSTOMER\"}", null, null, base).statusCode());
    }

    @Test
    void draftEndpointsRejectCustomersAndHideOtherEmployeeDrafts() throws Exception {
        login("CUSTOMER", "alice");
        assertEquals(403, get("/api/drafts?accountId=1").statusCode());
        assertEquals(
                403,
                post(
                                "/api/drafts",
                                "{\"accountId\":\"1\",\"category\":\"GENERAL\",\"text\":\"private\"}",
                                csrf,
                                UUID.randomUUID().toString(),
                                base)
                        .statusCode());
        login("EMPLOYEE", "staff");
        UUID id = UUID.randomUUID();
        var foreign =
                new NoteDraft(
                        new AccountNote(
                                id,
                                1,
                                31,
                                "Private to another employee",
                                Instant.now(),
                                null,
                                List.of("general"),
                                null),
                        1,
                        Instant.now());
        when(notes.draft(id)).thenReturn(Optional.of(foreign));
        assertEquals(
                403,
                post(
                                "/api/delete-draft",
                                "{\"draftId\":\"" + id + "\",\"revision\":\"1\"}",
                                csrf,
                                UUID.randomUUID().toString(),
                                base)
                        .statusCode());
        assertEquals(
                403,
                post(
                                "/api/publish-draft",
                                "{\"draftId\":\"" + id + "\",\"revision\":\"1\"}",
                                csrf,
                                UUID.randomUUID().toString(),
                                base)
                        .statusCode());
    }

    @Test
    void staleDraftRevisionReturnsHttpConflict() throws Exception {
        login("EMPLOYEE", "staff");
        UUID id = UUID.randomUUID();
        when(notes.draft(id))
                .thenReturn(
                        Optional.of(
                                new NoteDraft(
                                        new AccountNote(
                                                id,
                                                1,
                                                30,
                                                "Draft",
                                                Instant.now(),
                                                null,
                                                List.of("general"),
                                                null),
                                        2,
                                        Instant.now())));
        assertEquals(
                409,
                post(
                                "/api/delete-draft",
                                "{\"draftId\":\"" + id + "\",\"revision\":\"1\"}",
                                csrf,
                                UUID.randomUUID().toString(),
                                base)
                        .statusCode());
        verify(notes, never()).deleteDraft(any(), anyLong(), anyLong());
    }

    @Test
    void noteSearchAndSuggestionsAreEmployeeOnlyAndNormalizeQueryTags() throws Exception {
        login("CUSTOMER", "alice");
        assertEquals(403, get("/api/notes?tags=general").statusCode());
        assertEquals(403, get("/api/tags").statusCode());
        login("EMPLOYEE", "staff");
        when(notes.distinctTags()).thenReturn(List.of("new-topic"));
        assertEquals(
                200,
                get("/api/notes?tags=%20Customer%20Request%20,customer-request&match=ALL")
                        .statusCode());
        verify(notes)
                .notes(
                        null,
                        new NoteFilter(
                                List.of("customer-request"), TagMatch.ALL, null, null, null));
        assertTrue(get("/api/tags").body().contains("new-topic"));
        assertEquals(400, get("/api/notes?tags=general,,review").statusCode());
        assertEquals(400, get("/api/notes?tags=general&match=INVALID").statusCode());
    }

    @Test
    void noteApiRequiresTagsAndNormalizesBeforeWriting() throws Exception {
        login("EMPLOYEE", "staff");
        assertEquals(
                400,
                post(
                                "/api/notes",
                                "{\"accountId\":\"1\",\"text\":\"Review\",\"tags\":[]}",
                                csrf,
                                UUID.randomUUID().toString(),
                                base)
                        .statusCode());
        var response =
                post(
                        "/api/notes",
                        "{\"accountId\":\"1\",\"text\":\"Review\",\"tags\":[\" Customer Request"
                                + " \",\"customer-request\"]}",
                        csrf,
                        UUID.randomUUID().toString(),
                        base);
        assertEquals(200, response.statusCode());
        assertEquals(
                "customer-request",
                json.readTree(response.body()).get("value").get("tags").get(0).asText());
        assertFalse(json.readTree(response.body()).get("value").has("category"));
        verify(notes).append(argThat(n -> n.tags().equals(List.of("customer-request"))));
    }
}
