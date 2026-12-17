package dev.notune.transcribe;

import android.content.res.AssetManager;
import android.content.res.Resources;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** ART test double. Uses the real Rust JNI callbacks with a synthetic filesDir. */
public class TranscribeFileActivity {
    static native void initNative(TranscribeFileActivity a);
    static native boolean pushSamples(TranscribeFileActivity a, float[] samples, int length);
    static native void finishSamples(TranscribeFileActivity a);
    static native void cleanupNative(TranscribeFileActivity a);

    final CountDownLatch loaded = new CountDownLatch(1);
    String status, result;
    public File getFilesDir() { return new File(System.getenv("TEST_FILES")); }
    public AssetManager getAssets() { return Resources.getSystem().getAssets(); }
    public void onStatusUpdate(String s) {
        System.out.println(s);
        if (s.startsWith("Ready") || s.startsWith("Error")) {
            status = s;
            loaded.countDown();
        }
    }
    public void onPartialText(String s) {}
    public void onTextTranscribed(String s) { result = s; }

    public static void main(String[] args) throws Exception {
        System.loadLibrary("c++_shared");
        System.loadLibrary("android_transcribe_app");
        ByteBuffer pcm = ByteBuffer.wrap(Files.readAllBytes(new File(args[0]).toPath()))
                .order(ByteOrder.LITTLE_ENDIAN);
        float[] samples = new float[pcm.remaining() / 2];
        for (int i = 0; i < samples.length; i++) samples[i] = pcm.getShort() / 32768f;
        System.out.println("audio_s=" + samples.length / 16000.0);
        String first = null;
        boolean switchModels = new File(System.getenv("TEST_FILES"), "models/other.gguf").exists();
        for (int i = 0; i < (switchModels ? 4 : 2); i++) {
            TranscribeFileActivity a = new TranscribeFileActivity();
            if (i >= 2) {
                String model = i == 2 ? "other.gguf" : "sample.gguf";
                Files.write(new File(a.getFilesDir(), "active_model").toPath(),
                        model.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                System.out.println("switch=" + model);
            }
            long start = System.nanoTime();
            initNative(a);
            if (!a.loaded.await(60, TimeUnit.SECONDS) || !a.status.startsWith("Ready"))
                throw new AssertionError("load failed");
            System.out.println("load_ms=" + (System.nanoTime() - start) / 1e6);
            start = System.nanoTime();
            if (!pushSamples(a, samples, samples.length)) throw new AssertionError("push failed");
            finishSamples(a);
            System.out.println("infer_ms=" + (System.nanoTime() - start) / 1e6);
            cleanupNative(a);
            if (pushSamples(a, samples, 1)) throw new AssertionError("cancel failed");
            if (a.result == null || a.result.isEmpty()) throw new AssertionError("empty");
            System.out.println(a.result);
            if (i == 2) {
                if (a.status.contains("MOSS") || first.equals(a.result))
                    throw new AssertionError("did not change engine");
            } else {
                if (first != null && !first.equals(a.result)) throw new AssertionError("output changed");
                first = a.result;
            }
        }
        if (System.getenv("TEST_UI") != null) new MainActivity().check(samples);
        System.out.println("PASS");
    }
}

// Exercise the exact Java callback descriptor used by the benchmark screen.
class MainActivity extends TranscribeFileActivity {
    static native void benchmarkNative(MainActivity a, float[] samples, int length);
    final CountDownLatch done = new CountDownLatch(1);
    String placement;

    public void onBenchmarkResult(float audio, float compute, String error, String report) {
        System.out.println("benchmark_ms=" + compute * 1000 + " " + error + " " + report);
        if (error.isEmpty() && compute > 0) placement = report;
        done.countDown();
    }

    void check(float[] samples) throws Exception {
        benchmarkNative(this, samples, samples.length);
        if (!done.await(120, TimeUnit.SECONDS) || placement == null)
            throw new AssertionError("missing benchmark callback");
        boolean htp = System.getenv("ASTRA_DSP_READY") != null;
        if (!placement.startsWith(htp ? "MOSS HTP + CPU" : "MOSS CPU"))
            throw new AssertionError("wrong benchmark backend");
    }
}
