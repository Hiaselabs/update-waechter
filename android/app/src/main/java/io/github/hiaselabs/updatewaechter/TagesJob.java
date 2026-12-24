package io.github.hiaselabs.updatewaechter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Prüft einmal am Tag im WLAN und meldet sich nur, wenn es Updates gibt, die noch nicht gemeldet wurden. */
public class TagesJob extends JobService {
    private static final int ID = 1;
    private static final String KANAL = "updates";

    static void plane(Context c, boolean an) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (!an) { js.cancel(ID); return; }
        if (js.getPendingJob(ID) != null) return;
        js.schedule(new JobInfo.Builder(ID, new ComponentName(c, TagesJob.class))
                .setPeriodic(24 * 60 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build());
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean nochmal = false;
            try {
                Pruefer p = new Pruefer(this);
                melde(p, p.pruefe((x, t) -> { }));
            } catch (Exception e) {
                nochmal = true;
            }
            jobFinished(params, nochmal);
        }, "taeglich").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    private void melde(Pruefer p, JSONObject erg) throws Exception {
        List<String> namen = new ArrayList<>();
        StringBuilder stand = new StringBuilder();
        JSONArray apps = erg.getJSONArray("apps");
        for (int i = 0; i < apps.length(); i++) {
            JSONObject a = apps.getJSONObject(i);
            if (!a.getString("st").equals("update")) continue;
            namen.add(a.getString("n"));
            stand.append(a.getString("p")).append('=').append(a.getString("neu")).append(';');
        }
        if (namen.isEmpty() || stand.toString().equals(p.prefs.getString("gemeldet", ""))) return;
        p.prefs.edit().putString("gemeldet", stand.toString()).apply();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(KANAL, "Neue Updates", NotificationManager.IMPORTANCE_LOW));
        PendingIntent auf = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        String text = String.join(", ", namen);
        nm.notify(1, new Notification.Builder(this, KANAL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(namen.size() == 1 ? "1 Update" : namen.size() + " Updates")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(auf).setAutoCancel(true).build());
    }
}
