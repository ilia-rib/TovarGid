package com.androidharness.productlens;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Проверка FluxPipeline на ПК с настоящими весами (~7,5 ГБ, нужен python с ai-edge-litert):
 * FluxDesktop папка_модели python исходник.png "prompt" результат.png [seed]
 */
public final class FluxDesktop {

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        checkTokenizer(dir);
        BufferedImage in = ImageIO.read(new File(a[2]));
        int n = FluxPipeline.SIZE;
        long start = System.currentTimeMillis();
        FluxPipeline p;
        try (FileInputStream host = new FileInputStream("assets/flux_host.bin")) {
            p = new FluxPipeline(dir, host, (graph, inputs) -> run(dir, a[1], graph, inputs),
                    (stage, done, total) -> { });
        }
        int[] out = p.edit(in.getRGB(0, 0, n, n, null, 0, n), a[3], a.length > 5 ? Long.parseLong(a[5]) : 1);
        BufferedImage img = new BufferedImage(n, n, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, n, n, out, 0, n);
        ImageIO.write(img, "png", new File(a[4]));
        System.out.println("Готово за " + (System.currentTimeMillis() - start) / 1000 + " с");
    }

    private static float[][] run(File dir, String python, String graph, float[][] inputs) throws Exception {
        File tmp = Files.createTempDirectory("flux").toFile();
        List<String> cmd = new ArrayList<>();
        cmd.add(python);
        cmd.add("tools/run_graph.py");
        cmd.add(new File(dir, graph).getPath());
        cmd.add(new File(tmp, "out").getPath());
        for (int i = 0; i < inputs.length; i++) {
            File f = new File(tmp, "in" + i);
            ByteBuffer b = ByteBuffer.allocate(inputs[i].length * 4).order(ByteOrder.LITTLE_ENDIAN);
            b.asFloatBuffer().put(inputs[i]);
            Files.write(f.toPath(), b.array());
            cmd.add(f.getPath());
        }
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        pb.redirectOutput(new File(tmp, "log"));
        if (pb.start().waitFor() != 0) throw new Exception(new String(Files.readAllBytes(new File(tmp, "log").toPath())));
        List<float[]> out = new ArrayList<>();
        for (int i = 0; ; i++) {
            File f = new File(tmp, "out." + i);
            if (!f.exists()) break;
            ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(f.toPath())).order(ByteOrder.LITTLE_ENDIAN);
            float[] v = new float[b.remaining() / 4];
            b.asFloatBuffer().get(v);
            out.add(v);
        }
        for (File f : tmp.listFiles()) f.delete();
        tmp.delete();
        return out.toArray(new float[0][]);
    }

    /** Эталон из репозитория модели: текст, табуляция, номера токенов через запятую. */
    private static void checkTokenizer(File dir) throws Exception {
        FluxTokenizer t = new FluxTokenizer(dir);
        int bad = 0, n = 0;
        for (String line : Files.readAllLines(new File(dir, "tokenizer_fixture.txt").toPath())) {
            int tab = line.lastIndexOf('\t');
            if (tab < 0) continue;
            String text = line.substring(0, tab).replace("\\n", "\n").replace("\\t", "\t");
            String got = t.encode(text).toString().replaceAll("[\\[\\] ]", "");
            n++;
            if (!got.equals(line.substring(tab + 1))) {
                bad++;
                System.out.println("Токенизатор: «" + text + "»\n  " + line.substring(tab + 1) + "\n  " + got);
            }
        }
        System.out.println("Токенизатор: " + (n - bad) + " из " + n);
    }
}
