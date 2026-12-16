package de.firetraps.toolapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/** Owns the rootless QEMU guest independently of the activity lifecycle. */
public final class AlpineVmService extends Service {
    public static final String ACTION_START = "de.firetraps.toolapp.START_VM";
    public static final String ACTION_STOP = "de.firetraps.toolapp.STOP_VM";
    private static final String CHANNEL = "alpine_vm";
    private static final String LOG = "alpine-vm.log";
    private static final long ROOT_DISK_TARGET_BYTES = 512L * 1024L * 1024L;
    private static final String RESIZE_BACKUP = "alpine-rootfs.ext4.resize-backup";
    private final IBinder binder = new LocalBinder();
    private volatile Process process;
    private volatile OutputStream guestInput;
    private volatile String status = "VM gestoppt";
    private final Object logLock = new Object();

    public final class LocalBinder extends Binder {
        AlpineVmService getService() { return AlpineVmService.this; }
    }
    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) { stopVm(); stopSelf(); return START_NOT_STICKY; }
        ensureChannel();
        startForeground(17, notification("Alpine-VM wird gestartet"));
        int cpus = intent == null ? 2 : intent.getIntExtra("cpus", 2);
        int ram = intent == null ? 1024 : intent.getIntExtra("ram_mb", 1024);
        new Thread(() -> startVm(cpus, ram), "alpine-vm-start").start();
        return START_NOT_STICKY;
    }

    private synchronized void startVm(int cpus, int ramMb) {
        if (process != null && process.isAlive()) { status = "Alpine-VM läuft"; updateNotification(status); return; }
        try {
            status = "QEMU wird gestartet";
            File dir = new File(getFilesDir(), "alpine");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("Alpine-Verzeichnis nicht erstellbar");
            File kernel = new File(dir, "vmlinuz-virt");
            File initrd = new File(dir, "firetraps-persistent-initramfs.cpio");
            File rootDisk = new File(dir, "alpine-rootfs.ext4");
            File sharedDir = new File(getFilesDir(), "shared");
            if (!sharedDir.exists() && !sharedDir.mkdirs()) throw new IllegalStateException("Shared-Folder-Verzeichnis nicht erstellbar");
            copyAsset("alpine/vmlinuz-virt", kernel);
            copyAsset("alpine/persistent-initramfs.cpio", initrd);
            if (!rootDisk.isFile() || rootDisk.length() == 0) copyAsset("alpine/rootfs.ext4", rootDisk);
            prepareRootDiskResize(rootDisk);
            File qemu = new File(getApplicationInfo().nativeLibraryDir, "libqemu_system_aarch64.so");
            if (!qemu.isFile()) throw new IllegalStateException("QEMU-Binary fehlt");
            ProcessBuilder pb = new ProcessBuilder(qemu.getAbsolutePath(),
                    "-machine", "virt,gic-version=3", "-cpu", "cortex-a57", "-smp", Integer.toString(cpus),
                    "-m", Integer.toString(ramMb), "-kernel", kernel.getAbsolutePath(),
                    "-initrd", initrd.getAbsolutePath(), "-append", "console=ttyAMA0 rdinit=/init root=/dev/vda rw rootwait",
                    "-display", "none", "-serial", "stdio", "-monitor", "none", "-no-reboot",
                    "-drive", "file=" + rootDisk.getAbsolutePath() + ",format=raw,if=none,id=rootdisk",
                    "-device", "virtio-blk-device,drive=rootdisk",
                    "-netdev", "user,id=net0,hostfwd=tcp::2222-:22,hostfwd=udp::4789-:4789", "-device", "virtio-net-device,netdev=net0",
                    "-fsdev", "local,id=shared,path=" + sharedDir.getAbsolutePath() + ",security_model=none",
                    "-device", "virtio-9p-device,fsdev=shared,mount_tag=shared");
            pb.directory(getFilesDir()).redirectErrorStream(true);
            String lib = getApplicationInfo().nativeLibraryDir;
            String prior = pb.environment().get("LD_LIBRARY_PATH");
            pb.environment().put("LD_LIBRARY_PATH", lib + (prior == null || prior.isEmpty() ? "" : File.pathSeparator + prior));
            process = pb.start();
            guestInput = process.getOutputStream();
            status = "Alpine-VM läuft";
            append("VM_SERVICE: QEMU gestartet; " + cpus + " vCPU, " + ramMb + " MiB RAM, persistentes ext4-Rootfs " + rootDisk.length() + " Byte; VXLAN UDP/4789 forwarded");
            updateNotification(status);
            Process active = process;
            Thread reader = new Thread(() -> drain(active), "alpine-vm-serial");
            reader.setDaemon(true); reader.start();
            Thread watcher = new Thread(() -> {
                try {
                    int exit = active.waitFor();
                    if (process == active) {
                        process = null; guestInput = null;
                        status = "QEMU beendet (Exit " + exit + ")";
                        append("VM_SERVICE: " + status);
                        stopForeground(true); stopSelf();
                    }
                } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }, "alpine-vm-watch");
            watcher.setDaemon(true); watcher.start();
        } catch (Exception e) {
            status = "VM-Start fehlgeschlagen: " + e.getMessage();
            append("VM_SERVICE: " + status);
            stopForeground(true); stopSelf();
        }
    }

    private void drain(Process active) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(active.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                append(line);
                if (line.contains("FIRETRAPS_ALPINE_PERSISTENT_ROOT_READY")) {
                    File backup = new File(new File(getFilesDir(), "alpine"), RESIZE_BACKUP);
                    if (backup.isFile() && !backup.delete()) append("VM_SERVICE: Resize-Backup bleibt erhalten; konnte nicht gelöscht werden");
                }
            }
        } catch (Exception e) { append("VM_SERIAL: " + e.getMessage()); }
    }

    public synchronized void stopVm() {
        Process current = process;
        if (current == null) { status = "VM gestoppt"; return; }
        try {
            OutputStream input = guestInput;
            if (input != null) { input.write("poweroff\n".getBytes(StandardCharsets.UTF_8)); input.flush(); }
            if (!current.waitFor(5, TimeUnit.SECONDS)) current.destroy();
            if (!current.waitFor(2, TimeUnit.SECONDS)) current.destroyForcibly();
        } catch (Exception ignored) { current.destroyForcibly(); }
        process = null; guestInput = null; status = "VM gestoppt";
        append("VM_SERVICE: VM gestoppt");
    }

    public boolean isRunning() { Process p = process; return p != null && p.isAlive(); }
    public String getStatus() { return status; }
    public void sendCommand(String command) {
        try {
            OutputStream input = guestInput;
            if (input == null || !isRunning()) return;
            input.write((command + "\n").getBytes(StandardCharsets.UTF_8)); input.flush();
            append("$ " + command);
        } catch (Exception e) { append("VM_INPUT: " + e.getMessage()); }
    }
    public boolean installSshPublicKey(String publicKey) {
        if (!isRunning() || publicKey == null) return false;
        String[] fields = publicKey.trim().split("\\s+");
        if (fields.length < 2 || fields.length > 3) return false;
        String type = fields[0];
        if (!(type.equals("ssh-ed25519") || type.equals("ssh-rsa") || type.matches("ecdsa-sha2-nistp(256|384|521)"))) return false;
        try {
            byte[] key = android.util.Base64.decode(fields[1], android.util.Base64.DEFAULT);
            if (key.length < 32 || key.length > 8192) return false;
        } catch (IllegalArgumentException e) { return false; }
        String safeKey = type + " " + fields[1];
        String command = "mkdir -p /root/.ssh && chown 0:0 /root /root/.ssh && chmod 700 /root /root/.ssh && printf '%s\\n' '"
                + safeKey + "' > /root/.ssh/authorized_keys && chown 0:0 /root/.ssh/authorized_keys && chmod 600 /root/.ssh/authorized_keys";
        sendCommand(command);
        return true;
    }
    public String readLog() {
        synchronized (logLock) {
            File f = new File(getFilesDir(), LOG);
            if (!f.isFile()) return "Noch kein Alpine-Gastlog";
            try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(f, "r")) {
                long n = Math.min(f.length(), 48 * 1024); byte[] b = new byte[(int)n];
                in.seek(f.length()-n); in.readFully(b); return new String(b, StandardCharsets.UTF_8);
            } catch (Exception e) { return "Log nicht lesbar: " + e.getMessage(); }
        }
    }

    private void append(String line) {
        synchronized (logLock) {
            File f = new File(getFilesDir(), LOG);
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write((DateFormat.getDateTimeInstance().format(new Date()) + "  " + line + "\n").getBytes(StandardCharsets.UTF_8));
                if (f.length() > 128 * 1024) {
                    byte[] b = new byte[64 * 1024];
                    try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "rw")) {
                        raf.seek(Math.max(0, raf.length()-b.length)); int n=raf.read(b); raf.seek(0); raf.write(b,0,n); raf.setLength(n);
                    }
                }
            } catch (Exception ignored) { }
        }
    }
    private void copyAsset(String name, File dst) throws Exception {
        try (InputStream in=getAssets().open(name); FileOutputStream out=new FileOutputStream(dst, false)) {
            byte[] b=new byte[64*1024]; int n; while((n=in.read(b))!=-1) out.write(b,0,n);
        }
    }
    /** Keep a recoverable pre-migration image until initramfs proves the resized filesystem mounted. */
    private void prepareRootDiskResize(File rootDisk) throws Exception {
        File backup = new File(rootDisk.getParentFile(), RESIZE_BACKUP);
        if (backup.isFile()) {
            append("VM_SERVICE: unbestätigte Rootdisk-Migration erkannt; stelle Backup wieder her");
            copyFileAtomically(backup, rootDisk);
            if (!backup.delete()) throw new IllegalStateException("Resize-Backup nach Wiederherstellung nicht löschbar");
        }
        if (rootDisk.length() >= ROOT_DISK_TARGET_BYTES) return;
        long additional = ROOT_DISK_TARGET_BYTES - rootDisk.length();
        if (rootDisk.getParentFile().getUsableSpace() < additional + rootDisk.length()) {
            throw new IllegalStateException("Zu wenig freier App-Speicher für sichere Rootdisk-Migration");
        }
        copyFileAtomically(rootDisk, backup);
        try (java.io.RandomAccessFile image = new java.io.RandomAccessFile(rootDisk, "rw")) {
            image.setLength(ROOT_DISK_TARGET_BYTES);
            image.getFD().sync();
        }
        append("VM_SERVICE: Rootdisk auf 512 MiB erweitert; Backup bleibt bis zum erfolgreichen Gast-Mount erhalten");
    }

    private void copyFileAtomically(File source, File destination) throws Exception {
        File temp = new File(destination.getParentFile(), destination.getName() + ".tmp");
        try (InputStream in = new java.io.FileInputStream(source);
             FileOutputStream out = new FileOutputStream(temp, false)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            out.getFD().sync();
        }
        if (destination.exists() && !destination.delete()) {
            temp.delete();
            throw new IllegalStateException("Vorhandene Datei kann nicht ersetzt werden");
        }
        if (!temp.renameTo(destination)) {
            temp.delete();
            throw new IllegalStateException("Temporäre Datei kann nicht atomar übernommen werden");
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Alpine VM", NotificationManager.IMPORTANCE_LOW));
        }
    }
    private Notification notification(String text) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setContentTitle("Firetraps Tool").setContentText(text).setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(true).build();
    }
    private void updateNotification(String text) {
        NotificationManager nm=getSystemService(NotificationManager.class); nm.notify(17, notification(text));
    }
    @Override public void onDestroy() { stopVm(); super.onDestroy(); }
}
