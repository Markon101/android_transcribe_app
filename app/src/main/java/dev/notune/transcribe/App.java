package dev.notune.transcribe;

import android.app.Application;
import android.system.Os;
import android.util.Log;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import com.google.android.material.color.DynamicColors;

/**
 * Applies the saved dark-mode choice before any activity is created, and enables
 * Material You dynamic color on Android 12+. Runs in every process (including the
 * keyboard service).
 */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        prepareDsp();
        ThemePrefs.apply(this);
        DynamicColors.applyToActivitiesIfAvailable(this);
    }

    static boolean dspReady;

    private void prepareDsp() {
        // FastRPC opens a real path. Always use the payload from this APK,
        // including after downgrading to a CPU build.
        try (InputStream in = getAssets().open("v79.bin")) {
            File dir = getDir("dsp", MODE_PRIVATE);
            File target = new File(dir, "libggml-htp-v79.so");
            File tmp = new File(dir, "v79.tmp");
            Files.copy(in, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Os.rename(tmp.getAbsolutePath(), target.getAbsolutePath());
            Os.setenv("ADSP_LIBRARY_PATH", dir.getAbsolutePath(), true);
            Os.setenv("ASTRA_DSP_READY", "1", true);
            dspReady = true;
        } catch (java.io.FileNotFoundException ignored) {
            // CPU distribution.
        } catch (Exception e) {
            Log.w("AstraVoice", "DSP setup failed, using CPU", e);
        }
    }
}
