package de.firetraps.toolapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.os.IBinder;
import android.os.Handler;
import android.text.InputType;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int PICK_SHARED_FOLDER = 40;
    private static final String PREFS = "firetraps";
    private static final String[] PAGES = {"Übersicht", "Terminal", "Docker", "Shared Folder", "Ressourcen", "Logs", "Einstellungen"};
    private static final int BG = Color.rgb(13, 16, 23);
    private static final int PANEL = Color.rgb(25, 30, 40);
    private static final int MUTED = Color.rgb(157, 169, 185);
    private static final int ACCENT = Color.rgb(116, 230, 170);
    private SharedPreferences prefs;
    private LinearLayout pageBody;
    private int selectedPage = 0;
    private String runtimeStatus = "QEMU noch nicht geprüft";
    private AlpineVmService vmService;
    private TextView terminalOutput;
    private boolean vmBound;
    private boolean shareSyncBusy;
    private boolean overlaySettingsOpen;
    private final Handler uiHandler = new Handler();
    private final ServiceConnection vmConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            vmService = ((AlpineVmService.LocalBinder) binder).getService();
            vmBound = true; runtimeStatus = vmService.getStatus(); showPage(selectedPage);
        }
        @Override public void onServiceDisconnected(ComponentName name) { vmService = null; vmBound = false; }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (getResources().getConfiguration().smallestScreenWidthDp < 600) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        bindService(new Intent(this, AlpineVmService.class), vmConnection, BIND_AUTO_CREATE);
        event("App gestartet");
        buildShell();
        showPage(selectedPage);
    }

    @Override protected void onResume() {
        super.onResume();
        if (overlaySettingsOpen && prefs != null) {
            overlaySettingsOpen = false;
            showPage(selectedPage);
        }
    }

    @Override protected void onDestroy() {
        if (vmBound) unbindService(vmConnection);
        vmBound = false;
        super.onDestroy();
    }

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(22), dp(18), dp(22), dp(18));

        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setPadding(dp(10), dp(12), dp(10), dp(12));
        rail.setBackground(round(PANEL, 20));
        root.addView(rail, new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.oc_chat_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brandRow.addView(logo, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView brand = label("FIRETRAPS", 19, Color.WHITE, true);
        brandRow.addView(brand, margins(-1, -1, 10, 0, 0, 0));
        rail.addView(brandRow, margins(-1, dp(58), 0, 0, 0, dp(12)));

        for (int i = 0; i < PAGES.length; i++) {
            final int index = i;
            Button item = button(PAGES[i]);
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            item.setOnClickListener(v -> {
                selectedPage = index;
                showPage(index);
            });
            rail.addView(item, margins(-1, dp(46), 0, 0, 0, dp(3)));
        }

        TextView footer = label("SHIELD TV  •  APP 0.1", 11, MUTED, false);
        rail.addView(footer, new LinearLayout.LayoutParams(-1, 0, 1));
        footer.setGravity(Gravity.BOTTOM | Gravity.START);

        pageBody = new LinearLayout(this);
        pageBody.setOrientation(LinearLayout.VERTICAL);
        pageBody.setPadding(dp(28), dp(12), dp(10), dp(12));
        if (getResources().getConfiguration().smallestScreenWidthDp < 600) {
            ScrollView phonePage = new ScrollView(this);
            phonePage.setFillViewport(false);
            phonePage.addView(pageBody);
            root.addView(phonePage, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            root.addView(pageBody, new LinearLayout.LayoutParams(0, -1, 1));
        }
        setContentView(root);
    }

    private void showPage(int page) {
        pageBody.removeAllViews();
        TextView heading = label(PAGES[page], 30, Color.WHITE, true);
        pageBody.addView(heading, margins(-1, dp(48), 0, 0, 0, dp(3)));
        TextView subtitle = label("Alpine VM Workstation  ·  NVIDIA SHIELD TV", 15, MUTED, false);
        pageBody.addView(subtitle, margins(-1, dp(32), 0, 0, 0, dp(16)));

        switch (page) {
            case 0: overview(); break;
            case 1: terminal(); break;
            case 2: docker(); break;
            case 3: sharedFolder(); break;
            case 4: resources(); break;
            case 5: logs(); break;
            default: settings(); break;
        }
        pageBody.setFocusableInTouchMode(true);
        pageBody.requestFocus();
    }

    private void overview() {
        boolean running = vmService != null && vmService.isRunning();
        runtimeStatus = vmService == null ? runtimeStatus : vmService.getStatus();
        card("VM-STATUS", runtimeStatus, "QEMU-Foreground-Service; Alpine-Rootdisk bleibt zwischen VM-Starts erhalten.", ACCENT);
        rowCards(new String[][]{
                {"LINUX", running ? "Alpine Linux · läuft" : "Alpine Linux · gestoppt"},
                {"SSH", running ? "SSH · LAN-Port 2222" : "SSH · VM gestoppt"},
                {"VXLAN", "VXLAN · Ende-zu-Ende geprüft"}
        });
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button start = button(running ? "VM läuft" : "Alpine-VM starten");
        start.setEnabled(!running);
        start.setOnClickListener(v -> {
            Intent service = new Intent(this, AlpineVmService.class).setAction(AlpineVmService.ACTION_START)
                    .putExtra("cpus", prefs.getInt("vcpu", 2)).putExtra("ram_mb", prefs.getInt("ram_mb", 1024));
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
            runtimeStatus = "Alpine-VM wird gestartet"; event("Alpine-VM-Service gestartet");
            uiHandler.postDelayed(() -> showPage(0), 1200);
        });
        actions.addView(start, margins(dp(190), dp(54), 0, 0, dp(12), 0));
        Button stop = button("VM stoppen");
        stop.setEnabled(running);
        stop.setOnClickListener(v -> {
            startService(new Intent(this, AlpineVmService.class).setAction(AlpineVmService.ACTION_STOP));
            runtimeStatus = "VM wird gestoppt"; event("VM-Stopp angefordert");
            uiHandler.postDelayed(() -> showPage(0), 900);
        });
        actions.addView(stop, new LinearLayout.LayoutParams(dp(190), dp(54)));
        pageBody.addView(actions, margins(-1, dp(56), 0, dp(16), 0, 0));
        note("App-only-Kaltstart, 15-Minuten-Pluto/VM-Profil, SSH/Docker bei Wiedergabe und physische Fernbedienungs-Texteingabe verifiziert. Home erhält Pluto state=3; beim Wechsel zu Firetraps verschwindet die MediaSession. App-/VM-Autostart aus.");
    }

    private void terminal() {
        boolean running = vmService != null && vmService.isRunning();
        card("SERIEN-TERMINAL", running ? "Alpine-Gast verbunden" : "VM nicht gestartet", "Serielle Gastkonsole; Dropbear-SSH ist bei laufender VM zusätzlich auf Shield-Port 2222 erreichbar (Schlüssel erforderlich).");
        terminalOutput = label(vmService == null ? "Warte auf VM-Service…" : vmService.readLog(), 12, Color.rgb(205, 215, 226), false);
        terminalOutput.setPadding(dp(14), dp(10), dp(14), dp(10)); terminalOutput.setBackground(round(Color.rgb(7, 10, 14), 12));
        ScrollView scroll = new ScrollView(this); scroll.addView(terminalOutput);
        pageBody.addView(scroll, margins(-1, dp(150), 0, dp(8), 0, dp(8)));
        EditText command = new EditText(this); command.setSingleLine(true); command.setTextColor(Color.WHITE); command.setHintTextColor(MUTED);
        command.setHint("Alpine-Befehl eingeben");
        // Shell syntax must not be autocorrected by Android's text IME.
        command.setInputType(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL); row.addView(command, new LinearLayout.LayoutParams(0, dp(54), 1));
        Button send = button("Senden"); send.setEnabled(running); row.addView(send, margins(dp(140), dp(54), 0, 0, 0, 0));
        send.setOnClickListener(v -> {
            if (vmService != null && command.length() > 0) {
                vmService.sendCommand(command.getText().toString()); command.setText("");
                uiHandler.postDelayed(() -> { if (terminalOutput != null) terminalOutput.setText(vmService.readLog()); }, 500);
            }
        });
        Button refresh = button("Log aktualisieren"); refresh.setOnClickListener(v -> { if (vmService != null) terminalOutput.setText(vmService.readLog()); });
        pageBody.addView(row);
        pageBody.addView(refresh, margins(dp(220), dp(52), 0, dp(8), 0, 0));
    }

    private void docker() {
        boolean running = vmService != null && vmService.isRunning();
        card("DOCKER ENGINE", running ? "Alpine-VM läuft" : "VM nicht gestartet",
                "Nur lesende Diagnoseaktionen: Engine-Status, Containerliste, Image-Liste und Daemon-Log.");

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        Button status = button("Engine-Status");
        Button containers = button("Container");
        Button images = button("Images");
        Button daemonLog = button("Daemon-Log");
        Button[] buttons = {status, containers, images, daemonLog};
        for (Button action : buttons) {
            action.setEnabled(running);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1);
            lp.setMargins(dp(4), dp(8), dp(4), 0);
            controls.addView(action, lp);
        }
        pageBody.addView(controls, new LinearLayout.LayoutParams(-1, dp(60)));

        TextView output = label(vmService == null ? "Warte auf VM-Service…" : readDockerConsoleLog(), 12,
                Color.rgb(205, 215, 226), false);
        output.setPadding(dp(14), dp(10), dp(14), dp(10));
        output.setBackground(round(Color.rgb(7, 10, 14), 12));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(output);
        pageBody.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));

        status.setOnClickListener(v -> runDockerDiagnostic(output, scroll, "timeout 15 docker info -f '{{.ServerVersion}} {{.Driver}} {{.CgroupVersion}} {{.NCPU}}'"));
        containers.setOnClickListener(v -> runDockerDiagnostic(output, scroll, "docker ps -a"));
        images.setOnClickListener(v -> runDockerDiagnostic(output, scroll, "docker images"));
        daemonLog.setOnClickListener(v -> runDockerDiagnostic(output, scroll, "tail -n 25 /var/log/dockerd.log"));
    }

    private String readDockerConsoleLog() {
        if (vmService == null) return "Warte auf VM-Service…";
        String log = vmService.readLog();
        int maxChars = 6000;
        return log.length() <= maxChars ? log : "…\n" + log.substring(log.length() - maxChars);
    }

    private void runDockerDiagnostic(TextView output, ScrollView scroll, String command) {
        if (vmService == null || !vmService.isRunning()) {
            output.setText("VM nicht gestartet. Starte zuerst die Alpine-VM.");
            return;
        }
        vmService.sendCommand(command);
        output.setText(readDockerConsoleLog());
        final long deadline = android.os.SystemClock.uptimeMillis() + 45000;
        Runnable refresh = new Runnable() {
            @Override public void run() {
                if (output.getWindowToken() == null || vmService == null) return;
                output.setText(readDockerConsoleLog());
                scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                if (android.os.SystemClock.uptimeMillis() < deadline) uiHandler.postDelayed(this, 1000);
            }
        };
        uiHandler.postDelayed(refresh, 500);
    }

    private void sharedFolder() {
        pageBody.addView(label("ANDROID ↔ ALPINE · VIRTIO-9P", 18, Color.WHITE, true), margins(-1, dp(46), 0, dp(34), 0, dp(4)));
        String saved = prefs.getString("shared_uri", "");
        TextView status = label(saved.isEmpty() ? "Noch kein Android-Ordner ausgewählt" : "Android-Ordnerfreigabe erteilt", 16, MUTED, false);
        status.setPadding(dp(4), dp(4), dp(4), dp(4));
        pageBody.addView(status);

        Button pick = button(saved.isEmpty() ? "Shared Folder auswählen" : "Anderen Ordner auswählen");
        pick.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, PICK_SHARED_FOLDER);
        });
        pageBody.addView(pick, margins(dp(320), dp(48), 0, 0, 0, dp(4)));

        pageBody.addView(label("Gastpfad: /mnt/shared · manueller SAF-Abgleich", 15, MUTED, false), margins(-1, dp(32), 0, 0, 0, dp(2)));
        Button toGuest = button("Android-Ordner → VM synchronisieren");
        toGuest.setOnClickListener(v -> runShareSync(status, true));
        pageBody.addView(toGuest, margins(dp(430), dp(48), 0, 0, 0, dp(4)));
        Button fromGuest = button("VM → Android-Ordner sichern");
        fromGuest.setOnClickListener(v -> runShareSync(status, false));
        pageBody.addView(fromGuest, margins(dp(430), dp(48), 0, 0, 0, dp(4)));
        if (!saved.isEmpty()) {
            Button clear = button("Ordnerfreigabe entfernen");
            clear.setOnClickListener(v -> {
                try { getContentResolver().releasePersistableUriPermission(Uri.parse(saved), Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
                catch (SecurityException ignored) { }
                prefs.edit().remove("shared_uri").apply();
                event("Shared-Folder-Freigabe entfernt");
                sharedFolder();
            });
            pageBody.addView(clear, margins(dp(320), dp(44), 0, 0, 0, dp(4)));
        }
        pageBody.addView(label("Kopiert manuell in beide Richtungen; Löschungen bleiben erhalten. Limit: 128 MiB / 2.000 Dateien je Abgleich.", 13, MUTED, false), margins(-1, dp(40), 0, dp(4), 0, dp(2)));
    }

    private static final long MAX_SHARED_SYNC_BYTES = 128L * 1024L * 1024L;
    private static final int MAX_SHARED_SYNC_ITEMS = 2000;

    private static final class ShareSyncTally { long bytes; int items; }

    private void runShareSync(TextView status, boolean toGuest) {
        if (shareSyncBusy) { status.setText("Ein Abgleich läuft bereits."); return; }
        shareSyncBusy = true;
        String raw = prefs.getString("shared_uri", "");
        if (raw.isEmpty()) { shareSyncBusy = false; status.setText("Zuerst einen Android-Ordner auswählen."); return; }
        Uri tree = Uri.parse(raw);
        status.setText(toGuest ? "Android-Dateien werden zur VM kopiert…" : "VM-Dateien werden in Android gesichert…");
        new Thread(() -> {
            try {
                File staging = new File(getFilesDir(), "shared");
                if (!staging.exists() && !staging.mkdirs()) throw new IllegalStateException("Staging-Ordner nicht erstellbar");
                ShareSyncTally tally = new ShareSyncTally();
                Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                if (toGuest) copySafToStaging(tree, root, staging, tally, 0);
                else copyStagingToSaf(tree, root, staging, tally, 0);
                uiHandler.post(() -> {
                    shareSyncBusy = false;
                    status.setText(String.format(Locale.ROOT, "%s: %d Dateien, %.1f MiB", toGuest ? "VM-Freigabe aktualisiert" : "Android-Ordner aktualisiert", tally.items, tally.bytes / 1048576.0));
                });
                event(toGuest ? "Shared Folder nach Alpine synchronisiert" : "Shared Folder aus Alpine gesichert");
            } catch (Exception e) {
                uiHandler.post(() -> { shareSyncBusy = false; status.setText("Synchronisierung fehlgeschlagen: " + e.getMessage()); });
            }
        }, toGuest ? "shared-saf-to-vm" : "shared-vm-to-saf").start();
    }

    private void copySafToStaging(Uri tree, Uri parent, File destination, ShareSyncTally tally, int depth) throws Exception {
        if (depth > 32) throw new IllegalStateException("Ordnerstruktur zu tief");
        if (!destination.exists() && !destination.mkdirs()) throw new IllegalStateException("Gastfreigabe nicht erstellbar");
        if (java.nio.file.Files.isSymbolicLink(destination.toPath())) throw new IllegalStateException("Symlink im Gast-Staging wird abgelehnt");
        String stagingRoot = new File(getFilesDir(), "shared").getCanonicalPath();
        if (!destination.getCanonicalPath().equals(stagingRoot) && !destination.getCanonicalPath().startsWith(stagingRoot + File.separator)) throw new IllegalStateException("Pfad außerhalb der Gastfreigabe");
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent));
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE};
        try (Cursor cursor = getContentResolver().query(children, columns, null, null, null)) {
            if (cursor == null) throw new IllegalStateException("Android-Dokumentanbieter antwortet nicht");
            while (cursor.moveToNext()) {
                Uri child = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
                String name = safeSharedName(cursor.getString(1));
                File target = new File(destination, name);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                    if (target.exists() && !target.isDirectory()) throw new IllegalStateException("Datei/Ordner-Konflikt: " + name);
                    copySafToStaging(tree, child, target, tally, depth + 1);
                } else {
                    if (java.nio.file.Files.isSymbolicLink(target.toPath()) || !target.getCanonicalPath().startsWith(stagingRoot + File.separator)) throw new IllegalStateException("Unsicherer Gastpfad: " + name);
                    tally.items++;
                    checkShareTally(tally);
                    try (InputStream input = getContentResolver().openInputStream(child);
                         OutputStream output = new FileOutputStream(target, false)) {
                        if (input == null) throw new IllegalStateException("Datei nicht lesbar: " + name);
                        copyBounded(input, output, tally);
                    }
                }
            }
        }
    }

    private void copyStagingToSaf(Uri tree, Uri parent, File source, ShareSyncTally tally, int depth) throws Exception {
        if (depth > 32) throw new IllegalStateException("Ordnerstruktur zu tief");
        File[] children = source.listFiles();
        if (children == null) throw new IllegalStateException("Gastfreigabe nicht lesbar");
        for (File child : children) {
            String name = safeSharedName(child.getName());
            if (java.nio.file.Files.isSymbolicLink(child.toPath())) continue;
            Uri target = findSafChild(tree, parent, name);
            if (child.isDirectory()) {
                if (target == null) target = DocumentsContract.createDocument(getContentResolver(), parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
                if (target != null) copyStagingToSaf(tree, target, child, tally, depth + 1);
            } else if (child.isFile()) {
                tally.items++;
                checkShareTally(tally);
                if (target == null) target = DocumentsContract.createDocument(getContentResolver(), parent, sharedMimeType(name), name);
                if (target == null) throw new IllegalStateException("SAF-Datei nicht erstellbar: " + name);
                try (InputStream input = new FileInputStream(child);
                     OutputStream output = getContentResolver().openOutputStream(target, "wt")) {
                    if (output == null) throw new IllegalStateException("Android-Zieldatei nicht beschreibbar: " + name);
                    copyBounded(input, output, tally);
                }
            }
        }
    }

    private Uri findSafChild(Uri tree, Uri parent, String name) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent));
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = getContentResolver().query(children, columns, null, null, null)) {
            if (cursor == null) return null;
            while (cursor.moveToNext()) {
                if (name.equals(cursor.getString(1))) return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
            }
        } catch (Exception ignored) { }
        return null;
    }

    private String safeSharedName(String name) {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..") || name.contains("/") || name.contains("\\\\") || name.indexOf(0) >= 0)
            throw new IllegalArgumentException("Ungültiger Dateiname in Freigabe");
        return name;
    }

    private String sharedMimeType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".log") || lower.endsWith(".sh") || lower.endsWith(".conf")) return "text/plain";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    private void checkShareTally(ShareSyncTally tally) {
        if (tally.items > MAX_SHARED_SYNC_ITEMS) throw new IllegalStateException("Mehr als 2.000 Dateien");
        if (tally.bytes > MAX_SHARED_SYNC_BYTES) throw new IllegalStateException("Abgleich überschreitet 128 MiB");
    }

    private void copyBounded(InputStream input, OutputStream output, ShareSyncTally tally) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) {
            tally.bytes += count;
            checkShareTally(tally);
            output.write(buffer, 0, count);
        }
    }

    private void resources() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout previousBody = pageBody;
        pageBody = content;
        card("VM-RESSOURCEN", "Zielwerte für den VM-Start", "Gespeicherte Werte werden beim nächsten VM-Start angewendet.");
        int cores = prefs.getInt("vcpu", 2);
        int ram = prefs.getInt("ram_mb", 1024);
        settingSlider("vCores", cores, 1, 4, value -> prefs.edit().putInt("vcpu", value).apply(), "vCPU");
        settingSlider("RAM", ram, 512, 1536, value -> prefs.edit().putInt("ram_mb", value).apply(), "MB");
        pageBody = previousBody;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(content);
        pageBody.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void logs() {
        TextView logOutput = label(AppEventLog.read(this), 13, Color.rgb(205, 215, 226), false);
        logOutput.setPadding(dp(14), dp(10), dp(14), dp(10));
        logOutput.setBackground(round(Color.rgb(7, 10, 14), 12));
        ScrollView logScroll = new ScrollView(this);
        logScroll.addView(logOutput);
        pageBody.addView(logScroll, margins(-1, dp(220), 0, dp(4), 0, dp(8)));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        Button appLog = button("App-Log");
        Button vmLog = button("Alpine-VM-Log");
        Button refresh = button("Aktualisieren");
        LinearLayout.LayoutParams control = new LinearLayout.LayoutParams(0, dp(48), 1);
        controls.addView(appLog, control);
        LinearLayout.LayoutParams vmControl = new LinearLayout.LayoutParams(0, dp(48), 1);
        vmControl.setMargins(dp(8), 0, 0, 0); controls.addView(vmLog, vmControl);
        LinearLayout.LayoutParams refreshControl = new LinearLayout.LayoutParams(0, dp(48), 1);
        refreshControl.setMargins(dp(8), 0, 0, 0); controls.addView(refresh, refreshControl);
        pageBody.addView(controls, margins(-1, dp(52), 0, 0, 0, dp(8)));

        boolean[] vmSelected = {false};
        appLog.setOnClickListener(v -> { vmSelected[0] = false; logOutput.setText(AppEventLog.read(this)); });
        vmLog.setOnClickListener(v -> {
            vmSelected[0] = true;
            logOutput.setText(vmService == null ? AlpineBootProbe.readLog(this) : vmService.readLog());
        });
        refresh.setOnClickListener(v -> logOutput.setText(vmSelected[0]
                ? (vmService == null ? AlpineBootProbe.readLog(this) : vmService.readLog())
                : AppEventLog.read(this)));
        card("LOG-QUELLEN", "App und Alpine-VM", "App-Ereignisse bleiben app-privat gespeichert; VM-Ausgabe enthält Kernel und serielle Konsole.");
    }

    private void settings() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout previousBody = pageBody;
        pageBody = content;
        Switch boot = new Switch(this);
        boot.setText("App-Autostart beim Shield-Boot");
        boot.setTextColor(Color.WHITE);
        boot.setTextSize(18);
        boot.setChecked(prefs.getBoolean("autostart", false));
        boot.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean("autostart", checked).apply();
            event(checked ? "App-Autostart aktiviert" : "App-Autostart deaktiviert");
        });
        pageBody.addView(boot, margins(-1, dp(52), 0, 0, 0, dp(4)));

        boolean overlayAllowed = Settings.canDrawOverlays(this);
        card("HINTERGRUNDSTART", overlayAllowed ? "Systemfreigabe aktiv" : "Systemfreigabe erforderlich",
                overlayAllowed
                        ? "Freigabe erteilt. Firetraps nutzt sie ausschließlich als Android-Ausnahme, um den Bootstart zu versuchen; schwebende Fenster werden nicht gezeichnet."
                        : "Android blockiert den sichtbaren App-Start aus dem Hintergrund. Erforderlich ist die separate Freigabe „Über anderen Apps einblenden“; Firetraps zeigt damit selbst keine schwebenden Fenster an.");
        Button overlaySettings = button(overlayAllowed
                ? "Overlay-Systemfreigabe verwalten"
                : "Freigabe „Über anderen Apps einblenden“ öffnen");
        overlaySettings.setOnClickListener(v -> openOverlayPermissionSettings());
        pageBody.addView(overlaySettings, margins(-1, dp(52), 0, 0, 0, dp(4)));

        Switch vmBoot = new Switch(this);
        vmBoot.setText("Alpine-VM-Autostart beim Shield-Boot");
        vmBoot.setTextColor(Color.WHITE);
        vmBoot.setTextSize(18);
        vmBoot.setChecked(prefs.getBoolean("vm_autostart", false));
        vmBoot.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean("vm_autostart", checked).apply();
            event(checked ? "VM-Autostart aktiviert" : "VM-Autostart deaktiviert");
        });
        pageBody.addView(vmBoot, margins(-1, dp(52), 0, 0, 0, dp(4)));

        Button homeSettings = button("Firetraps als TV-Startbildschirm wählen");
        homeSettings.setOnClickListener(v -> {
            Intent home = new Intent("android.settings.HOME_SETTINGS");
            if (home.resolveActivity(getPackageManager()) == null) {
                home = new Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS");
            }
            try {
                startActivity(home);
            } catch (android.content.ActivityNotFoundException e) {
                new AlertDialog.Builder(this).setTitle("Startbildschirm-Einstellung nicht verfügbar")
                        .setMessage("Wähle Firetraps in den Android-TV-Einstellungen unter Apps → Standard-Apps → Start-App aus.")
                        .setPositiveButton("OK", null).show();
            }
        });
        pageBody.addView(homeSettings, margins(-1, dp(52), 0, 0, 0, dp(4)));
        card("TV-STARTBILDSCHIRM", "Experimentelle HOME-Auswahl",
                "Firetraps erscheint als Android-HOME-App. Beim SHIELD-Kaltstart startete danach dennoch Google TV; die Auswahl ist hier nicht als funktionierender App-Autostart bestätigt.");

        card("SSH-ZUGANG", "Public Key für root", "Ersetzt den Schlüssel auf der persistenten Gast-Disk.");
        EditText sshKey = new EditText(this);
        sshKey.setSingleLine(true);
        sshKey.setTextColor(Color.WHITE);
        sshKey.setHintTextColor(MUTED);
        sshKey.setHint("ssh-ed25519 AAAA… [Kommentar]");
        sshKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pageBody.addView(sshKey, margins(-1, dp(54), 0, dp(2), 0, dp(6)));
        Button saveKey = button("SSH-Key im Gast ersetzen");
        saveKey.setOnClickListener(v -> {
            boolean saved = vmService != null && vmService.installSshPublicKey(sshKey.getText().toString());
            new AlertDialog.Builder(this).setTitle(saved ? "SSH-Key übernommen" : "SSH-Key nicht übernommen")
                    .setMessage(saved ? "Key gespeichert. SSH: Shield-Port 2222." : "VM starten und einen gültigen ed25519-, RSA- oder ECDSA-Public-Key eingeben.")
                    .setPositiveButton("OK", null).show();
            if (saved) sshKey.setText("");
        });
        pageBody.addView(saveKey, margins(dp(300), dp(52), 0, 0, 0, dp(6)));

        pageBody = previousBody;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(content);
        pageBody.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void openOverlayPermissionSettings() {
        Intent overlay = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        if (overlay.resolveActivity(getPackageManager()) == null) {
            overlay = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
        }
        overlaySettingsOpen = true;
        try {
            startActivity(overlay);
        } catch (android.content.ActivityNotFoundException e) {
            overlaySettingsOpen = false;
            new AlertDialog.Builder(this)
                    .setTitle("Systemfreigabe nicht verfügbar")
                    .setMessage("Öffne Android-Einstellungen → Apps → Spezieller App-Zugriff → Über anderen Apps einblenden und erlaube Firetraps den Hintergrundstart.")
                    .setPositiveButton("OK", null)
                    .show();
        }
    }

    private interface ValueChange { void changed(int value); }

    private void settingSlider(String title, int value, int min, int max, ValueChange callback, String unit) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));
        box.setBackground(round(PANEL, 14));
        TextView text = label(title + ": " + value + " " + unit, 18, Color.WHITE, true);
        box.addView(text, new LinearLayout.LayoutParams(-1, dp(32)));
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int stepped = title.equals("RAM") ? min + (progress / 256) * 256 : min + progress;
                text.setText(title + ": " + stepped + " " + unit);
                if (fromUser) callback.changed(stepped);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        box.addView(bar);
        pageBody.addView(box, margins(-1, dp(88), 0, 0, 0, dp(10)));
    }

    private void rowCards(String[][] data) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] entry : data) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(14), dp(13), dp(14), dp(13));
            item.setBackground(round(PANEL, 16));
            item.addView(label(entry[0], 12, ACCENT, true));
            item.addView(label(entry[1], 15, Color.WHITE, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(78), 1);
            lp.setMargins(0, dp(12), dp(10), dp(4));
            row.addView(item, lp);
        }
        pageBody.addView(row);
    }

    private void card(String eyebrow, String title, String body) { card(eyebrow, title, body, ACCENT); }

    private void card(String eyebrow, String title, String body, int accent) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(19), dp(14), dp(19), dp(14));
        panel.setBackground(round(PANEL, 18));
        TextView top = label(eyebrow, 12, accent, true);
        TextView main = label(title, 21, Color.WHITE, true);
        TextView detail = label(body, 15, MUTED, false);
        panel.addView(top);
        panel.addView(main, margins(-1, dp(34), 0, dp(3), 0, 0));
        panel.addView(detail, new LinearLayout.LayoutParams(-1, -2));
        pageBody.addView(panel, margins(-1, -2, 0, 0, 0, dp(8)));
    }

    private void note(String text) {
        TextView view = label(text, 15, MUTED, false);
        view.setPadding(dp(14), dp(10), dp(14), dp(10));
        view.setBackground(round(Color.rgb(19, 24, 33), 14));
        pageBody.addView(view, margins(-1, -2, 0, dp(12), 0, 0));
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setFocusable(true);
        b.setBackground(round(Color.rgb(36, 44, 56), 12));
        b.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(round(hasFocus ? Color.rgb(53, 75, 73) : Color.rgb(36, 44, 56), 12)));
        return b;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private LinearLayout.LayoutParams margins(int width, int height, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void event(String message) {
        AppEventLog.append(this, message);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_SHARED_FOLDER && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            getContentResolver().takePersistableUriPermission(uri, data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
            prefs.edit().putString("shared_uri", uri.toString()).apply();
            event("Shared-Folder ausgewählt");
            showPage(2);
        }
    }
}
