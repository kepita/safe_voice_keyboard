package dev.notune.transcribe;

import android.app.ActivityManager;
import android.content.Context;

/**
 * Which language model to recommend for this phone, by its memory: Gemma 4
 * E2B (the most accurate; about 3.8 GB at its peak, measured on a computer)
 * on phones of 8 GB or more, Qwen3.5 2B (about 2.15 GB) below.
 */
final class LlmChoice {

    enum Model {
        GEMMA("Gemma 4 E2B", "gemma-4-E2B-it-Q4_0.gguf",
                "https://huggingface.co/ggml-org/gemma-4-E2B-it-GGUF/resolve/main/gemma-4-E2B-it-Q4_0.gguf"),
        QWEN("Qwen3.5 2B", "Qwen3.5-2B-Q4_0.gguf",
                "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_0.gguf");

        final String displayName;
        final String file;
        final String url;

        Model(String displayName, String file, String url) {
            this.displayName = displayName;
            this.file = file;
            this.url = url;
        }

        /** Its size in bytes, from the published list (0 if not listed). */
        long size() {
            KnownModels.Known k = KnownModels.find(file);
            return k == null ? 0 : k.size;
        }

        Model other() {
            return this == GEMMA ? QWEN : GEMMA;
        }
    }

    /** From this much advertised memory up, Gemma 4 E2B is recommended. */
    static final int GEMMA_FROM_GB = 8;

    /** Memory sizes phones are sold with, in GB. */
    private static final int[] SIZES = {1, 2, 3, 4, 6, 8, 10, 12, 16, 18, 20, 24, 32};
    private static final long GIB = 1024L * 1024 * 1024;

    private LlmChoice() {}

    /**
     * The memory the phone is sold with, from what Android reports: a phone
     * sold with 8 GB reports a little less (about 7.4 GB: the system keeps
     * some), so this rounds up to the next size phones come in.
     */
    static int advertisedGb(long totalBytes) {
        if (totalBytes <= 0) return 0;
        for (int size : SIZES) {
            if (totalBytes <= size * GIB) return size;
        }
        long gb = (totalBytes + GIB - 1) / GIB;
        return (int) ((gb + 7) / 8 * 8);
    }

    /** Gemma 4 E2B on 8 GB or more, Qwen3.5 2B below (or when the memory is unknown). */
    static Model recommend(int advertisedGb) {
        return advertisedGb >= GEMMA_FROM_GB ? Model.GEMMA : Model.QWEN;
    }

    /** This phone's memory as sold, in GB (0 if Android doesn't say). */
    static int phoneGb(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        if (am == null) return 0;
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        return advertisedGb(info.totalMem);
    }
}
