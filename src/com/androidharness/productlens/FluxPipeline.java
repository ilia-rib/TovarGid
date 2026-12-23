package com.androidharness.productlens;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.util.Random;

/**
 * Редактирование изображения моделью FLUX.2 [klein] 4B: 256×256, 4 шага, один исходный снимок.
 * Модель разбита на графы, которые выполняются по одному, — в памяти находится только один из них.
 * Порядок вызовов повторяет Flux2KleinPipeline (diffusers) и пример flux2_klein_kotlin_gpu
 * (Google AI Edge Authors, Apache-2.0). От Android класс не зависит, поэтому проверяется и на ПК.
 */
final class FluxPipeline {

    /** Выполняет один граф модели и возвращает все его выходы. */
    interface GraphRunner {
        float[][] run(String graph, float[]... inputs) throws Exception;
    }

    interface Progress {
        /** done из total графов выполнено; может бросить исключение для отмены. */
        void step(String stage, int done, int total) throws Exception;
    }

    static final int SIZE = 256;

    private static final int STEPS = 4;
    private static final int TEXT = 512;
    private static final int HIDDEN = 2560;
    private static final int HEADS = 32;
    private static final int SIDE = 16;
    private static final int IMG = SIDE * SIDE;
    private static final int CH = 128;
    private static final int TEMB = 3072;
    private static final int AXIS = 32;
    private static final float NEG = -1e9f;
    /** Энкодер фото, 3 части текстового энкодера, 4 шага по 8 графов, декодер. */
    private static final int TOTAL = 1 + 3 + STEPS * 8 + 1;

    private final File dir;
    private final GraphRunner graphs;
    private final Progress progress;
    private final float[] sigma = new float[STEPS];
    private final float[] temb = new float[STEPS * TEMB];
    private final float[] bnMean = new float[CH];
    private final float[] bnStd = new float[CH];
    private int done;

    /** @param host содержимое assets/flux_host.bin (см. tools/flux_host_tensors.py) */
    FluxPipeline(File dir, InputStream host, GraphRunner graphs, Progress progress) throws IOException {
        this.dir = dir;
        this.graphs = graphs;
        this.progress = progress;
        byte[] raw = new byte[(STEPS + STEPS * TEMB + 2 * CH) * 4];
        new DataInputStream(host).readFully(raw);
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                .get(sigma).get(temb).get(bnMean).get(bnStd);
    }

    /** @param argb исходник SIZE×SIZE; возвращает результат того же размера. */
    int[] edit(int[] argb, String prompt, long seed) throws Exception {
        done = 0;
        progress.step("Чтение снимка", done, TOTAL);
        float[] reference = encodeImage(argb);
        float[] text = encodePrompt(prompt);

        float[][] rope = imageRope();
        float[] latents = new float[IMG * CH];
        Random rnd = new Random(seed);
        for (int i = 0; i < latents.length; i++) latents[i] = (float) rnd.nextGaussian();

        for (int s = 0; s < STEPS; s++) {
            String stage = "Рисование, шаг " + (s + 1) + " из " + STEPS;
            float[] t = java.util.Arrays.copyOfRange(temb, s * TEMB, (s + 1) * TEMB);
            float[][] prep = graph(stage, "kce_prep", concat(latents, reference), text, t);
            float[] img = prep[0];
            float[] txt = prep[1];
            for (int i = 0; i < 2; i++) {
                float[][] o = graph(stage, "kce_double" + i, img, txt, rope[0], rope[1], prep[2], prep[3]);
                img = o[0];
                txt = o[1];
            }
            float[] joint = concat(txt, img);
            for (int i = 0; i < 4; i++) joint = graph(stage, "kce_single" + i, joint, rope[0], rope[1], prep[4])[0];
            float[] noise = graph(stage, "kce_final", joint, t)[0];
            // Предсказание для токенов исходника (вторая половина) не используется
            for (int i = 0; i < latents.length; i++) latents[i] += sigma[s] * noise[i];
        }
        return decodeImage(latents);
    }

    private float[][] graph(String stage, String name, float[]... in) throws Exception {
        progress.step(stage, done, TOTAL);
        float[][] out = graphs.run(name + ".tflite", in);
        for (float[] o : out) {
            for (int i = 0; i < o.length; i += 997) {
                if (Float.isNaN(o[i]) || Float.isInfinite(o[i])) {
                    throw new IOException("граф " + name + " вернул некорректные числа: видеоядро телефона не справляется");
                }
            }
        }
        progress.step(stage, ++done, TOTAL);
        return out;
    }

    // -------------------------------------------------------------- картинка

    private float[] encodeImage(int[] argb) throws Exception {
        int plane = SIZE * SIZE;
        float[] rgb = new float[3 * plane];
        for (int i = 0; i < plane; i++) {
            rgb[i] = ((argb[i] >> 16) & 255) / 127.5f - 1f;
            rgb[plane + i] = ((argb[i] >> 8) & 255) / 127.5f - 1f;
            rgb[2 * plane + i] = (argb[i] & 255) / 127.5f - 1f;
        }
        float[] latent = graph("Чтение снимка", "kv_vae_enc", rgb)[0];
        float[] tokens = new float[IMG * CH];
        for (int c = 0; c < CH; c++) {
            for (int i = 0; i < IMG; i++) tokens[i * CH + c] = (latent[latentIndex(c, i)] - bnMean[c]) / bnStd[c];
        }
        return tokens;
    }

    private int[] decodeImage(float[] tokens) throws Exception {
        float[] latent = new float[IMG * CH];
        for (int c = 0; c < CH; c++) {
            for (int i = 0; i < IMG; i++) latent[latentIndex(c, i)] = tokens[i * CH + c] * bnStd[c] + bnMean[c];
        }
        float[] rgb = graph("Сборка изображения", "kv_vae", latent)[0];
        int plane = SIZE * SIZE;
        int[] out = new int[plane];
        for (int i = 0; i < plane; i++) {
            out[i] = 0xFF000000 | (byteOf(rgb[i]) << 16) | (byteOf(rgb[plane + i]) << 8) | byteOf(rgb[2 * plane + i]);
        }
        return out;
    }

    private static int byteOf(float v) {
        return Math.round((Math.max(-1f, Math.min(1f, v)) + 1f) * 127.5f);
    }

    /** Канал c токена i (упаковка 2×2, 128×16×16) → место в латенте 32×32×32. */
    private static int latentIndex(int c, int i) {
        int side = SIDE * 2;
        int y = (i / SIDE) * 2 + ((c >> 1) & 1);
        int x = (i % SIDE) * 2 + (c & 1);
        return (c >> 2) * side * side + y * side + x;
    }

    // ----------------------------------------------------------------- текст

    private float[] encodePrompt(String prompt) throws Exception {
        int[] ids = new FluxTokenizer(dir).encodePrompt(prompt, TEXT);
        float[] hidden = embed(ids);

        float[] mask = new float[HEADS * TEXT * TEXT];
        for (int q = 0; q < TEXT; q++) {
            for (int k = 0; k < TEXT; k++) {
                mask[q * TEXT + k] = (k > q ? NEG : 0f) + (k >= ids.length ? NEG : 0f);
            }
        }
        // Маска повторяется для каждой головы: GPU-делегат ошибается при неявном расширении
        for (int h = 1; h < HEADS; h++) System.arraycopy(mask, 0, mask, h * TEXT * TEXT, TEXT * TEXT);

        int half = 64;
        float[] cos = new float[TEXT * half * 2];
        float[] sin = new float[TEXT * half * 2];
        for (int p = 0; p < TEXT; p++) {
            for (int i = 0; i < half; i++) {
                double a = p * Math.pow(1000000.0, -i / (double) half);
                cos[p * 128 + i] = cos[p * 128 + half + i] = (float) Math.cos(a);
                sin[p * 128 + i] = sin[p * 128 + half + i] = (float) Math.sin(a);
            }
        }

        float[] out = new float[TEXT * 3 * HIDDEN];
        for (int part = 0; part < 3; part++) {
            hidden = graph("Разбор запроса", "ke_enc" + part, hidden, mask, cos, sin)[0];
            for (int t = 0; t < TEXT; t++) {
                System.arraycopy(hidden, t * HIDDEN, out, (t * 3 + part) * HIDDEN, HIDDEN);
            }
        }
        return out;
    }

    private float[] embed(int[] ids) throws IOException {
        float[] out = new float[TEXT * HIDDEN];
        try (RandomAccessFile f = new RandomAccessFile(new File(dir, "qwen_embed_fp16.bin"), "r")) {
            for (int t = 0; t < TEXT; t++) {
                long row = t < ids.length ? ids[t] : FluxTokenizer.PAD;
                ShortBuffer b = f.getChannel().map(FileChannel.MapMode.READ_ONLY, row * HIDDEN * 2, HIDDEN * 2)
                        .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                for (int i = 0; i < HIDDEN; i++) out[t * HIDDEN + i] = halfToFloat(b.get(i));
            }
        }
        return out;
    }

    static float halfToFloat(short h) {
        int sign = (h & 0x8000) << 16;
        int exp = (h >> 10) & 31;
        int man = h & 1023;
        if (exp == 0) return (sign == 0 ? 1f : -1f) * man * (1f / (1 << 24));
        if (exp == 31) return Float.intBitsToFloat(sign | 0x7F800000 | (man << 13));
        return Float.intBitsToFloat(sign | ((exp + 112) << 23) | (man << 13));
    }

    // --------------------------------------------------------------- позиции

    /** Позиции (T, H, W, L): текст (0,0,0,i), рисуемое изображение T=0, исходник T=10. */
    private static float[][] imageRope() {
        int n = TEXT + 2 * IMG;
        int half = AXIS / 2;
        float[] cos = new float[n * 4 * half];
        float[] sin = new float[n * 4 * half];
        for (int p = 0; p < n; p++) {
            int i = (p - TEXT) % IMG;
            int[] pos = p < TEXT ? new int[]{0, 0, 0, p} : new int[]{p < TEXT + IMG ? 0 : 10, i / SIDE, i % SIDE, 0};
            for (int axis = 0; axis < 4; axis++) {
                for (int k = 0; k < half; k++) {
                    double a = pos[axis] * Math.pow(2000.0, -k / (double) half);
                    cos[(p * 4 + axis) * half + k] = (float) Math.cos(a);
                    sin[(p * 4 + axis) * half + k] = (float) Math.sin(a);
                }
            }
        }
        return new float[][]{cos, sin};
    }

    private static float[] concat(float[] a, float[] b) {
        float[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
