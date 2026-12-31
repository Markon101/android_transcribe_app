import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.os.ParcelFileDescriptor;
import dev.notune.transcribe.audio.AudioInput;
import dev.notune.transcribe.audio.DescriptorInput;
import dev.notune.transcribe.models.InstalledModel;
import dev.notune.transcribe.models.ModelImport;
import dev.notune.transcribe.models.ModelStore;
import dev.notune.transcribe.settings.Settings;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;

/** Runs against packaged DEX under Termux. No installed app, microphone or engine. */
public final class PackageSmoke extends ContextWrapper {
    private final File scratch;

    PackageSmoke(File scratch) {
        super(null);
        this.scratch = scratch;
    }

    @Override public File getNoBackupFilesDir() { return scratch; }

    // Only default reads are needed. Do not load any user's preferences.
    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return (SharedPreferences) Proxy.newProxyInstance(
            PackageSmoke.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
            (proxy, method, args) -> {
                if (method.getName().startsWith("get") && args.length == 2) return args[1];
                throw new AssertionError(method.getName());
            });
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static ParcelFileDescriptor open(File file) throws Exception {
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private void models() throws Exception {
        File container = new File(scratch, "container");
        Files.write(container.toPath(), "prefixGGUF1234suffix".getBytes("US-ASCII"));
        ModelStore store = new ModelStore(this);
        check(store.getSelectedId().getValue() == null, "unexpected model");
        File part = store.newPartFile();
        try (AssetFileDescriptor slice = new AssetFileDescriptor(open(container), 6, 8);
             InputStream input = slice.createInputStream()) {
            byte[] block = new byte[64];
            int count = ModelImport.Companion.readFirstBlock$app(input, block);
            check(count == 8 && "GGUF1234".equals(new String(block, 0, count, "US-ASCII")),
                "descriptor offset or length");
            check(input.read(block) == -1, "read past asset");
            Files.write(part.toPath(), Arrays.copyOf(block, count));
        }
        // Synthetic bytes exercise storage and selection only. Never load the file.
        InstalledModel model = store.install(part, "fixture.gguf");
        check("fixture.gguf".equals(store.getSelectedId().getValue()), "first model");
        store.delete(model);
        check(store.getSelectedId().getValue() == null, "last model");
        System.out.println("PASS bounded descriptor, first and last model transitions");
    }

    private void audio() throws Exception {
        File pcm = new File(scratch, "samples");
        ByteBuffer bytes = ByteBuffer.allocate(524 * 3 * 4).order(ByteOrder.LITTLE_ENDIAN);
        while (bytes.hasRemaining()) bytes.putShort((short) 16000).putShort((short) 8000);
        Files.write(pcm.toPath(), bytes.array());
        try (AudioInput.Stream stream = new DescriptorInput(open(pcm), 48000, 2).open()) {
            short[] block = new short[512];
            check(stream.read(block) && Math.abs(block[256] - 12000) < 5, "stereo mix");
            check(stream.read(block), "missing tail");
            for (int i = 0; i < block.length; i++)
                check(i < 12 ? block[i] > 0 : block[i] == 0, "tail sample " + i);
            check(!stream.read(block) && !stream.read(block), "repeated EOF");
        }
        System.out.println("PASS stereo descriptor, resampler tail and EOF");
    }

    public static void main(String[] args) throws Exception {
        PackageSmoke test = new PackageSmoke(new File(args[0]));
        Settings.Value.class.getField("$stable").getInt(null);
        check(!new Settings(test).getMossRetry().getValue(), "retry default");
        System.out.println("PASS Settings linkage and retry default");
        test.models();
        test.audio();
    }
}
