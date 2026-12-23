package com.androidharness.productlens;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;

/** Загружает модель FLUX и обрабатывает фото в фоне, показывая ход работы в уведомлении. */
public class FluxService extends Service {

    /** Работу отменил пользователь. */
    static final class Cancelled extends RuntimeException { }

    static final String DOWNLOAD = "download", EDIT = "edit", STOP = "stop";
    static final String PHOTO = "photo", PROMPT = "prompt", KEEP = "keep", GPU = "gpu";

    private static final String CHANNEL = "flux";
    private static final int NOTE_ID = 7;

    private final FluxStatus status = new FluxStatus();
    private volatile boolean cancelled;
    private Thread worker;

    static void start(Context c, Intent i) {
        c.startForegroundService(i.setClass(c, FluxService.class));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(final Intent intent, int flags, final int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            cancelled = true;
            if (worker == null) stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTE_ID, notification("Подготовка", 0));
        if (worker != null) return START_NOT_STICKY;
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        status.state = FluxStatus.RUNNING;
        status.started = System.currentTimeMillis();
        report("Подготовка", 0);
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                work(intent);
            }
        }, "flux");
        worker.start();
        return START_NOT_STICKY;
    }

    private void work(Intent intent) {
        PowerManager.WakeLock lock = ((PowerManager) getSystemService(POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tovargid:flux");
        lock.acquire(6 * 60 * 60 * 1000L);
        Thread pulse = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    while (true) {
                        Thread.sleep(3000);
                        if (status.running()) status.write(FluxService.this);
                    }
                } catch (InterruptedException ignored) {
                    // Работа закончена
                }
            }
        }, "flux-pulse");
        pulse.start();
        String state = FluxStatus.DONE;
        String text;
        try {
            text = DOWNLOAD.equals(intent.getAction()) ? download() : edit(intent);
        } catch (Cancelled e) {
            state = FluxStatus.CANCELLED;
            text = "Остановлено";
        } catch (Throwable e) {
            state = FluxStatus.ERROR;
            text = "Ошибка: " + (e.getMessage() != null ? e.getMessage() : e.toString());
        }
        pulse.interrupt();
        status.state = state;
        status.text = text;
        status.write(this);
        lock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private String download() throws Exception {
        FluxModel.download(FluxModel.dir(this), new FluxModel.Progress() {
            @Override
            public void bytes(String text, long done, long total) {
                report(text + ": " + FluxModel.gb(done) + " из " + FluxModel.gb(total) + " ГБ", (int) (done * 1000 / total));
            }
        });
        return "Модель загружена";
    }

    private String edit(Intent in) throws Exception {
        File photo = new File(in.getStringExtra(PHOTO));
        File card = photo.getParentFile().getParentFile();
        File outDir = new File(card, "Фото_ИИ");
        if (!outDir.exists() && !outDir.mkdirs()) throw new IOException("не удалось создать папку " + outDir.getName());
        String base = photo.getName().replaceAll("\\.png$", "") + "_"
                + new java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.US).format(new java.util.Date());

        FluxImages images = new FluxImages(photo);
        int[] result;
        try (LiteRtRunner runner = new LiteRtRunner(FluxModel.dir(this), in.getBooleanExtra(GPU, true));
             InputStream host = getAssets().open("flux_host.bin")) {
            result = new FluxPipeline(FluxModel.dir(this), host, runner, new FluxPipeline.Progress() {
                @Override
                public void step(String stage, int done, int total) {
                    report(stage, done * 1000 / total);
                }
            }).edit(images.modelInput(), in.getStringExtra(PROMPT), System.nanoTime());
        }
        File out = new File(outDir, base + (in.getBooleanExtra(KEEP, true) ? ".jpg" : "_256.jpg"));
        if (in.getBooleanExtra(KEEP, true)) images.saveComposite(result, out);
        else FluxImages.saveRaw(result, out);
        status.result = out.getAbsolutePath();
        int copied = MainActivity.exportFiles(this, card, card.getName(), Collections.singletonList(out));
        long sec = (System.currentTimeMillis() - status.started) / 1000;
        return "Готово за " + sec / 60 + " мин " + sec % 60 + " с" + (copied > 0
                ? ". Фото сохранено в Загрузки/ТоварГид/" + card.getName() + "/Фото_ИИ" : "");
    }

    /** Точка отмены: вызывается между графами и порциями загрузки. */
    private void report(String text, int progress) {
        if (cancelled) throw new Cancelled();
        status.text = text;
        status.progress = progress;
        status.write(this);
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE_ID, notification(text, progress));
    }

    private Notification notification(String text, int progress) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "ИИ-обработка фото", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, FluxActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle("ТоварГид: ИИ-обработка")
                .setContentText(text)
                .setProgress(1000, progress, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .build();
    }
}
