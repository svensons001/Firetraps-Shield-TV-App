package de.firetraps.toolapp;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "FiretrapsBoot";
    private static final String ACTION_DELAYED_APP_START = "de.firetraps.toolapp.DELAYED_APP_START";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        Log.i(TAG, "Receiver entered action=" + action);
        String actionLabel = Intent.ACTION_BOOT_COMPLETED.equals(action) ? "BOOT_COMPLETED"
                : Intent.ACTION_USER_UNLOCKED.equals(action) ? "USER_UNLOCKED"
                : "DELAYED_APP_START";
        AppEventLog.append(context, "BootReceiver empfangen: " + actionLabel);
        boolean bootAction = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);
        boolean unlockAction = Intent.ACTION_USER_UNLOCKED.equals(action);
        boolean delayedAppStart = ACTION_DELAYED_APP_START.equals(action);
        if (!bootAction && !unlockAction && !delayedAppStart) return;
        SharedPreferences prefs = context.getSharedPreferences("firetraps", Context.MODE_PRIVATE);
        boolean appAutostart = prefs.getBoolean("autostart", false);
        boolean vmAutostart = prefs.getBoolean("vm_autostart", false);
        Log.i(TAG, "Preferences appAutostart=" + appAutostart + " vmAutostart=" + vmAutostart
                + " overlayAllowed=" + Settings.canDrawOverlays(context));
        if (delayedAppStart) {
            if (appAutostart) {
                if (!Settings.canDrawOverlays(context)) {
                    Log.w(TAG, "Delayed app start blocked: overlay permission missing");
                    AppEventLog.append(context, "App-Autostart blockiert: SYSTEM_ALERT_WINDOW fehlt");
                    return;
                }
                Intent launch = new Intent(context, MainActivity.class);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                try {
                    context.startActivity(launch);
                    Log.i(TAG, "Delayed activity start requested");
                    AppEventLog.append(context, "App-Autostart: Activity-Start angefordert");
                } catch (RuntimeException e) {
                    Log.e(TAG, "Delayed activity start blocked: " + e.getClass().getSimpleName());
                    AppEventLog.append(context, "App-Autostart blockiert: " + e.getClass().getSimpleName());
                }
            } else {
                AppEventLog.append(context, "Verzögerter App-Start übersprungen: Autostart aus");
            }
            return;
        }
        if (bootAction && vmAutostart) {
            AppEventLog.append(context, "VM-Autostart angefordert");
            Intent startVm = new Intent(context, AlpineVmService.class)
                    .setAction(AlpineVmService.ACTION_START)
                    .putExtra("cpus", prefs.getInt("vcpu", 2))
                    .putExtra("ram_mb", prefs.getInt("ram_mb", 1024));
            if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(startVm);
            else context.startService(startVm);
        }
        if (appAutostart && (bootAction || unlockAction)) {
            if (!Settings.canDrawOverlays(context)) {
                Log.w(TAG, "App start not scheduled: overlay permission missing");
                AppEventLog.append(context, "App-Autostart nicht geplant: SYSTEM_ALERT_WINDOW fehlt");
                return;
            }
            Log.i(TAG, "Scheduling delayed app start after " + actionLabel);
            AppEventLog.append(context, "App-Autostart: verzögerter Start nach " + actionLabel + " geplant");
            Intent delayed = new Intent(context, BootReceiver.class).setAction(ACTION_DELAYED_APP_START);
            PendingIntent pending = PendingIntent.getBroadcast(context, 41, delayed,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarms != null) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                        System.currentTimeMillis() + 120_000L, pending);
                Log.i(TAG, "Delayed app start alarm scheduled");
            } else {
                Log.e(TAG, "AlarmManager unavailable; delayed app start not scheduled");
            }
        }
    }
}
