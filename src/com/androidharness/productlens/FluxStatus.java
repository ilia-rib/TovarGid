package com.androidharness.productlens;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * Состояние фоновой работы FLUX в файле. Служба живёт в отдельном процессе: если драйвер видеоядра
 * или нехватка памяти его уронят, приложение останется открытым и увидит, что пульс пропал.
 */
final class FluxStatus {

    static final String RUNNING = "running", DONE = "done", ERROR = "error", CANCELLED = "cancelled";
    private static final long STALE_MS = 20000;

    String state = "";
    String text = "";
    /** 0–1000. */
    int progress;
    String result = "";
    long started;
    long updated;

    private static File file(Context c) {
        return new File(c.getFilesDir(), "flux_status.json");
    }

    synchronized void write(Context c) {
        updated = System.currentTimeMillis();
        try {
            JSONObject o = new JSONObject();
            o.put("state", state).put("text", text).put("progress", progress)
                    .put("result", result).put("started", started).put("updated", updated);
            File tmp = new File(file(c).getPath() + ".tmp");
            try (FileOutputStream os = new FileOutputStream(tmp)) {
                os.write(o.toString().getBytes("UTF-8"));
            }
            tmp.renameTo(file(c));
        } catch (Exception ignored) {
            // Состояние запишется со следующим пульсом
        }
    }

    static FluxStatus read(Context c) {
        FluxStatus s = new FluxStatus();
        File f = file(c);
        if (!f.exists()) return s;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            new java.io.DataInputStream(in).readFully(b);
            JSONObject o = new JSONObject(new String(b, "UTF-8"));
            s.state = o.optString("state");
            s.text = o.optString("text");
            s.progress = o.optInt("progress");
            s.result = o.optString("result");
            s.started = o.optLong("started");
            s.updated = o.optLong("updated");
        } catch (Exception e) {
            return s;
        }
        if (s.running() && System.currentTimeMillis() - s.updated > STALE_MS) {
            s.state = ERROR;
            s.text = "Система остановила обработку на этапе «" + s.text + "». Скорее всего, не хватило памяти "
                    + "или не справилось видеоядро: закройте другие приложения или смените способ расчёта.";
        }
        return s;
    }

    boolean running() {
        return RUNNING.equals(state);
    }
}
