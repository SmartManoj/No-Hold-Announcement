package com.smartmanoj.noholdannouncement;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.companion.AssociationInfo;
import android.companion.CompanionDeviceManager;
import android.companion.CompanionDeviceService;
import android.companion.DevicePresenceEvent;
import android.companion.ObservingDevicePresenceRequest;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.List;

/**
 * Tells the user when the pairing is gone. Android then stops showing calls to this app, and nothing
 * else says so: for example, "Forget" on the paired device in the Bluetooth settings removes it.
 *
 * Android 16 QPR2+ reports the removal at once ({@link Watch}). For older versions, and as a backup,
 * {@link Check} looks every 6 hours.
 */
final class PairingAlert {
    private static final int EVENT_ASSOCIATION_REMOVED = 6; // in DevicePresenceEvent since SDK 36.1
    private static final int SDK_36_1 = 3_600_001;          // Build.VERSION_CODES_FULL.BAKLAVA_1
    private static final int ID = 1;
    private static final long CHECK_MS = 6 * 60 * 60 * 1000L;

    private PairingAlert() {}

    /**
     * Did the user decide about notifications, in our question or in the Android settings? Since
     * Android 15, the watch role gives that permission too, and takes it away together with the
     * pairing: exactly when the alert needs it. What the user decided stays.
     */
    static boolean userDecided(Context c) {
        return c.getSharedPreferences("p", Context.MODE_PRIVATE).getBoolean("notify_decided", false);
    }

    static void setUserDecided(Context c) {
        c.getSharedPreferences("p", Context.MODE_PRIVATE).edit().putBoolean("notify_decided", true).apply();
    }

    /** Paired: get ready to notice a removal. Not paired any more: show the alert, once. */
    static void update(Context c) {
        SharedPreferences prefs = c.getSharedPreferences("p", Context.MODE_PRIVATE);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        List<AssociationInfo> pairings = c.getSystemService(CompanionDeviceManager.class).getMyAssociations();
        if (!pairings.isEmpty()) {
            prefs.edit().putBoolean("paired", true).apply();
            nm.cancel(ID);
            watch(c, pairings);
        } else if (prefs.getBoolean("paired", false) && nm.areNotificationsEnabled()) {
            show(c, nm);
            prefs.edit().putBoolean("paired", false).apply();
        }
    }

    private static void watch(Context c, List<AssociationInfo> pairings) {
        // Not before 36.1: Android would look for the device over Bluetooth, but never report a removal
        if (Build.VERSION.SDK_INT >= 36 && Build.VERSION.SDK_INT_FULL >= SDK_36_1) {
            for (AssociationInfo a : pairings) {
                c.getSystemService(CompanionDeviceManager.class).startObservingDevicePresence(
                        new ObservingDevicePresenceRequest.Builder().setAssociationId(a.getId()).build());
            }
        }
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(ID) == null) {
            jobs.schedule(new JobInfo.Builder(ID, new ComponentName(c, Check.class))
                    .setPeriodic(CHECK_MS).setPersisted(true).build());
        }
    }

    private static void show(Context c, NotificationManager nm) {
        nm.createNotificationChannel(new NotificationChannel("pairing", "Pairing alert",
                NotificationManager.IMPORTANCE_HIGH));
        String text = "Its pairing was removed, so it cannot hold your calls. Tap to pair again.";
        nm.notify(ID, new Notification.Builder(c, "pairing")
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(c.getString(R.string.app_name) + " is off")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, 0,
                        c.getPackageManager().getLaunchIntentForPackage(c.getPackageName()),
                        PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build());
    }

    public static class Watch extends CompanionDeviceService {
        @Override public void onDevicePresenceEvent(DevicePresenceEvent event) {
            if (event.getEvent() == EVENT_ASSOCIATION_REMOVED) update(this);
        }
    }

    /** Notifications went off. Still paired, so it was not the role: the user did it in the settings. */
    public static class Blocked extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            if (intent.getBooleanExtra(NotificationManager.EXTRA_BLOCKED_STATE, false)
                    && !c.getSystemService(CompanionDeviceManager.class).getMyAssociations().isEmpty()) {
                setUserDecided(c);
            }
        }
    }

    public static class Check extends JobService {
        @Override public boolean onStartJob(JobParameters params) {
            update(this);
            return false;
        }

        @Override public boolean onStopJob(JobParameters params) {
            return false;
        }
    }
}
