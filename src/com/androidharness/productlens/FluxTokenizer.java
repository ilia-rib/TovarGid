package com.androidharness.productlens;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Токенизатор Qwen3 (byte-level BPE) для текстового энкодера FLUX.2 klein.
 * Перенесён на Java из примера flux2_klein_kotlin_gpu (Google AI Edge Authors, Apache-2.0).
 */
final class FluxTokenizer {

    static final int PAD = 151643;
    /** &lt;|im_start|&gt;user\n */
    private static final int[] PREFIX = {151644, 872, 198};
    /** &lt;|im_end|&gt;\n&lt;|im_start|&gt;assistant\n&lt;think&gt;\n\n&lt;/think&gt;\n\n */
    private static final int[] SUFFIX = {151645, 198, 151644, 77091, 198, 151667, 271, 151668, 271};

    private static final Pattern PIECES = Pattern.compile(
            "(?i:'s|'t|'re|'ve|'m|'ll|'d)"
                    + "|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+"
                    + "|\\p{N}"
                    + "| ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*"
                    + "|\\s*[\\r\\n]+"
                    + "|\\s+(?!\\S)"
                    + "|\\s+");

    private final Map<String, Integer> ids = new HashMap<>(1 << 18);
    private final List<String> tokens = new ArrayList<>(152000);
    private final Map<Long, Integer> ranks = new HashMap<>(1 << 18);
    private final char[] byteChars = byteEncoder();

    FluxTokenizer(File dir) throws IOException {
        try (BufferedReader r = open(new File(dir, "qwen_vocab.txt"))) {
            for (String line; (line = r.readLine()) != null; ) {
                ids.put(line, tokens.size());
                tokens.add(line);
            }
        }
        try (BufferedReader r = open(new File(dir, "qwen_merges.txt"))) {
            int rank = 0;
            for (String line; (line = r.readLine()) != null; rank++) {
                int sp = line.indexOf(' ');
                Integer a = ids.get(line.substring(0, sp));
                Integer b = ids.get(line.substring(sp + 1));
                if (a != null && b != null) ranks.put(pair(a, b), rank);
            }
        }
    }

    private static BufferedReader open(File f) throws IOException {
        return new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 1 << 16);
    }

    /** Запрос в шаблоне чата, не длиннее max токенов. */
    int[] encodePrompt(String prompt, int max) {
        List<Integer> body = encode(Normalizer.normalize(prompt, Normalizer.Form.NFC));
        int n = Math.min(body.size(), max - PREFIX.length - SUFFIX.length);
        int[] out = new int[PREFIX.length + n + SUFFIX.length];
        System.arraycopy(PREFIX, 0, out, 0, PREFIX.length);
        for (int i = 0; i < n; i++) out[PREFIX.length + i] = body.get(i);
        System.arraycopy(SUFFIX, 0, out, PREFIX.length + n, SUFFIX.length);
        return out;
    }

    List<Integer> encode(String text) {
        List<Integer> out = new ArrayList<>();
        Matcher m = PIECES.matcher(text);
        while (m.find()) {
            List<Integer> sym = new ArrayList<>();
            for (byte b : m.group().getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
                sym.add(ids.get(String.valueOf(byteChars[b & 255])));
            }
            merge(sym);
            out.addAll(sym);
        }
        return out;
    }

    private void merge(List<Integer> sym) {
        while (sym.size() > 1) {
            int best = Integer.MAX_VALUE;
            int at = -1;
            for (int i = 0; i < sym.size() - 1; i++) {
                Integer rank = ranks.get(pair(sym.get(i), sym.get(i + 1)));
                if (rank != null && rank < best) {
                    best = rank;
                    at = i;
                }
            }
            if (at < 0) return;
            sym.set(at, ids.get(tokens.get(sym.get(at)) + tokens.get(sym.get(at + 1))));
            sym.remove(at + 1);
        }
    }

    private static long pair(int a, int b) {
        return ((long) a << 32) | b;
    }

    /** bytes_to_unicode из GPT-2: печатные байты отображаются в себя, остальные — в символы от 256. */
    private static char[] byteEncoder() {
        char[] out = new char[256];
        int next = 256;
        for (int b = 0; b < 256; b++) {
            boolean printable = (b >= '!' && b <= '~') || (b >= 0xA1 && b <= 0xAC) || (b >= 0xAE);
            out[b] = (char) (printable ? b : next++);
        }
        return out;
    }
}
