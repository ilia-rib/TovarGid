package com.androidharness.productlens;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Файлы модели FLUX.2 klein 4B (Apache-2.0): загрузка с докачкой и проверкой контрольной суммы. */
final class FluxModel {

    interface Progress {
        /** Вызывается по ходу загрузки; может бросить FluxService.Cancelled. */
        void bytes(String text, long done, long total);
    }

    private static final String BASE = "https://huggingface.co/litert-community/FLUX.2-klein-4B-LiteRT/resolve/"
            + "90aa12d558e07e468e91d7ec6d81a2e490eefb5b/";

    /** Путь, размер, SHA-256. */
    private static final String[][] FILES = {
            {"tokenizer/qwen_vocab.txt", "1521491", "38c4c4a8ba02d84a14fce484a2a7a115a55f258f029c012346ebe4d232f6d99e"},
            {"tokenizer/qwen_merges.txt", "1671838", "bbeef245f0b03a9613753068e5799c2496290005594c68f09eed68feedbe6d1f"},
            {"tokenizer/qwen_embed_fp16.bin", "777912320", "e9b98cc846d8e5be7a66847fc06a7a5cc14a1c88a9a8b3cc7c09e16134cc2b17"},
            {"ke_enc0.tflite", "912190032", "ce32c38c94df957a83c2ae805c2f04380e8429a2b0114b89c73bbceb425cccaf"},
            {"ke_enc1.tflite", "912190032", "18d1ffb8d4ab945c93a719fbd99315fce877e684bfe7eef1714a30f1a8768ce0"},
            {"ke_enc2.tflite", "912190032", "d48816e2d55c2e52cf6bd4c8c988736ea824065b185fb3922b727056d45cd801"},
            {"kce_prep.tflite", "166174032", "5644224c9c930cd79bb98122cf70e30cee6103f35e9ae8d73acfa0d0c254e43c"},
            {"kce_double0.tflite", "738689056", "e3e0291c91663e036593f684029c76b4465e794e2cd24c81a3701208852581bc"},
            {"kce_double1.tflite", "492461120", "448d0a707d6a5198c14b8dc43835347ec20a14168340abfa6f2924f17ea8a740"},
            {"kce_single0.tflite", "615367264", "2ae606dbd2b1f9632ae2886371a2c898d7454f46572de0957550a69d32973878"},
            {"kce_single1.tflite", "615367264", "65ede0c984f0b517d634454fc7908a4719b8447d8fb07b581a8945b79a3b3a0c"},
            {"kce_single2.tflite", "615367264", "1cdd6d806231ba24134ba6388cfb2e5b91a4c16a7c995e5f858694574b021350"},
            {"kce_single3.tflite", "615367264", "7640bb91c20757a110dc88c60344cff410e18f38dddd4028d2c4967f36d3660a"},
            {"kce_final.tflite", "19348608", "13d0b99ffd13f7483db371454c16fc5d73865f601596b323b23643d7c36f358d"},
            {"kv_vae_enc.tflite", "34872640", "a9d7435e01f1266d8024a887c7bfbe0f58736436e9c10f8566ee2561c5db9df6"},
            {"kv_vae.tflite", "50207984", "abbe9570b98aa65aba1e8d48faf2f5b6e37066118002d9e03f7aaa0f6b51eb86"}
    };

    private FluxModel() {}

    static File dir(Context c) {
        File ext = c.getExternalFilesDir(null);
        return new File(ext != null ? ext : c.getFilesDir(), "flux");
    }

    private static File local(File dir, String path) {
        return new File(dir, path.substring(path.lastIndexOf('/') + 1));
    }

    static long totalBytes() {
        long n = 0;
        for (String[] f : FILES) n += Long.parseLong(f[1]);
        return n;
    }

    /** Сколько уже скачано, включая недокачанный файл. */
    static long readyBytes(File dir) {
        long n = 0;
        for (String[] f : FILES) {
            File done = local(dir, f[0]);
            n += done.exists() ? done.length() : new File(done.getPath() + ".part").length();
        }
        return n;
    }

    static boolean isReady(File dir) {
        for (String[] f : FILES) if (local(dir, f[0]).length() != Long.parseLong(f[1])) return false;
        return true;
    }

    static void delete(File dir) {
        File[] list = dir.listFiles();
        if (list != null) for (File f : list) f.delete();
        dir.delete();
    }

    static void download(File dir, Progress p) throws Exception {
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("не удалось создать папку модели");
        long total = totalBytes();
        long free = dir.getUsableSpace();
        long left = total - readyBytes(dir);
        if (free < left + 500000000L) {
            throw new IOException("мало места: нужно ещё " + gb(left + 500000000L) + " ГБ, свободно " + gb(free) + " ГБ");
        }
        for (int i = 0; i < FILES.length; i++) {
            File out = local(dir, FILES[i][0]);
            long size = Long.parseLong(FILES[i][1]);
            if (out.length() == size) continue;
            String text = "Загрузка модели, файл " + (i + 1) + " из " + FILES.length;
            File part = new File(out.getPath() + ".part");
            for (int attempt = 1; ; attempt++) {
                try {
                    fetch(BASE + FILES[i][0], part, size, dir, text, p);
                    break;
                } catch (IOException e) {
                    if (attempt >= 5) throw e;
                }
                Thread.sleep(3000L * attempt);
            }
            p.bytes("Проверка файла " + (i + 1) + " из " + FILES.length, readyBytes(dir), total);
            if (!sha256(part).equals(FILES[i][2])) {
                part.delete();
                throw new IOException("файл " + out.getName() + " скачался с ошибкой, запустите загрузку ещё раз");
            }
            if (!part.renameTo(out)) throw new IOException("не удалось сохранить " + out.getName());
        }
    }

    private static void fetch(String url, File part, long size, File dir, String text, Progress p) throws IOException {
        long have = part.length();
        if (have > size) {
            part.delete();
            have = 0;
        }
        if (have == size) return;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            // Иначе Android сам запросит gzip, и размер с докачкой не сойдутся
            c.setRequestProperty("Accept-Encoding", "identity");
            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new IOException("сервер модели ответил HTTP " + code);
            boolean append = code == 206;
            long total = totalBytes();
            long base = readyBytes(dir) - (append ? 0 : have);
            long got = 0;
            long last = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream os = new FileOutputStream(part, append)) {
                byte[] buf = new byte[1 << 17];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    got += n;
                    if (got - last > 4000000) {
                        last = got;
                        p.bytes(text, base + got, total);
                    }
                }
            }
            if (part.length() != size) throw new IOException("соединение прервано");
        } finally {
            c.disconnect();
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static String gb(long bytes) {
        return String.format(java.util.Locale.US, "%.1f", bytes / 1e9).replace('.', ',');
    }
}
