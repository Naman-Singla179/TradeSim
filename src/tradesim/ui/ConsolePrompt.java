package tradesim.ui;

import java.sql.Date;
import java.util.Scanner;

/** Shared console input/output helper wrapping Scanner prompts and validation. */
public class ConsolePrompt {
    private final Scanner scanner;

    public ConsolePrompt(Scanner scanner) {
        this.scanner = scanner;
    }

    public static void printLines(String... lines) {
        for (String line : lines) {
            System.out.println(line);
        }
    }

    public String readRawLine(String prompt) {
        System.out.print(prompt);
        return scanner.hasNextLine() ? scanner.nextLine() : null;
    }

    public String readText(String prompt) {
        String raw = readRawLine(prompt);
        return (raw == null) ? null : raw.trim();
    }

    public String readTextOrDefault(String prompt, String defaultValue) {
        String line = readText(prompt);
        if (line == null) return null;
        return line.isEmpty() ? defaultValue : line;
    }

    public int readInt(String prompt, int defaultValue) {
        String line = readText(prompt);
        if (line == null || line.isEmpty()) return defaultValue;
        try {
            return Integer.parseInt(line);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public double readDouble(String prompt, double defaultValue) {
        String line = readText(prompt);
        if (line == null || line.isEmpty()) return defaultValue;
        try {
            double val = Double.parseDouble(line);
            if (Double.isNaN(val) || Double.isInfinite(val)) return -1.0;
            return val;
        } catch (NumberFormatException e) {
            return -1.0;
        }
    }

    public Date readDate(String prompt, Date defaultDate) {
        String line = readText(prompt);
        if (line == null || line.isEmpty()) return defaultDate;
        try {
            return Date.valueOf(line);
        } catch (IllegalArgumentException e) {
            System.out.println("[!] Invalid date format (expected YYYY-MM-DD), using default " + defaultDate);
            return defaultDate;
        }
    }
}
