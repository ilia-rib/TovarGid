package com.androidharness.productlens;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.Environment;
import com.google.ai.edge.litert.TensorBuffer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Выполняет графы FLUX через LiteRT; одновременно загружен только один граф. */
final class LiteRtRunner implements FluxPipeline.GraphRunner, AutoCloseable {

    private final File dir;
    private final boolean gpu;
    /** Одно окружение на всю работу: новое на каждый граф теряет контекст OpenCL. */
    private final Environment env;

    LiteRtRunner(File dir, boolean gpu) throws Exception {
        this.dir = dir;
        this.gpu = gpu;
        this.env = Environment.create();
    }

    private CompiledModel.Options options() {
        CompiledModel.Options o = new CompiledModel.Options(gpu ? Accelerator.GPU : Accelerator.CPU);
        if (gpu) {
            CompiledModel.GpuOptions d = new CompiledModel.GpuOptions();
            // Только FP32: в FP16 модель выдаёт NaN
            o.setGpuOptions(new CompiledModel.GpuOptions(d.getConstantTensorSharing(), d.getInfiniteFloatCapping(),
                    d.getAllowSrcQuantizedFcConvOps(), CompiledModel.GpuOptions.Precision.FP32,
                    d.getBufferStorageType(), d.getPreferTextureWeights(), d.getSerializationDir(),
                    d.getModelCacheKey(), d.getSerializeProgramCache(), d.getSerializeExternalTensors(),
                    d.getExternalTensorsMode(), d.getExternalTensorPattern(), d.getBackend(), d.getPriority(),
                    d.getNumStepsOfCommandBufferPreparations()));
        } else {
            int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
            o.setCpuOptions(new CompiledModel.CpuOptions(threads, null, null));
        }
        return o;
    }

    @Override
    public float[][] run(String graph, float[]... inputs) throws Exception {
        List<TensorBuffer> buffers = new ArrayList<>();
        CompiledModel model = CompiledModel.create(new File(dir, graph).getAbsolutePath(), options(), env);
        try {
            List<TensorBuffer> in = model.createInputBuffers();
            buffers.addAll(in);
            List<TensorBuffer> out = model.createOutputBuffers();
            buffers.addAll(out);
            for (int i = 0; i < inputs.length; i++) in.get(i).writeFloat(inputs[i]);
            model.run(in, out);
            float[][] result = new float[out.size()][];
            for (int i = 0; i < result.length; i++) result[i] = out.get(i).readFloat();
            return result;
        } finally {
            for (TensorBuffer b : buffers) b.close();
            model.close();
        }
    }

    @Override
    public void close() {
        env.close();
    }
}
