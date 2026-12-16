package de.firetraps.toolapp;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.TimeUnit;

/** Small, non-VM smoke test for the bundled Android/Bionic QEMU executable. */
final class QemuRuntimeProbe {
    private static final String EXECUTABLE = "libqemu_system_aarch64.so";
    private static final String LOG = "qemu-runtime.log";

    private QemuRuntimeProbe() {}

    static String run(Context context) {
        File log = new File(context.getFilesDir(), LOG);
        try {
            File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
            File executable = new File(nativeDir, EXECUTABLE);
            if (!executable.isFile()) return record(log, "FAIL: QEMU fehlt im nativen APK-Verzeichnis: " + executable);

            // Extracted native libraries carry Android's executable label; private data files may be denied execution.
            ProcessBuilder builder = new ProcessBuilder(executable.getAbsolutePath(), "--version")
                    .directory(context.getFilesDir()).redirectErrorStream(true);
            String oldLibraryPath = builder.environment().get("LD_LIBRARY_PATH");
            builder.environment().put("LD_LIBRARY_PATH", nativeDir.getAbsolutePath()
                    + (oldLibraryPath == null || oldLibraryPath.isEmpty() ? "" : File.pathSeparator + oldLibraryPath));
            Process process = builder.start();
            StringBuilder output = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(new InputStreamReader(
                        process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) synchronized (output) { output.append(line).append('\n'); }
                } catch (Exception ignored) { }
            }, "qemu-probe-output");
            reader.start();
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                reader.join(1000);
                return record(log, "FAIL: QEMU --version Zeitüberschreitung\n" + output);
            }
            reader.join(1000);
            int code = process.exitValue();
            String result = "exit=" + code + "\n" + output;
            if (code != 0) result = "FAIL: QEMU --version\n" + result;
            else if (output.indexOf("QEMU emulator version") < 0) result = "FAIL: Unerwartete QEMU-Ausgabe\n" + result;
            else result = "PASS: QEMU-Prozessstart auf Android\n" + result;
            return record(log, result);
        } catch (Exception e) {
            return record(log, "FAIL: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    static String readLog(Context context) {
        File log = new File(context.getFilesDir(), LOG);
        if (!log.isFile()) return "Noch kein QEMU-Laufzeittest ausgeführt";
        try (FileInputStream in = new FileInputStream(log)) {
            byte[] bytes = new byte[(int) Math.min(log.length(), 16 * 1024)];
            int count = in.read(bytes);
            return count <= 0 ? "QEMU-Log leer" : new String(bytes, 0, count, StandardCharsets.UTF_8);
        } catch (Exception e) { return "Log konnte nicht gelesen werden: " + e.getMessage(); }
    }

    private static String record(File log, String result) {
        String entry = DateFormat.getDateTimeInstance().format(new Date()) + "\n" + result + "\n";
        try (RandomAccessFile out = new RandomAccessFile(log, "rw")) {
            out.seek(out.length());
            out.write(entry.getBytes(StandardCharsets.UTF_8));
            if (out.length() > 64 * 1024) {
                byte[] tail = new byte[32 * 1024];
                out.seek(out.length() - tail.length);
                out.readFully(tail);
                out.seek(0);
                out.write(tail);
                out.setLength(tail.length);
            }
        } catch (Exception ignored) { }
        return result;
    }
}
