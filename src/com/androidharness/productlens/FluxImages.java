package com.androidharness.productlens;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Готовит снимок для FLUX и собирает итог: фон от модели, товар — из исходного вырезанного фото. */
final class FluxImages {

    /** Сторона итогового фото; фон увеличивается с 256, товар сохраняет исходную чёткость. */
    private static final int OUT = 1280;
    private static final int STUDIO_GRAY = 0xFFEBEBEB;

    private final Bitmap product;
    private final RectF place;

    FluxImages(File photo) throws IOException {
        product = BitmapFactory.decodeFile(photo.getAbsolutePath());
        if (product == null) throw new IOException("не удалось открыть " + photo.getName());
        boolean cutout = isCutout(photo);
        // Вырезанный товар стоит на нижней трети кадра, обычное фото вписывается целиком
        float box = OUT * (cutout ? 0.7f : 1f);
        float k = Math.min(box / product.getWidth(), box / product.getHeight());
        float w = product.getWidth() * k;
        float h = product.getHeight() * k;
        float bottom = cutout ? OUT * 0.87f : (OUT + h) / 2f;
        place = new RectF((OUT - w) / 2f, bottom - h, (OUT + w) / 2f, bottom);
    }

    /** Для фото с удалённым фоном ImageProcessor сохраняет рядом версию на белом. */
    static boolean isCutout(File photo) {
        return new File(photo.getPath().replaceAll("\\.png$", "_white.jpg")).exists();
    }

    int[] modelInput() {
        Bitmap big = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(big);
        c.drawColor(STUDIO_GRAY);
        c.drawBitmap(product, null, place, paint());
        // Уменьшение в два приёма, чтобы мелкие детали не превратились в шум
        int n = FluxPipeline.SIZE;
        Bitmap half = Bitmap.createScaledBitmap(big, OUT / 2, OUT / 2, true);
        Bitmap small = Bitmap.createScaledBitmap(half, n, n, true);
        int[] px = new int[n * n];
        small.getPixels(px, 0, n, 0, 0, n, n);
        big.recycle();
        half.recycle();
        small.recycle();
        return px;
    }

    void saveComposite(int[] model, File out) throws IOException {
        int n = FluxPipeline.SIZE;
        Bitmap bg = Bitmap.createBitmap(model, n, n, Bitmap.Config.ARGB_8888);
        Bitmap big = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(big);
        c.drawBitmap(bg, new Rect(0, 0, n, n), new Rect(0, 0, OUT, OUT), paint());
        c.drawBitmap(product, null, place, paint());
        save(big, out);
        bg.recycle();
        big.recycle();
    }

    static void saveRaw(int[] model, File out) throws IOException {
        Bitmap b = Bitmap.createBitmap(model, FluxPipeline.SIZE, FluxPipeline.SIZE, Bitmap.Config.ARGB_8888);
        save(b, out);
        b.recycle();
    }

    private static Paint paint() {
        return new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    }

    private static void save(Bitmap b, File out) throws IOException {
        try (FileOutputStream os = new FileOutputStream(out)) {
            if (!b.compress(Bitmap.CompressFormat.JPEG, 93, os)) throw new IOException("не удалось сохранить " + out.getName());
        }
    }
}
