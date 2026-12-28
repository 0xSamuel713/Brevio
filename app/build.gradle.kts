import java.security.MessageDigest
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.local.pdf"
    compileSdk = 36
    ndkVersion = "30.0.16248370"
    defaultConfig {
        val production = providers.gradleProperty("brevioProduction").orNull == "true"
        applicationId = if (production) "app.brevio.reader" else "app.local.pdf"
        minSdk = 36
        targetSdk = 36
        versionCode = 10000
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("core/fixtures"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging.jniLibs.useLegacyPackaging = false
    buildTypes {
        debug {
            if (providers.gradleProperty("brevioProduction").orNull == "true") applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.11.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.11.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
}

val sdk = androidComponents.sdkComponents.sdkDirectory
val ndkRev = android.ndkVersion
val core = rootProject.file("core")
val pdfium = rootProject.file("vendor/pdfium/android-arm64")
val engine = pdfium.resolve("lib/libpdfium.so")
val notices = tasks.register<Sync>("pdfiumNotices") {
    from(pdfium) { include("LICENSE", "VERSION", "licenses/**"); into("pdfium") }
    into(layout.buildDirectory.dir("notices"))
}
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("notices"))
tasks.named("preBuild") { dependsOn(notices) }
val triple = "aarch64-linux-android"
val abi = "arm64-v8a"
val cargoHome = System.getenv("CARGO_HOME") ?: "${System.getProperty("user.home")}/.cargo"
val windows = System.getProperty("os.name").startsWith("Windows")
val cargoBin = file("$cargoHome/bin/cargo" + if (windows) ".exe" else "")
val host = when {
    windows -> "windows-x86_64"
    System.getProperty("os.name").startsWith("Mac") -> "darwin-x86_64"
    else -> "linux-x86_64"
}
listOf("debug", "release").forEach { mode ->
    val suffix = mode.replaceFirstChar { it.uppercase() }
    val generated = layout.buildDirectory.dir("rust/$mode")
    val rust = tasks.register<Exec>("cargo$suffix") {
        workingDir(core)
        val bin = sdk.get().dir("ndk/$ndkRev/toolchains/llvm/prebuilt/$host/bin").asFile
        val clang = bin.resolve(if (windows) "clang.exe" else "clang")
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", clang)
        environment("CARGO_TARGET_DIR", core.resolve("target"))
        environment("RUSTFLAGS", "-C link-arg=--target=aarch64-linux-android36 -C link-arg=-Wl,-z,max-page-size=16384")
        commandLine(if (cargoBin.exists()) cargoBin.absolutePath else "cargo", "build", "--locked", "--target", triple)
        if (mode == "release") args("--release")
        doFirst {
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(engine.readBytes()).joinToString("") { "%02x".format(it) }
            check(hash == "99c450307e1f381c27bd5690f5aa5b7a3fcda8ba678433402a1613810a97a644")
            check(bin.resolve("../sysroot/usr/lib/$triple/36").isDirectory) { "Install NDK $ndkRev with API 36" }
        }
    }
    val stage = tasks.register<Sync>("stageRust$suffix") {
        dependsOn(rust)
        from(core.resolve("target/$triple/$mode/libreader.so")) { into(abi) }
        from(engine) { into(abi) }
        into(generated)
    }
    android.sourceSets.getByName(mode).jniLibs.srcDir(generated)
    tasks.matching { it.name == "merge${suffix}JniLibFolders" }.configureEach { dependsOn(stage) }
}







