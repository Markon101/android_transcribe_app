// Headless ART control. Invoke in an isolated process with the APK on CLASSPATH.
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

public class AstraReplay {
    public static void main(String[] args) throws Exception {
        Class<?> klass = Class.forName("dev.notune.transcribe.engine.Native");
        Object api = klass.getField("INSTANCE").get(null);
        int[] status = new int[4];
        long handle = (Long)klass.getMethod("open", String.class, int.class, int[].class)
                .invoke(api, args[0], 4, status);
        if (handle == 0 || status[0] != 0) throw new AssertionError("load failed");
        try {
            for (int i=1; i<args.length; i++) {
                byte[] raw = Files.readAllBytes(Paths.get(args[i]));
                ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
                float[] pcm = new float[raw.length / 2];
                boolean silence = true;
                for (int j=0; j<pcm.length; ++j) {
                    pcm[j] = b.getShort() / 32768.f;
                    if (pcm[j] != 0) silence = false;
                }
                Arrays.fill(status, 0);
                double offset = System.getenv("TEST_OFFSET") == null ? -1.0 : 2.0;
                byte[] bytes = (byte[])klass.getMethod("run", long.class, long.class, float[].class,
                    int.class, String.class, String.class, int[].class, double.class, boolean.class)
                    .invoke(api, handle, (long)i, pcm, pcm.length, null, null, status, offset, true);
                String text = new String(bytes, StandardCharsets.UTF_8);
                System.out.println(Paths.get(args[i]).getFileName()+" "+Arrays.toString(status)+" "+text);
                if (status[0]!=0 || silence != text.isEmpty()) throw new AssertionError("unexpected result");
                if (!silence && (status[1]<=0 || (System.getenv("ASTRA_DSP_READY")!=null) != (status[2]>0)))
                    throw new AssertionError("backend mismatch");
            }
        } finally {
            klass.getMethod("close",long.class).invoke(api,handle);
        }
    }
}
