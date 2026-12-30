import java.security.MessageDigest
import java.time.Instant
import java.util.Locale

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.xilon.jarvis"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    defaultConfig {
        applicationId = "com.aistudio.xilonholo.jrvs"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release")
            }
        }
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.3.0-holo"
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("lib/**/libonnxruntime.so")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // implementation("androidx.compose.material:material-icons-extended") // Commented out for APK size optimization

    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.35")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.24.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.apache.commons:commons-compress:1.27.1")

    testImplementation("junit:junit:4.13.2")
}

val sherpaEnabled = providers.gradleProperty("enableSherpa").orNull == "true"
if (sherpaEnabled) {
    android.sourceSets.getByName("main").java.srcDir("src/sherpa/java")
    dependencies {
        implementation("com.github.k2-fsa:sherpa-onnx:v1.12.38")
    }
}

val exportDebugApkToBinaries by tasks.registering(Copy::class) {
    group = "distribution"
    description = "Copies the compiled debug APK into the root binaries/ directory."
    from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
    into(rootProject.layout.projectDirectory.dir("binaries"))
    rename { "xilon-jarvis-debug.apk" }
    doLast {
        val outApk = rootProject.layout.projectDirectory.file("binaries/xilon-jarvis-debug.apk").asFile
        if (outApk.isFile) {
            val md = MessageDigest.getInstance("SHA-256")
            outApk.inputStream().use { input ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            val sha = md.digest().joinToString("") { b -> "%02x".format(b) }
            val sizeMb = String.format(Locale.US, "%.2f", outApk.length() / (1024.0 * 1024.0))
            val infoFile = rootProject.layout.projectDirectory.file("binaries/APK_INFO.txt").asFile
            infoFile.writeText(
                "File: binaries/xilon-jarvis-debug.apk\n" +
                    "ApplicationId: com.aistudio.xilonholo.jrvs\n" +
                    "Version: 0.3.0-holo (code 2)\n" +
                    "Size: ${outApk.length()} bytes ($sizeMb MB)\n" +
                    "SHA-256: $sha\n" +
                    "BuiltAt: ${Instant.now()}\n"
            )
            logger.lifecycle("Exported APK -> ${outApk.absolutePath} ($sizeMb MB, SHA-256: $sha)")
        }
    }
}

afterEvaluate {
    tasks.named("assembleDebug").configure {
        finalizedBy(exportDebugApkToBinaries)
    }
}
