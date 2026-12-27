import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    id("com.google.devtools.ksp")
}

// Opt in with -PautonionLanPreview=true for a separate installation and test desktop.
// Inherit the same target SDK and local network permission as the regular app.
val lanPreviewEnabled = providers.gradleProperty("autonionLanPreview").orNull == "true"

android {
    namespace = "com.autonion.automationcompanion"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.autonion.automationcompanion"
        minSdk = 24
        targetSdk = 37
        versionCode = 16
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // 👇 REQUIRED for native build
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_ALIGN_16KB=ON"
            }
        }
    }

    // 👇 REQUIRED to enable CMake
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        if (lanPreviewEnabled) {
            create("lanPreview") {
                initWith(getByName("debug"))
                // Keep temporary pairings and permission changes off existing installs.
                applicationIdSuffix = ".lanpreview"
                matchingFallbacks += "debug"
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    if (lanPreviewEnabled) {
        testBuildType = "lanPreview"
        sourceSets.getByName("lanPreview").kotlin.directories.add("src/debug/java")
        // Compare visibility against the same preview installation and saved rules.
        if (providers.gradleProperty("autonionScopedPicker").orNull == "true") {
            sourceSets.getByName("lanPreview").manifest.srcFile("src/lanPreview/ScopedPickerManifest.xml")
        }
    }

    // Use Java 17 for Compose
    compileOptions {
        // Backport java.time used by System Context triggers to Android 7 (API 24/25).
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        compose = true
        buildConfig = true
    }

    androidResources {
        noCompress += listOf("tflite", "onnx", "gguf")
    }
}

// AGP's default 2.2.10 Compose mapping tool was never published. Match the
// Compose compiler so optimized releases also retain Compose crash mappings.
configurations.matching { it.name == "composeMappingProducerClasspath" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name == "compose-group-mapping") {
            useVersion(libs.versions.kotlin.get())
            because("The mapping producer must match the project's Compose compiler")
        }
    }
}

// The 0.1.7 JNI logger passes the first 100 bytes of every prompt to logcat,
// including in release builds. Redact only the constant format string in a
// private copy. Keep the ELF size and offsets unchanged, and fail closed on
// dependency changes until the upstream logger has been reviewed again.
abstract class PreparePrivateLlama : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceAar: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputAar: RegularFileProperty

    @TaskAction
    fun prepare() {
        val source = sourceAar.singleFile
        val digest = MessageDigest.getInstance("SHA-256").digest(source.readBytes())
        check(digest.joinToString("") { "%02x".format(it) } ==
            "ddcbbebd5d4f785874675b39008a090285a8987b795c1b27943c91400fe6480d") {
            "Review the new llama-kotlin-android native logger before packaging it"
        }
        val format = "Prompt: %.100s...".toByteArray()
        val redacted = "Prompt redacted".toByteArray().copyOf(format.size)
        val sanitized = mutableSetOf<String>()
        ZipFile(source).use { input ->
            ZipOutputStream(outputAar.get().asFile.outputStream().buffered()).use { output ->
                for (entry in input.entries()) {
                    val bytes = input.getInputStream(entry).use { it.readBytes() }
                    if (entry.name.endsWith("/libllama-android.so")) {
                        val marker = bytes.toString(Charsets.ISO_8859_1)
                        val index = marker.indexOf("Prompt: %.100s...\u0000")
                        check(index >= 0 && marker.lastIndexOf("Prompt: %.100s...") == index)
                        redacted.copyInto(bytes, index)
                        sanitized.add(entry.name)
                    }
                    output.putNextEntry(ZipEntry(entry.name).apply { time = 0L })
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }
        check(sanitized == setOf("jni/arm64-v8a/libllama-android.so", "jni/x86_64/libllama-android.so"))
    }
}

val llamaSource by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
val privateLlama = tasks.register<PreparePrivateLlama>("preparePrivateLlama") {
    sourceAar.from(llamaSource)
    outputAar.set(layout.buildDirectory.file("generated/private-llama/llama-kotlin-android.aar"))
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.java.websocket)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.runtime)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.material3)

    // Compose UI libraries (no explicit versions because BOM or explicit coordinates below)
    implementation(libs.androidx.ui) // adjust if you have BOM or catalog entry
    //implementation("androidx.compose.material3:material3:1.4.0")
    implementation(libs.androidx.activity.compose)
    implementation("androidx.window:window:1.5.0")
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.litert.support.api)

    // Optional: helpful tooling for preview and debug
    debugImplementation(libs.androidx.ui.tooling)

    //Location Based Trigger
    implementation(libs.play.services.location)
    implementation("androidx.core.locationbutton:locationbutton-compose:1.0.0-alpha01")
    implementation(libs.androidx.biometric)
    implementation(libs.osmdroid.android)
    implementation(libs.androidx.preference)
    implementation(libs.osmdroid.mapsforge)
    implementation(libs.mapsforge.map.android)
    implementation(libs.mapsforge.map.reader)
    implementation(libs.mapsforge.themes)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    //kapt(libs.androidx.room.compiler)
    ksp(libs.androidx.room.compiler)

    implementation(libs.compose.icons)

    //Gesture Recording Playback
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.localbroadcastmanager)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.savedstate)



    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)

    // TensorFlow Lite
    // LiteRT (formerly TensorFlow Lite)
    implementation(libs.tensorflow.lite)
    implementation(libs.litert.api)
    implementation(libs.litert.gpu.api)
    implementation(libs.litert.gpu)
    implementation(libs.litert.support.api)
    
    // Gson for JSON parsing
    implementation(libs.gson)
    implementation(libs.okhttp)

    // ML Kit Text Recognition (OCR)
    implementation(libs.mlkit.text.recognition)

    // ONNX Runtime (for MiniLM sentence embedding)
    implementation(libs.onnxruntime.android)

    // MediaPipe GenAI (for On-Device LLM / Gemma)
    implementation(libs.mediapipe.tasks.genai)
    
    // Retrofit (for Local Server LLM integration later)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    
    // Langchain4j (for chat memory and Ollama integration)
    // Exclude opennlp-tools: uses MethodHandle.invoke (requires API 26+), not needed for our use case
    implementation(libs.langchain4j) {
        exclude(group = "org.apache.opennlp")
    }
    implementation(libs.dev.langchain4j.ollama) {
        exclude(group = "org.apache.opennlp")
    }
    implementation(libs.langchain4j.open.ai) {
        exclude(group = "org.apache.opennlp")
    }

    // Security — Encrypted SharedPreferences for API key storage
    implementation(libs.androidx.security.crypto)

    // Play Age Signals determines applicable sharing features for the current user.
    implementation(libs.play.age.signals)
    implementation(libs.kotlinx.coroutines.play.services)

    // Play In-App Updates (remind users when a new version is available)
    implementation(libs.play.app.update)
    implementation(libs.play.app.update.ktx)

    // llama.cpp Kotlin wrapper (for GGUF on-device SLM inference)
    llamaSource(libs.llama.kotlin.android)
    implementation(files(privateLlama.flatMap { it.outputAar }))
}
