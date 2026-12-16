package de.firetraps.toolapp;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.TimeUnit;

/** Bounded serial-console smoke probe for Alpine's official ARM64 virt netboot image. */
final class AlpineBootProbe {
    private static final int TIMEOUT_SECONDS = 120;
    private static final String LOG = "alpine-vm.log";
    private AlpineBootProbe() {}

    static String run(Context context, int cpus, int ramMb) {
        File dir = new File(context.getFilesDir(), "alpine");
        File kernel = new File(dir, "vmlinuz-virt");
        File initrd = new File(dir, "firetraps-rootfs.cpio.gz");
        File log = new File(context.getFilesDir(), LOG);
        try {
            if (!dir.exists() && !dir.mkdirs()) return record(log, "FAIL: Alpine-Verzeichnis nicht erstellbar");
            new File(dir, "initramfs-virt").delete(); // Drop the obsolete installer image from previous app versions.
            copyAsset(context, "alpine/vmlinuz-virt", kernel);
            copyAsset(context, "alpine/rootfs.cpio", initrd);
            File qemu = new File(context.getApplicationInfo().nativeLibraryDir, "libqemu_system_aarch64.so");
            if (!qemu.isFile()) return record(log, "FAIL: QEMU fehlt");
            ProcessBuilder pb = new ProcessBuilder(qemu.getAbsolutePath(),
                    "-machine", "virt,gic-version=3", "-cpu", "cortex-a57", "-smp", Integer.toString(cpus),
                    "-m", Integer.toString(ramMb), "-kernel", kernel.getAbsolutePath(),
                    "-initrd", initrd.getAbsolutePath(), "-append", "console=ttyAMA0 rdinit=/init",
                    "-nographic", "-no-reboot", "-netdev", "user,id=net0", "-device", "virtio-net-device,netdev=net0");
            pb.directory(context.getFilesDir()).redirectErrorStream(true);
            String prior = pb.environment().get("LD_LIBRARY_PATH");
            String lib = context.getApplicationInfo().nativeLibraryDir;
            pb.environment().put("LD_LIBRARY_PATH", lib + (prior == null || prior.isEmpty() ? "" : File.pathSeparator + prior));
            Process p = pb.start();
            StringBuilder output = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = in.readLine()) != null) synchronized (output) {
                        output.append(line).append('\n');
                        if (output.length() > 48 * 1024) output.delete(0, output.length() - 32 * 1024);
                    }
                } catch (Exception ignored) { }
            }, "alpine-serial-log");
            reader.start();
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            boolean booted = false;
            while (System.nanoTime() < until && p.isAlive()) {
                synchronized (output) {
                    String text = output.toString();
                    if (text.contains("FIRETRAPS_ALPINE_SHELL_READY") || text.contains("Launching emergency recovery shell") || text.contains("Welcome to Alpine Linux") || text.contains("\nlocalhost login:") || text.contains("\n/ #") || text.contains("\n~ #")) { booted = true; break; }
                }
                Thread.sleep(250);
            }
            p.destroy();
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly();
            reader.join(1500);
            String captured;
            synchronized (output) { captured = output.toString(); }
            String result = capturedMarker(output, "FIRETRAPS_ALPINE_SHELL_READY") ? "PASS: Alpine-Minrootfs erreichte /init und die serielle Shell (Gast danach beendet).\n" : (booted ? "PARTIAL: Kernel/Initramfs starteten, aber nur die Recovery-Shell wurde erreicht.\n" : "FAIL: Kein Alpine-Shell-Bootmarker innerhalb von " + TIMEOUT_SECONDS + " s.\n");
            result += "QEMU-Parameter: " + cpus + " vCPU, " + ramMb + " MiB; \n" + captured;
            return record(log, result);
        } catch (Exception e) {
            return record(log, "FAIL: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    static String readLog(Context context) {
        File file = new File(context.getFilesDir(), LOG);
        if (!file.isFile()) return "Noch kein Alpine-Bootversuch ausgeführt";
        try { byte[] bytes = new byte[(int)Math.min(file.length(), 48 * 1024)];
            try (InputStream in = new java.io.FileInputStream(file)) { int n=in.read(bytes); return n <= 0 ? "Alpine-Log leer" : new String(bytes,0,n,StandardCharsets.UTF_8); }
        } catch (Exception e) { return "Alpine-Log nicht lesbar: " + e.getMessage(); }
    }
    private static boolean capturedMarker(StringBuilder output, String marker) { synchronized (output) { return output.indexOf(marker) >= 0; } }

    private static void copyAsset(Context c, String name, File dst) throws Exception {
        // Refresh private copies on every run so APK updates cannot keep a stale guest image.
        try (InputStream in=c.getAssets().open(name); FileOutputStream out=new FileOutputStream(dst, false)) {
            byte[] b=new byte[64*1024]; int n; while((n=in.read(b))!=-1) out.write(b,0,n);
        }
    }
    private static String record(File file, String result) {
        try (FileOutputStream out=new FileOutputStream(file, true)) {
            out.write((DateFormat.getDateTimeInstance().format(new Date()) + "\n" + result + "\n").getBytes(StandardCharsets.UTF_8));
            if (file.length() > 128*1024) {
                byte[] tail = new byte[64*1024];
                try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "rw")) {
                    raf.seek(Math.max(0, raf.length()-tail.length)); int n=raf.read(tail); raf.seek(0); raf.write(tail,0,n); raf.setLength(n);
                }
            }
        } catch (Exception ignored) { }
        return result;
    }
}
