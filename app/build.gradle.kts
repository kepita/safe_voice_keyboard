import java.io.FileInputStream
import java.security.MessageDigest

plugins {
    id("com.android.application")
}

// ABIs to build native code for. Releases ship arm64 only; pass e.g.
// -PtargetAbis=x86_64 (comma-separated) to run on an x86_64 emulator.
val targetAbis = (project.findProperty("targetAbis") as String? ?: "arm64-v8a")
    .split(",").map { it.trim() }.filter { it.isNotEmpty() }

// ---------------------------------------------------------------------------
// Versioning (README → "Versioning")
// ---------------------------------------------------------------------------
// Fork releases are git tags v<upstream version>-ultra.<N>, e.g. v0.2.3-ultra.1.
// A build of a tagged commit is versioned exactly like the tag; later commits
// get "-dev.<commits since the tag>+<commit>" so test builds can't pass for a
// release. Without git or a fork tag (e.g. a shallow clone), the fallback is
// used: keep it at the latest release.
val fallbackVersion = "0.2.3-ultra.32"

fun gitDescribe(): String? = try {
    val out = providers.exec {
        workingDir = rootProject.projectDir
        commandLine("git", "describe", "--tags", "--long", "--abbrev=7", "--match", "v*-ultra.*")
        isIgnoreExitValue = true
    }
    if (out.result.get().exitValue == 0) out.standardOutput.asText.get().trim() else null
} catch (e: Exception) {
    null // no git installed
}

val appVersionName: String = gitDescribe()
    ?.let { Regex("""^v(.+)-(\d+)-g([0-9a-f]+)$""").matchEntire(it) }
    ?.let { m ->
        val (tag, commits, hash) = m.destructured
        if (commits == "0") tag else "$tag-dev.$commits+$hash"
    }
    ?: fallbackVersion

// versionCode from the release part of the name: MAJOR.MINOR.PATCH-ultra.N
// -> ((MAJOR*100 + MINOR)*100 + PATCH)*100 + N, e.g. 0.2.3-ultra.1 -> 20301.
// It only ever grows: with each fork release and with each new upstream base.
// Dev builds share their release's code (they install over it).
val appVersionCode: Int = run {
    val m = Regex("""^(\d+)\.(\d+)\.(\d+)-ultra\.(\d+)""").find(appVersionName)
        ?: throw GradleException("Version '$appVersionName' isn't MAJOR.MINOR.PATCH-ultra.N")
    val (major, minor, patch, n) = m.destructured.toList().map { it.toInt() }
    if (minor > 99 || patch > 99 || n > 99) {
        throw GradleException("Version '$appVersionName': minor, patch and N must be at most 99")
    }
    ((major * 100 + minor) * 100 + patch) * 100 + n
}

// Show every javac deprecation/unchecked warning instead of a summary note,
// so new ones get noticed.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
}

// For CI: ./gradlew -q printVersionName / printVersionCode
tasks.register("printVersionName") { doLast { println(appVersionName) } }
tasks.register("printVersionCode") { doLast { println(appVersionCode) } }

android {
    namespace = "dev.notune.transcribe"
    compileSdk = 36

    defaultConfig {
        // Own app ID so this fork installs alongside the original
        // (dev.notune.transcribe) for side-by-side comparison.
        applicationId = "dev.notune.transcribe.ultra"
        minSdk = 26
        targetSdk = 36
        // Derived from git tags, see "Versioning" above.
        versionCode = appVersionCode
        versionName = appVersionName
        ndk {
            abiFilters += targetAbis
        }
    }

    // "standard" (GitHub releases, Google Play) ships the Parakeet model;
    // "fdroid" is the same app without it: F-Droid builds everything from
    // source, so users import a model they downloaded in their browser.
    flavorDimensions += "distribution"
    productFlavors {
        create("standard") {
            dimension = "distribution"
        }
        create("fdroid") {
            dimension = "distribution"
        }
    }

    // Release signing key: release.keystore in the project root (CI decodes it
    // from the KEYSTORE_BASE64 secret, see README "Signing"). Without it, or
    // with an empty file, release builds come out unsigned instead of failing.
    val releaseKeystore = rootProject.file("release.keystore")
    val hasReleaseKeystore = releaseKeystore.isFile && releaseKeystore.length() > 0

    signingConfigs {
        create("release") {
            val ksFile = releaseKeystore
            if (hasReleaseKeystore) {
                storeFile = ksFile
                // No password fallback: a missing STORE_PASS/KEY_PASS fails
                // release signing with a clear error instead of trying a
                // guessable default.
                storePassword = System.getenv("STORE_PASS")
                keyAlias = System.getenv("KEY_ALIAS") ?: "release"
                keyPassword = System.getenv("KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            // R8 drops the unused parts of Material/AppCompat. Native code
            // calls back into Java by name; proguard-rules.pro keeps those.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKeystore) signingConfigs.getByName("release") else null
        }
        debug {
            // A test build can never be mistaken for a release.
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        // Java 17 language level; D8 desugars it for minSdk 26.
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Source sets — the Rust-built .so files land in jniLibs via cargo-ndk
    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false          // extractNativeLibs=false (16KB safe)
            // Already stripped of debug info by cargoNdkBuild; AGP's stripping
            // would also remove the function names native crash traces show.
            keepDebugSymbols += "**/*.so"
        }
    }

    // Play Asset Delivery: large model files go into a separate asset pack
    // so the base module stays under the 200 MB Play Store limit. Only the
    // standard flavor is built as a bundle.
    assetPacks += listOf(":model_assets")
}

// For APK builds (assemble/install), asset packs are ignored by AGP so we
// must include the asset-pack assets as an extra source directory.  For
// bundle builds the asset pack module handles delivery and we must NOT add
// the directory here (would cause duplicate-resource errors).
val isBundle = gradle.startParameter.taskNames.any {
    it.contains("bundle", ignoreCase = true)
}
if (!isBundle) {
    android.sourceSets.getByName("standard") {
        assets.srcDirs(rootProject.file("model_assets/src/main/assets"))
    }
}

dependencies {
    // Material Components (Material 3 / Material You). Pulls in AppCompat.
    implementation("com.google.android.material:material:1.14.0")

    // kotlin-stdlib-jdk7/jdk8 (pulled in via kotlinx-coroutines-android) are
    // aligned by kotlin-stdlib's own constraints to the resolved stdlib, so no
    // duplicate-class workaround is needed.
}

// ---------------------------------------------------------------------------
// Rust / cargo-ndk build task
// ---------------------------------------------------------------------------

val cargoNdkBuild by tasks.registering(Exec::class) {
    description = "Build Rust native code via cargo-ndk"
    group = "build"

    workingDir = rootProject.projectDir   // Cargo.toml lives at project root

    // Detect NDK path from local.properties or env
    val ndkDir = project.findProperty("ndk.dir")?.toString()
        ?: System.getenv("ANDROID_NDK_HOME")
        ?: System.getenv("ANDROID_NDK")
        ?: android.ndkDirectory.absolutePath

    environment("ANDROID_NDK_HOME", ndkDir)
    // transcribe-cpp-sys builds its C++ core through CMake, whose Android
    // platform detection needs one of these (ANDROID_NDK_HOME is not enough).
    environment("ANDROID_NDK_ROOT", ndkDir)
    environment("ANDROID_NDK", ndkDir)
    // ggml cannot autodetect the CPU when cross-compiling and falls back to
    // baseline armv8-a, losing the dotprod/fp16 kernels its quantized matmuls
    // rely on (several times slower). armv8.2-a+dotprod+fp16 is supported by
    // arm64 phones from ~2018 on; the engine refuses older CPUs with a clear
    // error at load (see check_cpu_features in src/engine.rs) instead of
    // crashing mid-inference.
    environment("TRANSCRIBE_CMAKE_ARGS", "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16")
    // llama.cpp's copy of ggml (llm/, the on-device language model) reads
    // its CPU level from this variable: dotprod for the fast quantized
    // matmuls, but no +fp16. With +fp16, ggml sums some vectors (e.g.
    // attention over the f16 KV cache) in 16-bit floats, and Gemma's large
    // activations overflow them: NaN, and the model only writes <pad>.
    environment("GGML_CPU_ARM_ARCH", "armv8.2-a+dotprod")

    val jniLibsDir = project.file("src/main/jniLibs")

    commandLine(
        listOf("cargo", "ndk") +
            targetAbis.flatMap { listOf("-t", it) } +
            // The app's minSdk; llama.cpp needs at least API 23 (posix_madvise).
            listOf("--platform", "26") +
            // --workspace: also the language model library (llm/).
            listOf("-o", jniLibsDir.absolutePath, "build", "--release", "--workspace")
    )

    // Copy libc++_shared.so from NDK (needed because Rust links against it
    // dynamically), then drop the debug info from both libraries: the NDK's
    // libc++ alone carries 7.5 MB of it. The symbol tables stay, so native crash
    // traces keep their function names. Stripped here with the NDK's own tool,
    // not by AGP, whose stripping quietly does nothing when it doesn't find the
    // NDK it expects; builds must come out the same everywhere (F-Droid).
    doLast {
        val ndkPath = environment["ANDROID_NDK_HOME"] as String
        val triples = mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android")
        val llvmStrip = file("$ndkPath/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip")
        if (!llvmStrip.exists()) {
            throw GradleException("llvm-strip not found in NDK at: ${llvmStrip.absolutePath}")
        }
        targetAbis.forEach { abi ->
            val triple = triples[abi] ?: throw GradleException("Unsupported ABI: $abi")
            val libcpp = file("$ndkPath/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/$triple/libc++_shared.so")
            if (!libcpp.exists()) {
                throw GradleException("libc++_shared.so not found in NDK at: ${libcpp.absolutePath}")
            }
            val destDir = File(jniLibsDir, abi)
            destDir.mkdirs()
            libcpp.copyTo(File(destDir, "libc++_shared.so"), overwrite = true)
            println("Copied libc++_shared.so ($abi) from NDK")

            destDir.listFiles { f -> f.name.endsWith(".so") }!!.forEach { lib ->
                val exitCode = ProcessBuilder(llvmStrip.absolutePath, "--strip-debug", lib.absolutePath)
                    .inheritIO()
                    .start()
                    .waitFor()
                if (exitCode != 0) {
                    throw GradleException("llvm-strip failed on ${lib.name} (exit code $exitCode)")
                }
            }
        }
    }

    outputs.dir(jniLibsDir)
    // No input tracking — always run and let cargo's own incremental build
    // decide what to recompile (a no-op cargo invocation is fast). Without
    // this, Gradle sees unchanged outputs and skips Rust rebuilds entirely.
    outputs.upToDateWhen { false }
}

// Wire the cargo-ndk build into the Android build lifecycle
tasks.named("preBuild") {
    dependsOn(cargoNdkBuild)
}

// ---------------------------------------------------------------------------
// Model asset download task
// ---------------------------------------------------------------------------

data class ModelFile(val name: String, val sha256: String)

// The bundled GGUF goes into the model_assets asset pack so the base module
// stays under the Play Store 200 MB compressed-download limit.
val modelPackFiles = listOf(
    ModelFile("parakeet-tdt-0.6b-v3-Q4_K_M.gguf",
        "b68557be1e3c40207fd7c4bd9d63f1d3316b963f15325bfb0cc16a8bb0ffd181"),
)

val huggingFaceRepo = "https://huggingface.co/handy-computer/parakeet-tdt-0.6b-v3-gguf/resolve/main"

fun downloadToDir(assetsDir: File, files: List<ModelFile>) {
    assetsDir.mkdirs()
    files.forEach { model ->
        val destFile = File(assetsDir, model.name)
        if (destFile.exists() && model.sha256.isNotEmpty()) {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(destFile).use { fis ->
                val buf = ByteArray(8192)
                var read: Int
                while (fis.read(buf).also { read = it } != -1) {
                    digest.update(buf, 0, read)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (hash == model.sha256) {
                println("  ✓ ${model.name} already downloaded and verified")
                return@forEach
            } else {
                println("  ✗ ${model.name} checksum mismatch, re-downloading...")
                destFile.delete()
            }
        }

        if (!destFile.exists()) {
            println("  ↓ Downloading ${model.name}...")
            val downloadUrl = "$huggingFaceRepo/${model.name}?download=true"
            val proc = ProcessBuilder("curl", "-L", "-f", "-o", destFile.absolutePath, downloadUrl)
                .inheritIO()
                .start()
            val exitCode = proc.waitFor()
            if (exitCode != 0) {
                throw GradleException("Failed to download ${model.name} (curl exit code $exitCode)")
            }

            if (model.sha256.isNotEmpty()) {
                val digest = MessageDigest.getInstance("SHA-256")
                FileInputStream(destFile).use { fis ->
                    val buf = ByteArray(8192)
                    var read: Int
                    while (fis.read(buf).also { read = it } != -1) {
                        digest.update(buf, 0, read)
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                if (hash != model.sha256) {
                    throw GradleException(
                        "Checksum verification failed for ${model.name}:\n" +
                        "  Expected: ${model.sha256}\n" +
                        "  Got:      $hash"
                    )
                }
                println("  ✓ ${model.name} verified")
            }
        }
    }
}

val downloadModels by tasks.registering {
    description = "Download the built-in speech model (GGUF)"
    group = "build"

    // The GGUF -> asset pack (separate install-time delivery)
    val packAssetsDir = rootProject.file("model_assets/src/main/assets/builtin-model")

    outputs.dir(packAssetsDir)

    doLast {
        downloadToDir(packAssetsDir, modelPackFiles)
    }
}

// Only the standard flavor bundles the model; fdroid builds never download it.
tasks.matching { it.name.matches(Regex("preStandard\\w*Build")) }.configureEach {
    dependsOn(downloadModels)
}
