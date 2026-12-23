# The Rust code (src/*.rs) calls these methods back by name over JNI, which
# R8 can't see: they must be neither removed, renamed nor changed in
# signature. (Native methods and their classes are kept by the default rules.)
-keepclassmembers class dev.notune.transcribe.** {
    void onStatusUpdate(int, java.lang.String);
    void onAudioLevel(float);
    void onTextTranscribed(java.lang.String);
    void onAbTranscribed(int, java.lang.String, float);
    void onBenchmarkResult(float, float, java.lang.String);
}

# Shrink and optimize, but keep class and method names, so stack traces in
# bug reports stay readable (obfuscating would save only about 50 KB). Exact
# line numbers need the build's mapping.txt; building the release tag again
# reproduces it.
-dontobfuscate
