package com.revature.bank;

import com.revature.bank.config.*;
import com.revature.bank.console.*;
import com.revature.bank.service.BankException;

import java.nio.file.Path;

/** Entry point: select console, web, demo, or database setup from the command-line flag. */
public final class Main {
    private Main() {}

    public static void main(String[] args) {
        // Avoid driver debug output containing configured connection hosts or usernames.
        System.setProperty("org.slf4j.simpleLogger.log.org.mongodb.driver", "error");
        // Reject unknown flags before opening database resources.
        if (args.length > 1
                || (args.length == 1
                        && !java.util.Set.of(
                                        "--help",
                                        "--init-db",
                                        "--seed-employee",
                                        "--web",
                                        "--web-demo")
                                .contains(args[0]))) {
            System.err.println(
                    "Usage: java -jar target/banking-1.0.0.jar"
                            + " [--help|--init-db|--seed-employee|--web|--web-demo]");
            System.exit(2);
        }
        if (args.length == 1 && args[0].equals("--help")) {
            System.out.println(
                    "Configure application.properties or BANK_JDBC_URL, BANK_DB_USER,"
                            + " BANK_DB_PASSWORD, BANK_MONGO_URI, BANK_MONGO_DATABASE.\n"
                            + "--init-db creates tables/indexes; --seed-employee prompts for an"
                            + " administrative employee. --web starts the browser app; --web-demo"
                            + " includes public fictional demo accounts. No arguments starts the"
                            + " console.");
            return;
        }
        // Application owns the shared resources. This block closes them when execution ends.
        try (var app = new Application(new Settings(Path.of("application.properties")))) {
            if (args.length == 1 && (args[0].equals("--web") || args[0].equals("--web-demo"))) {
                // Demo mode initializes storage and supplies fictional accounts for the demo
                // buttons.
                boolean demo = args[0].equals("--web-demo");
                if (demo) app.initialize();
                var demoAccess = demo ? app.seedDemo() : null;
                int port = Integer.parseInt(System.getenv().getOrDefault("BANK_HTTP_PORT", "8080"));
                String bind = System.getenv().getOrDefault("BANK_BIND_ADDRESS", "127.0.0.1");
                try (var web =
                        new com.revature.bank.web.WebServer(
                                app.service(),
                                new java.net.InetSocketAddress(bind, port),
                                demoAccess,
                                System.getenv("BANK_PUBLIC_ORIGIN"))) {
                    Runtime.getRuntime().addShutdownHook(new Thread(web::close));
                    web.start();
                    System.out.println(
                            "Revature Banking web application listening on port "
                                    + web.port()
                                    + (demo ? " (public fictional demo enabled)" : ""));
                    // Keep the main thread waiting while the HTTP server runs.
                    new java.util.concurrent.CountDownLatch(1).await();
                } catch (java.io.IOException e) {
                    throw new BankException(
                            "Could not start the web server. Check the address and port.", e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else if (args.length == 1 && args[0].equals("--init-db")) {
                app.initialize();
                System.out.println("PostgreSQL schema and MongoDB indexes initialized.");
            } else if (args.length == 1 && args[0].equals("--seed-employee")) {
                Input in = new Input();
                String username = in.line("Employee username"),
                        name = in.line("Employee full name");
                app.seedEmployee(username, in.password(), name);
                System.out.println("Employee created.");
            } else new BankConsole(app.service(), new Input()).run();
        } catch (Input.End e) {
            System.out.println("Cancelled.");
        } catch (BankException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        } catch (RuntimeException e) {
            System.err.println(
                    "Startup failed. Check database configuration and connection settings.");
            System.exit(1);
        }
    }
}
