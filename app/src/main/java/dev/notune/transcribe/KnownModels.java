package dev.notune.transcribe;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Published size and SHA-256 of every model the app links to (speech models
 * in {@link ModelsActivity} and {@link ModelStore}, language models in
 * {@link LlmActivity}), to check an import against: a download that broke
 * off or got damaged otherwise only shows up as wrong results later.
 *
 * <p>The values are Hugging Face's own: for a file, the {@code size} and
 * {@code lfs.oid} (the SHA-256) in
 * {@code https://huggingface.co/api/models/OWNER/REPO/tree/main}. Update them
 * together with the links.
 */
final class KnownModels {

    static final class Known {
        final long size;
        final String sha256;

        Known(long size, String sha256) {
            this.size = size;
            this.sha256 = sha256;
        }

        boolean matches(long length, String sha256Hex) {
            return length == size && sha256.equalsIgnoreCase(sha256Hex);
        }
    }

    private static final Map<String, Known> BY_FILE_NAME = new HashMap<>();

    static {
        // Speech models (transcribe.cpp). Parakeet TDT v3 and v2 are no longer
        // linked, but an earlier download of them still gets a checked import.
        add("parakeet-ultra-Q4_K_M.gguf", 486280096L,
                "c69b7a5f9071a7afd8a1818ef7ae542c386c4b01ed0cac380c19a99947646bf9");
        add("parakeet-ultra-Q8_0.gguf", 740363168L,
                "007a59761e9258779f189df396b50d12b83bb5b79e66df4b955c230d2f2a0a59");
        add("parakeet-tdt-0.6b-v3-Q4_K_M.gguf", 485425504L,
                "b68557be1e3c40207fd7c4bd9d63f1d3316b963f15325bfb0cc16a8bb0ffd181");
        add("parakeet-tdt-0.6b-v3-Q8_0.gguf", 739508576L,
                "5859f77944efcd8eafa23a6350731960b2b55b2203df51f319665c807d802cc7");
        add("parakeet-unified-en-0.6b-Q8_0.gguf", 731357568L,
                "4b50b6dd862bf6e346929aaf4f5eaacec003bfa3f56462d6c874b41ef2f38795");
        add("parakeet-unified-en-0.6b-Q4_K_M.gguf", 477274496L,
                "a8bf3de2b393bd14ead5a858c3748d5e3b07a20fdeabdd3b498fba4f463fa929");
        add("parakeet-tdt-0.6b-v2-Q4_K_M.gguf", 475491840L,
                "4853f9653f641d376e6f7de65d73c7a34a73677704a606727bf51acc83f999f3");
        add("parakeet-tdt_ctc-110m-Q8_0.gguf", 135373280L,
                "7dd44c74a331d788a4e5f8b16913b3feb29ced22cf5613aad0e0f6cd30516296");
        add("nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf", 751094240L,
                "b94545b313b3223fda7b2857a52681da813935c2127643d1e9ff0c23d988089c");
        add("nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf", 495831520L,
                "41c99fa5fb6f3d35f68e79adc3e755eca2232a8d921178bd647b71194792b8fd");
        add("SenseVoiceSmall-Q8_0.gguf", 252684608L,
                "6c759ee4c9748c9b3f7a5a60ca74f0f7e685fb9d45d1378fce7cfd62f59adf29");
        add("whisper-small-Q8_0.gguf", 269751136L,
                "9b9c8811bbcc82a7766f0fb0925614bdacb0923b2cc630daeac17108b655b860");
        add("whisper-large-v3-turbo-Q8_0.gguf", 886381728L,
                "257aa7ec9121c22c167d5e2c49e3e76b4ba0e6e27ebc13074eba0a80f8190220");
        add("cohere-transcribe-2.0-Q4_K_M.gguf", 1404711296L,
                "27ce7f9d9a69bf00353e8d69a17a4a79f070fad993a3e836ab76514589da8890");
        add("cohere-transcribe-2.0-nano-Q4_K_M.gguf", 334728224L,
                "96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81");
        // Language models (llama.cpp). Gemma 4 E4B is no longer listed, but
        // an earlier download of it still gets a checked import.
        add("gemma-4-E4B-it-Q4_0.gguf", 4590807392L,
                "a555b900214b477d8880e7832e0b8925e139b0159640036b09fe472b6f2097f2");
        add("gemma-4-E2B-it-Q4_0.gguf", 2841481184L,
                "8e30dff3ac4c8434c49a7036fa15564bdbb6044e42bf04550bf1a096ad7e6a52");
        add("Qwen3.5-2B-Q4_0.gguf", 1214873856L,
                "cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1");
    }

    private KnownModels() {}

    private static void add(String fileName, long size, String sha256) {
        BY_FILE_NAME.put(fileName.toLowerCase(Locale.ROOT), new Known(size, sha256));
    }

    /**
     * The published values for a file name, or null for a model the app
     * doesn't list. Browsers may add " (1)" to a repeated download's name;
     * that suffix is ignored.
     */
    static Known find(String fileName) {
        if (fileName == null) return null;
        String name = fileName.toLowerCase(Locale.ROOT).replaceAll(" \\(\\d+\\)(?=\\.gguf$)", "");
        return BY_FILE_NAME.get(name);
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }
}
