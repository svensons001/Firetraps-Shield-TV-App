package de.firetraps.toolapp;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.Date;

/** App-private bounded event log. Store event labels only, never user-entered data. */
final class AppEventLog {
    private static final String FILE_NAME = "firetraps-app.log";
    private static final long MAX_BYTES = 64 * 1024;
    private static final int MAX_LINES = 80;

    private AppEventLog() {}

    static synchronized void append(Context context, String event) {
        File file = new File(context.getFilesDir(), FILE_NAME);
        String line = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                .format(new Date()) + "  " + event + "\n";
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return;
        }
        if (file.length() > MAX_BYTES) {
            try {
                ArrayDeque<String> lines = new ArrayDeque<>();
                try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                    String value;
                    while ((value = in.readLine()) != null) {
                        lines.addLast(value);
                        if (lines.size() > MAX_LINES) lines.removeFirst();
                    }
                }
                try (FileOutputStream out = new FileOutputStream(file, false)) {
                    for (String value : lines) out.write((value + "\n").getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) { }
        }
    }

    static synchronized String read(Context context) {
        File file = new File(context.getFilesDir(), FILE_NAME);
        if (!file.isFile()) return "Noch keine Einträge";
        ArrayDeque<String> lines = new ArrayDeque<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String value;
            while ((value = in.readLine()) != null) {
                lines.addLast(value);
                if (lines.size() > MAX_LINES) lines.removeFirst();
            }
        } catch (Exception e) {
            return "App-Log nicht lesbar: " + e.getMessage();
        }
        StringBuilder result = new StringBuilder();
        for (String value : lines) result.insert(0, value + "\n");
        return result.length() == 0 ? "Noch keine Einträge" : result.toString();
    }
}
