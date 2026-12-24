import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

fun readSdkDir(): File? {
    val localProperties = rootProject.file("local.properties")
    if (localProperties.exists()) {
        val properties = Properties()
        localProperties.inputStream().use { properties.load(it) }
        properties.getProperty("sdk.dir")?.let { return File(it) }
    }
    return System.getenv("ANDROID_HOME")?.let(::File)
        ?: System.getenv("ANDROID_SDK_ROOT")?.let(::File)
}

val rustDir = layout.projectDirectory.dir("rust")
val generatedJniLibsDir = layout.buildDirectory.dir("generated/jniLibs")
val ndkVersion = "28.2.13676358"
val androidSdkDir = readSdkDir()
val ndkDir =
    androidSdkDir
        ?.resolve("ndk/$ndkVersion")
        ?.takeIf { it.isDirectory }
        ?: androidSdkDir
            ?.resolve("ndk")
            ?.listFiles()
            ?.filter { it.isDirectory }
            ?.maxByOrNull { it.name }
val hostOs = System.getProperty("os.name").lowercase()
val ndkPrebuiltTag =
    when {
        hostOs.contains("mac") -> "darwin-x86_64"
        hostOs.contains("linux") -> "linux-x86_64"
        else -> "windows-x86_64"
    }
val ndkToolchainBin = ndkDir?.resolve("toolchains/llvm/prebuilt/$ndkPrebuiltTag/bin")
val cargoExecutable =
    System.getenv("CARGO")?.takeIf { it.isNotBlank() }
        ?: File(System.getProperty("user.home"), ".cargo/bin/cargo")
            .takeIf { it.canExecute() }
            ?.absolutePath
        ?: "cargo"

val nativeTargets =
    linkedMapOf(
        "arm64-v8a" to Pair("aarch64-linux-android", "aarch64-linux-android26-clang"),
        "armeabi-v7a" to Pair("armv7-linux-androideabi", "armv7a-linux-androideabi26-clang"),
        "x86_64" to Pair("x86_64-linux-android", "x86_64-linux-android26-clang"),
        "x86" to Pair("i686-linux-android", "i686-linux-android26-clang"),
    )

val nativeBuildTasks: List<TaskProvider<Exec>> =
    nativeTargets.map { (abi, target) ->
        val (triple, clangName) = target
        val clang = ndkToolchainBin?.resolve(clangName)
        val llvmAr = ndkToolchainBin?.resolve("llvm-ar")
        val taskSuffix = abi.replace("-", "").replace("_", "")
        tasks.register<Exec>("cargoBuildNative$taskSuffix") {
            group = "build"
            description = "Compiles the adblock Rust JNI library for $abi"
            workingDir = rustDir.asFile
            commandLine(cargoExecutable, "build", "--release", "--target", triple)
            environment("CC_$triple", clang?.absolutePath ?: clangName)
            environment("AR_$triple", llvmAr?.absolutePath ?: "llvm-ar")
            environment(
                "CARGO_TARGET_${triple.uppercase().replace('-', '_')}_LINKER",
                clang?.absolutePath ?: clangName,
            )
            inputs.dir(rustDir.dir("src"))
            inputs.file(rustDir.file("Cargo.toml"))
            outputs.file(rustDir.file("target/$triple/release/libwvc_adblock.so"))
            onlyIf { clang?.exists() == true }
        }
    }

val nativeCopyTasks: List<TaskProvider<Copy>> =
    nativeTargets.entries.mapIndexed { index, (abi, target) ->
        val triple = target.first
        val taskSuffix = abi.replace("-", "").replace("_", "")
        val canCopyNativeLib = ndkToolchainBin?.resolve(target.second)?.exists() == true
        tasks.register<Copy>("copyNativeLib$taskSuffix") {
            group = "build"
            description = "Copies the compiled adblock Rust JNI library for $abi"
            dependsOn(nativeBuildTasks[index])
            from(rustDir.file("target/$triple/release/libwvc_adblock.so"))
            into(layout.buildDirectory.dir("generated/jniLibs/$abi"))
            onlyIf { canCopyNativeLib }
        }
    }

val hostNativeLibraryFileName =
    when {
        hostOs.contains("mac") -> "libwvc_adblock.dylib"
        hostOs.contains("windows") -> "wvc_adblock.dll"
        else -> "libwvc_adblock.so"
    }

val cargoBuildHost =
    tasks.register<Exec>("cargoBuildAdblockHost") {
        group = "verification"
        description = "Compiles the adblock Rust JNI library for host unit tests"
        workingDir = rustDir.asFile
        commandLine(cargoExecutable, "build", "--release")
        inputs.dir(rustDir.dir("src"))
        inputs.file(rustDir.file("Cargo.toml"))
        outputs.file(rustDir.file("target/release/$hostNativeLibraryFileName"))
    }

android {
    namespace = "com.zapvideostreamer.core.adblock"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add(generatedJniLibsDir.get().asFile.absolutePath)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
    jvmTarget.set("17")
}

ktlint {
    filter {
        exclude("**/generated/**")
    }
}

tasks.named("preBuild") {
    dependsOn(nativeCopyTasks)
}

tasks.withType<Test>().configureEach {
    dependsOn(cargoBuildHost)
    val hostLibraryDir = rustDir.dir("target/release").asFile.absolutePath
    val existingLibraryPath = System.getProperty("java.library.path").orEmpty()
    val libraryPath =
        if (existingLibraryPath.isBlank()) {
            hostLibraryDir
        } else {
            hostLibraryDir + File.pathSeparator + existingLibraryPath
        }
    systemProperty("java.library.path", libraryPath)
}

dependencies {
    implementation(project(":core:common"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
