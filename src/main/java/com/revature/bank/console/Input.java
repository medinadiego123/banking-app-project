package com.revature.bank.console;

import com.revature.bank.service.BankException;

import java.io.*;
import java.util.Locale;

/** One line-oriented input source; EOF exits cleanly at any prompt. */
public final class Input {
    public static final class End extends RuntimeException {}

    private final BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));

    // Read one answer and trim its edges. End-of-input raises End so the menu can exit cleanly.
    public String line(String prompt) {
        System.out.print(prompt + ": ");
        try {
            String result =
                    System.console() == null ? reader.readLine() : System.console().readLine();
            if (result == null) throw new End();
            return result.strip();
        } catch (IOException e) {
            throw new BankException("Could not read console input.");
        }
    }

    // Hide typed passwords when a real terminal supports it. Clear these arrays after use.
    public char[] password() {
        return password("Password");
    }

    public char[] password(String prompt) {
        if (System.console() != null) {
            char[] result = System.console().readPassword("%s: ", prompt);
            if (result == null) throw new End();
            return result;
        }
        return line(prompt + " (input visible without an interactive terminal)").toCharArray();
    }

    // Convert the answer to a long ID. The service checks that it is positive and exists.
    public long id(String prompt) {
        return Long.parseLong(line(prompt));
    }

    // Convert menu text such as checking into a known enum value such as CHECKING.
    public <T extends Enum<T>> T choice(String prompt, Class<T> type) {
        return Enum.valueOf(type, line(prompt).toUpperCase(Locale.ROOT));
    }
}
