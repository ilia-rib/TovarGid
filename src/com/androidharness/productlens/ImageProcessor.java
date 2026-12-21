package com.androidharness.productlens;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Выделяет главный объект на фотографии товара и убирает фон.
 * Работает полностью на устройстве, без сетевых моделей:
 *  1) строит цветовую модель фона по рамке снимка (k-means по пикселям рамки);
 *  2) всё, что заметно отличается от фона, считает объектом;
 *  3) оставляет крупнейшие связные области, заполняет внутренние дыры;
 *  4) сглаживает и растушёвывает край маски, обрезает по объекту;
 *  5) делает «каталожное» усиление цвета/контраста и возвращает PNG с прозрачностью.
 */
public final class ImageProcessor {

    public static class Result {
        public Bitmap bitmap;
        public boolean cutout;
        public String note = "";
        public String dominantColor;
    }

    private static final int MAX_SIDE = 1280;

    private ImageProcessor() {}

    // ---------------------------------------------------------------- decode

    public static Bitmap decode(ContentResolver cr, Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = cr.openInputStream(uri);
        if (in == null) throw new IOException("не удалось открыть файл");
        try {
            BitmapFactory.decodeStream(in, null, bounds);
        } finally {
            closeQuietly(in);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("файл не является изображением");
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        in = cr.openInputStream(uri);
        if (in == null) throw new IOException("не удалось открыть файл");
        Bitmap bm;
        try {
            bm = BitmapFactory.decodeStream(in, null, opts);
        } finally {
            closeQuietly(in);
        }
        if (bm == null) throw new IOException("не удалось декодировать изображение");

        int deg = readOrientation(cr, uri);
        if (deg != 0) {
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap rotated = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
            if (rotated != bm) bm.recycle();
            bm = rotated;
        }
        return bm;
    }

    private static int readOrientation(ContentResolver cr, Uri uri) {
        InputStream in = null;
        try {
            in = cr.openInputStream(uri);
            if (in == null) return 0;
            ExifInterface exif = new ExifInterface(in);
            int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (o == ExifInterface.ORIENTATION_ROTATE_90) return 90;
            if (o == ExifInterface.ORIENTATION_ROTATE_180) return 180;
            if (o == ExifInterface.ORIENTATION_ROTATE_270) return 270;
            return 0;
        } catch (Throwable t) {
            return 0;
        } finally {
            closeQuietly(in);
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    // --------------------------------------------------------------- process

    public static Result process(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);

        if (w < 48 || h < 48) {
            return fallback(px, w, h, "изображение слишком маленькое для выделения объекта");
        }

        // 1. Цветовая модель фона по рамке изображения
        int ring = Math.max(2, Math.min(w, h) / 40);
        int step = Math.max(1, Math.min(w, h) / 160);
        ArrayList<Integer> samples = new ArrayList<>();
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                if (x < ring || x >= w - ring || y < ring || y >= h - ring) {
                    samples.add(px[y * w + x] & 0xFFFFFF);
                }
            }
        }
        int n = samples.size();
        if (n < 30) return fallback(px, w, h, "недостаточно данных о фоне");

        final int k = 3;
        Integer[] sorted = samples.toArray(new Integer[n]);
        Arrays.sort(sorted, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Float.compare(lum(a), lum(b));
            }
        });
        float[] cr = new float[k], cg = new float[k], cb = new float[k];
        int[] picks = {n / 6, n / 2, (n * 5) / 6};
        for (int c = 0; c < k; c++) {
            int rgb = sorted[Math.min(n - 1, Math.max(0, picks[c]))];
            cr[c] = (rgb >> 16) & 255;
            cg[c] = (rgb >> 8) & 255;
            cb[c] = rgb & 255;
        }
        float[] sr = new float[k], sg = new float[k], sb = new float[k];
        int[] cnt = new int[k];
        for (int it = 0; it < 8; it++) {
            Arrays.fill(sr, 0f);
            Arrays.fill(sg, 0f);
            Arrays.fill(sb, 0f);
            Arrays.fill(cnt, 0);
            for (int i = 0; i < n; i++) {
                int rgb = samples.get(i);
                float r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                int best = 0;
                float bd = Float.MAX_VALUE;
                for (int c = 0; c < k; c++) {
                    float dr = r - cr[c], dg = g - cg[c], db = b - cb[c];
                    float d = dr * dr + dg * dg + db * db;
                    if (d < bd) {
                        bd = d;
                        best = c;
                    }
                }
                sr[best] += r;
                sg[best] += g;
                sb[best] += b;
                cnt[best]++;
            }
            for (int c = 0; c < k; c++) {
                if (cnt[c] > 0) {
                    cr[c] = sr[c] / cnt[c];
                    cg[c] = sg[c] / cnt[c];
                    cb[c] = sb[c] / cnt[c];
                }
            }
        }
        float[] d = new float[n];
        for (int i = 0; i < n; i++) d[i] = bgDistance(samples.get(i), cr, cg, cb, k);
        Arrays.sort(d);
        float p90 = d[(int) (n * 0.9f)];
        float tol = clamp(p90 * 2.4f, 20f, 72f);

        // 2. Маска «не фон»
        byte[] fg = new byte[w * h];
        long fgCount = 0;
        for (int i = 0; i < w * h; i++) {
            if (bgDistance(px[i] & 0xFFFFFF, cr, cg, cb, k) > tol) {
                fg[i] = 1;
                fgCount++;
            }
        }
        if (fgCount < (long) (w * h * 0.015f)) {
            return fallback(px, w, h, "объект не отличается от фона по цвету");
        }

        // 3. Связные области: оставляем крупнейшие
        int[] label = new int[w * h];
        Arrays.fill(label, -1);
        int[] stack = new int[w * h];
        int[] compArea = new int[64];
        int compCount = 0;
        for (int start = 0; start < w * h; start++) {
            if (fg[start] == 0 || label[start] != -1) continue;
            if (compCount >= compArea.length) compArea = Arrays.copyOf(compArea, compArea.length * 2);
            int area = 0;
            int sp = 0;
            stack[sp++] = start;
            label[start] = compCount;
            while (sp > 0) {
                int p = stack[--sp];
                area++;
                int x = p % w;
                int y = p / w;
                if (x > 0) {
                    int q = p - 1;
                    if (fg[q] == 1 && label[q] == -1) {
                        label[q] = compCount;
                        stack[sp++] = q;
                    }
                }
                if (x < w - 1) {
                    int q = p + 1;
                    if (fg[q] == 1 && label[q] == -1) {
                        label[q] = compCount;
                        stack[sp++] = q;
                    }
                }
                if (y > 0) {
                    int q = p - w;
                    if (fg[q] == 1 && label[q] == -1) {
                        label[q] = compCount;
                        stack[sp++] = q;
                    }
                }
                if (y < h - 1) {
                    int q = p + w;
                    if (fg[q] == 1 && label[q] == -1) {
                        label[q] = compCount;
                        stack[sp++] = q;
                    }
                }
            }
            compArea[compCount] = area;
            compCount++;
        }
        if (compCount == 0) return fallback(px, w, h, "объект не найден");
        int maxArea = 0;
        for (int c = 0; c < compCount; c++) maxArea = Math.max(maxArea, compArea[c]);
        int areaThresh = Math.max(1, (int) (maxArea * 0.2f));
        byte[] keep = new byte[w * h];
        for (int i = 0; i < w * h; i++) {
            int l = label[i];
            if (l >= 0 && compArea[l] >= areaThresh) keep[i] = 1;
        }

        // 4. Заполняем внутренние «дыры» объекта
        byte[] reach = new byte[w * h];
        int sp = 0;
        for (int x = 0; x < w; x++) {
            int p1 = x, p2 = (h - 1) * w + x;
            if (keep[p1] == 0 && reach[p1] == 0) {
                reach[p1] = 1;
                stack[sp++] = p1;
            }
            if (keep[p2] == 0 && reach[p2] == 0) {
                reach[p2] = 1;
                stack[sp++] = p2;
            }
        }
        for (int y = 0; y < h; y++) {
            int p1 = y * w, p2 = y * w + w - 1;
            if (keep[p1] == 0 && reach[p1] == 0) {
                reach[p1] = 1;
                stack[sp++] = p1;
            }
            if (keep[p2] == 0 && reach[p2] == 0) {
                reach[p2] = 1;
                stack[sp++] = p2;
            }
        }
        while (sp > 0) {
            int p = stack[--sp];
            int x = p % w;
            int y = p / w;
            if (x > 0) {
                int q = p - 1;
                if (keep[q] == 0 && reach[q] == 0) {
                    reach[q] = 1;
                    stack[sp++] = q;
                }
            }
            if (x < w - 1) {
                int q = p + 1;
                if (keep[q] == 0 && reach[q] == 0) {
                    reach[q] = 1;
                    stack[sp++] = q;
                }
            }
            if (y > 0) {
                int q = p - w;
                if (keep[q] == 0 && reach[q] == 0) {
                    reach[q] = 1;
                    stack[sp++] = q;
                }
            }
            if (y < h - 1) {
                int q = p + w;
                if (keep[q] == 0 && reach[q] == 0) {
                    reach[q] = 1;
                    stack[sp++] = q;
                }
            }
        }

        float[] alpha = new float[w * h];
        long maskCount = 0;
        for (int i = 0; i < w * h; i++) {
            boolean object = keep[i] == 1 || reach[i] == 0;
            if (object) {
                alpha[i] = 1f;
                maskCount++;
            }
        }
        float frac = (float) maskCount / (w * h);
        if (frac < 0.02f || frac > 0.955f) {
            return fallback(px, w, h, "объект занимает почти весь кадр или сливается с фоном");
        }

        // 5. Сглаживание и растушёвка края
        int r = Math.max(1, Math.min(4, Math.min(w, h) / 240));
        boxBlur(alpha, w, h, r);
        boxBlur(alpha, w, h, r);

        float[] al = new float[w * h];
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int i = 0; i < w * h; i++) {
            float v = clamp((alpha[i] - 0.28f) / 0.44f, 0f, 1f);
            al[i] = v;
            if (v > 0.5f) {
                int x = i % w;
                int y = i / w;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }
        if (maxX < 0) return fallback(px, w, h, "не удалось построить контур объекта");

        // 6. «Каталожное» усиление: насыщенность + контраст
        int[] cutPx = new int[w * h];
        for (int i = 0; i < w * h; i++) {
            int a8 = Math.round(al[i] * 255f);
            cutPx[i] = a8 == 0 ? 0 : ((a8 << 24) | (px[i] & 0x00FFFFFF));
        }
        Bitmap cut = Bitmap.createBitmap(cutPx, w, h, Bitmap.Config.ARGB_8888);
        Bitmap enhanced = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(enhanced);
        canvas.drawBitmap(cut, 0, 0, enhancePaint(1.18f, 1.08f, -10f));
        cut.recycle();
        cutPx = null;

        int bw = maxX - minX + 1;
        int bh = maxY - minY + 1;
        int pad = Math.max(4, Math.round(Math.max(bw, bh) * 0.05f));
        int x0 = Math.max(0, minX - pad);
        int y0 = Math.max(0, minY - pad);
        int x1 = Math.min(w, maxX + 1 + pad);
        int y1 = Math.min(h, maxY + 1 + pad);

        Result res = new Result();
        res.bitmap = Bitmap.createBitmap(enhanced, x0, y0, x1 - x0, y1 - y0);
        enhanced.recycle();
        res.cutout = true;
        res.note = "фон удалён, объект выделен (" + bw + "×" + bh + ")";
        res.dominantColor = dominantColor(px, al, w, h);
        return res;
    }

    /** Если объект выделить нельзя — сохраняем снимок с улучшением цвета, без прозрачности. */
    private static Result fallback(int[] px, int w, int h, String why) {
        Bitmap src = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        Bitmap enhanced = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(enhanced);
        c.drawBitmap(src, 0, 0, enhancePaint(1.12f, 1.07f, -8f));
        src.recycle();
        Result res = new Result();
        res.bitmap = enhanced;
        res.cutout = false;
        res.note = "фон не удалён: " + why;
        res.dominantColor = dominantColor(px, null, w, h);
        return res;
    }

    private static Paint enhancePaint(float saturation, float contrast, float offset) {
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(saturation);
        ColorMatrix k = new ColorMatrix(new float[]{
                contrast, 0f, 0f, 0f, offset,
                0f, contrast, 0f, 0f, offset,
                0f, 0f, contrast, 0f, offset,
                0f, 0f, 0f, 1f, 0f});
        cm.postConcat(k);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setColorFilter(new ColorMatrixColorFilter(cm));
        return p;
    }

    // -------------------------------------------------------------- blur

    private static void boxBlur(float[] a, int w, int h, int r) {
        float[] tmp = new float[w * h];
        int win = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            float sum = 0f;
            for (int x = -r; x <= r; x++) sum += a[row + clampInt(x, 0, w - 1)];
            for (int x = 0; x < w; x++) {
                tmp[row + x] = sum / win;
                int out = clampInt(x - r, 0, w - 1);
                int in = clampInt(x + r + 1, 0, w - 1);
                sum += a[row + in] - a[row + out];
            }
        }
        for (int x = 0; x < w; x++) {
            float sum = 0f;
            for (int y = -r; y <= r; y++) sum += tmp[clampInt(y, 0, h - 1) * w + x];
            for (int y = 0; y < h; y++) {
                a[y * w + x] = sum / win;
                int out = clampInt(y - r, 0, h - 1);
                int in = clampInt(y + r + 1, 0, h - 1);
                sum += tmp[in * w + x] - tmp[out * w + x];
            }
        }
    }

    // -------------------------------------------------------------- color

    private static float bgDistance(int rgb, float[] cr, float[] cg, float[] cb, int k) {
        float r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        float best = Float.MAX_VALUE;
        for (int c = 0; c < k; c++) {
            float dr = r - cr[c], dg = g - cg[c], db = b - cb[c];
            float d = (float) Math.sqrt(dr * dr + dg * dg + db * db);
            if (d < best) best = d;
        }
        return best;
    }

    private static float lum(int rgb) {
        return 0.299f * ((rgb >> 16) & 255) + 0.587f * ((rgb >> 8) & 255) + 0.114f * (rgb & 255);
    }

    private static String dominantColor(int[] px, float[] al, int w, int h) {
        double sr = 0, sg = 0, sb = 0, sw = 0;
        int stepPx = Math.max(1, (w * h) / 60000);
        for (int i = 0; i < w * h; i += stepPx) {
            float weight = al == null ? 1f : al[i];
            if (weight < 0.5f) continue;
            int rgb = px[i];
            sr += ((rgb >> 16) & 255) * weight;
            sg += ((rgb >> 8) & 255) * weight;
            sb += (rgb & 255) * weight;
            sw += weight;
        }
        if (sw <= 0) return null;
        return colorName((int) Math.round(sr / sw), (int) Math.round(sg / sw), (int) Math.round(sb / sw));
    }

    public static String colorName(int r, int g, int b) {
        float[] hsv = new float[3];
        Color.RGBToHSV(r, g, b, hsv);
        float h = hsv[0], s = hsv[1], v = hsv[2];
        if (v < 0.16f) return "чёрный";
        if (s < 0.14f) {
            if (v > 0.88f) return "белый";
            if (v > 0.62f) return "светло-серый";
            return "серый";
        }
        if (v < 0.30f && s < 0.55f) return "тёмно-серый";
        if (h < 12 || h >= 345) return (v > 0.72f && s < 0.55f) ? "розовый" : "красный";
        if (h < 42) {
            if (v < 0.48f) return "коричневый";
            if (s < 0.5f && v > 0.68f) return "бежевый";
            return "оранжевый";
        }
        if (h < 68) {
            if (s < 0.5f) return "бежевый";
            return "жёлтый";
        }
        if (h < 160) return "зелёный";
        if (h < 200) return "голубой";
        if (h < 250) return "синий";
        if (h < 290) return "фиолетовый";
        if (h < 330) return (v > 0.62f && s < 0.62f) ? "розовый" : "фиолетовый";
        return (v > 0.7f && s < 0.55f) ? "розовый" : "красный";
    }

    // -------------------------------------------------------------- math

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
