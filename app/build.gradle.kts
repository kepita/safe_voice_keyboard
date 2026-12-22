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
// The version is set here, by hand:
// - every new feature gets the next MINOR (0.4, 0.5, … up to 0.99);
// - every build of that feature gets the next PATCH (0.4.0, 0.4.1, …).
// Raise PATCH for each build that goes to the phone. A release is a tag
// v<this version> on a commit with this version.
val appVersion = "0.30.1"

val appVersionName: String = appVersion

// versionCode from MAJOR.MINOR.PATCH: ((MAJOR*100 + MINOR)*100 + PATCH)*100,
// e.g. 0.4.0 -> 40000. The last ×100 keeps it above the earlier 0.2.3-svk.N
// builds (up to 20303), so updates install over them.
val appVersionCode: Int = run {
    val m = Regex("""^(\d+)\.(\d+)\.(\d+)""").find(appVersionName)
        ?: throw GradleException("Version '$appVersionName' isn't MAJOR.MINOR.PATCH")
    val (major, minor, patch) = m.destructured.toList().map { it.toInt() }
    if (minor > 99 || patch > 99) {
        throw GradleException("Version '$appVersionName': minor and patch must be at most 99")
    }
    ((major * 100 + minor) * 100 + patch) * 100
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
        applicationId = "io.github.kepita.safevoicekeyboard"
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

    // JVM tests (app/src/test): Android's own classes are stubs there, so
    // Log and the like return defaults instead of throwing.
    testOptions {
        unitTests.isReturnDefaultValues = true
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

    // Big keys speak the voice model's language (French for MULTI), not only
    // the phone's: every translation must be installed, so no language splits.
    bundle {
        language {
            enableSplit = false
        }
    }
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

    // JVM tests only (not in the app): JUnit, and org.json, whose Android
    // version is a stub on the JVM.
    testImplementation("junit:junit:4.13.2")
    // Pinned (tests only): newer releases are picked up on purpose, not by lint.
    //noinspection NewerVersionAvailable
    testImplementation("org.json:json:20240303")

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
    // The same CPU level for llama.cpp's copy of ggml (llm/, the on-device
    // language model), which reads it from this variable.
    environment("GGML_CPU_ARM_ARCH", "armv8.2-a+dotprod+fp16")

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
    ModelFile("parakeet-ultra-Q4_K_M.gguf",
        "c69b7a5f9071a7afd8a1818ef7ae542c386c4b01ed0cac380c19a99947646bf9"),
)

val huggingFaceRepo = "https://huggingface.co/handy-computer/parakeet-ultra-gguf/resolve/main"

fun downloadToDir(assetsDir: File, files: List<ModelFile>) {
    assetsDir.mkdirs()
    // A model bundled before (e.g. after switching models) must not ship too.
    val wanted = files.map { it.name }.toSet()
    assetsDir.listFiles { f -> f.name.endsWith(".gguf", ignoreCase = true) && f.name !in wanted }
        ?.forEach { stale ->
            println("  ✗ removing ${stale.name} (no longer bundled)")
            stale.delete()
        }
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

// ---------------------------------------------------------------------------
// Privacy gate (README → "Privacy and security checks")
// ---------------------------------------------------------------------------
// The app works fully offline. Every build checks the merged manifest (the
// app's plus every library's) against .github/audit/allowed-permissions.txt
// and fails on anything else, so no library can bring in INTERNET (or any
// other permission) unnoticed. Without INTERNET, Android blocks all sockets,
// for Java and native code alike.

/** Permissions that would let the app (or a library in it) reach the network. */
val networkPermissionMarkers = listOf(
    "INTERNET", "NETWORK_STATE", "WIFI_STATE", "NEARBY_WIFI_DEVICES",
    "BLUETOOTH", "AD_ID", "ACCESS_ADSERVICES",
)

abstract class VerifyPermissionsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val allowlist: RegularFileProperty

    /** The manifest merger's report: says which library added what. */
    @get:Internal
    abstract val mergerReport: RegularFileProperty

    @get:Input
    abstract val networkMarkers: ListProperty<String>

    @get:OutputFile
    abstract val stamp: RegularFileProperty

    @TaskAction
    fun verify() {
        val manifest = mergedManifest.get().asFile.readText()
        val requested = Regex("""<uses-permission(?:-sdk-23)?\b[^>]*?android:name\s*=\s*"([^"]+)"""")
            .findAll(manifest).map { it.groupValues[1] }.toSortedSet()
        val allowed = allowlist.get().asFile.readLines()
            .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
        fun isAllowed(name: String) = allowed.any { entry ->
            if (entry.startsWith("*")) name.endsWith(entry.substring(1)) else name == entry
        }
        val unexpected = requested.filterNot(::isAllowed)
        if (unexpected.isEmpty()) {
            stamp.get().asFile.writeText(requested.joinToString("\n", postfix = "\n"))
            return
        }
        val report = mergerReport.get().asFile.takeIf { it.exists() }?.readLines().orEmpty()
        fun origin(name: String): String {
            val at = report.indexOfFirst { it.trim() == "uses-permission#$name" }
            if (at < 0) return "unknown origin"
            val line = report.getOrNull(at + 1).orEmpty()
            return Regex("""\[([^\]]+)]""").find(line)?.groupValues?.get(1)
                ?: line.removePrefix("ADDED from ").removePrefix("MERGED from ").substringBefore(':')
        }
        val lines = unexpected.map { name ->
            val network = networkMarkers.get().any { name.contains(it) }
            val why = if (network) "NETWORK ACCESS: never allowed, the app must stay offline"
                      else "not in .github/audit/allowed-permissions.txt (needs a privacy review)"
            "  - $name, added by ${origin(name)}: $why"
        }
        throw GradleException(
            "The app would request permissions it must not have:\n" + lines.joinToString("\n") +
            "\nRemove the library or code that adds them. A library that needs network access " +
            "can't be used in this app."
        )
    }
}

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val dashed = variant.name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()
        val verify = tasks.register<VerifyPermissionsTask>("verify${cap}Permissions") {
            group = "verification"
            description = "Checks the ${variant.name} manifest's permissions against the allowlist"
            mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
            allowlist.set(rootProject.file(".github/audit/allowed-permissions.txt"))
            mergerReport.set(layout.buildDirectory.file("outputs/logs/manifest-merger-$dashed-report.txt"))
            networkMarkers.set(networkPermissionMarkers)
            stamp.set(layout.buildDirectory.file("intermediates/verified_permissions/${variant.name}.txt"))
        }
        tasks.configureEach {
            if (name == "assemble$cap" || name == "bundle$cap") dependsOn(verify)
        }
    }
}

// The libraries in the app (Java side): any change to the list fails the
// Security audit until .github/audit/allowed-dependencies.txt is updated in
// the same pull request, so a new library always gets reviewed.
// ./gradlew auditDependencies -PwriteAuditAllowlist rewrites the file.
val auditDependencies by tasks.registering {
    group = "verification"
    description = "Checks the release libraries against .github/audit/allowed-dependencies.txt"
    val classpaths = listOf("fdroidReleaseRuntimeClasspath", "standardReleaseRuntimeClasspath")
        .map { configurations.named(it) }
    val listFile = rootProject.file(".github/audit/allowed-dependencies.txt")
    val write = project.hasProperty("writeAuditAllowlist")
    doLast {
        val modules = classpaths.flatMap { cp ->
            cp.get().incoming.resolutionResult.allComponents
                .mapNotNull { it.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier }
                .map { "${it.group}:${it.module}" }
        }.toSortedSet()
        val header = listOf(
            "# Libraries in the release builds (group:name, any version), checked by",
            "# ./gradlew auditDependencies in the Security audit workflow. A change here",
            "# needs a review: no trackers, analytics, ads or network libraries.",
            "# Regenerate with ./gradlew auditDependencies -PwriteAuditAllowlist",
        )
        if (write) {
            listFile.writeText((header + modules).joinToString("\n", postfix = "\n"))
            println("Wrote ${modules.size} libraries to $listFile")
            return@doLast
        }
        val allowed = if (listFile.exists()) listFile.readLines()
            .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toSortedSet()
            else sortedSetOf()
        val added = modules - allowed
        val removed = allowed - modules
        if (added.isNotEmpty() || removed.isNotEmpty()) {
            throw GradleException(
                "The app's libraries changed (.github/audit/allowed-dependencies.txt):\n" +
                added.joinToString("") { "  + $it\n" } + removed.joinToString("") { "  - $it\n" } +
                "Review them (no trackers, analytics, ads or network libraries), then run " +
                "./gradlew auditDependencies -PwriteAuditAllowlist and commit the file."
            )
        }
        println("All ${modules.size} libraries are on the reviewed list.")
    }
}

// JniCallbacksTest reads the Rust sources and the shrinker's keep rules:
// a change to either runs the unit tests again.
tasks.withType<Test>().configureEach {
    inputs.file("proguard-rules.pro").withPropertyName("keepRules")
    inputs.dir("../src").withPropertyName("rustSources")
}
