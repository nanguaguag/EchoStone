import org.gradle.api.tasks.bundling.Zip
import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.melonhu.echovault"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = providers.gradleProperty("echoInstallId").get()
        resValue("string", "app_name", if (applicationId == "com.melonhu.echovault") "回响之石" else "EchoDebug")
        // Keep the default resources and Chinese/English dependency translations within the APK budget.
        resourceConfigurations += listOf("zh", "en")
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0-v4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/magiskAssets"))

    externalNativeBuild {
            cmake {
                abiFilters += listOf("arm64-v8a", "x86_64")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/magiskAssets"))

    externalNativeBuild {
        cmake {
            path = file("../native-audio-engine/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "x86_64")
        isUniversalApk = false
    }

    packaging {
        dex.useLegacyPackaging = true
        jniLibs.excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            merges += "/META-INF/LICENSE.md"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            excludes += "/org/apache/commons/codec/language/bm/**"
            excludes += "/org/apache/commons/codec/language/dmrules.txt"
            excludes += "/org/bouncycastle/**/CertPathReviewerMessages*.properties"
            excludes += "/kotlin/**/*.kotlin_builtins"
            excludes += "/kotlin/kotlin.kotlin_builtins"
            excludes += "/META-INF/androidx/**/LICENSE.txt"
            excludes += "/META-INF/*.version"
            excludes += "/DebugProbesKt.bin"
        }
    }
}

kotlin {
    jvmToolchain(21)
}

// Upstream distributes Android binaries as GitHub release assets.
val sherpaVersion = libs.versions.sherpa.get()
val sherpaDigest = libs.versions.sherpaDigest.get()
val sherpaAar = rootProject.layout.projectDirectory.file(".gradle/ai/sherpa-onnx-$sherpaVersion.aar")
val verifySherpa by tasks.registering {
    outputs.file(sherpaAar)
    outputs.upToDateWhen { false }
    doLast {
        val file = sherpaAar.asFile
        fun valid(candidate: File): Boolean {
            if (!candidate.isFile) return false
            val hash = MessageDigest.getInstance("SHA-256")
            candidate.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val length = input.read(buffer)
                    if (length < 0) break
                    hash.update(buffer, 0, length)
                }
            }
            return hash.digest().joinToString("") { "%02x".format(it) } == sherpaDigest
        }
        if (!valid(file)) {
            file.parentFile.mkdirs()
            val part = File.createTempFile("sherpa", ".part", file.parentFile)
            try {
                val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/${file.name}"
                URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
                check(valid(part)) { "Invalid sherpa-onnx AAR digest" }
                check(part.renameTo(file))
            } finally {
                part.delete()
            }
        }
    }
}

val cryptoJar by configurations.creating { isTransitive = false }
val expectedCryptoDigest = setOf(
    libs.versions.fragmentDigest.get(), libs.versions.bcDigest.get(), libs.versions.bcutilDigest.get(),
    libs.versions.pkixDigest.get(), libs.versions.biometricDigest.get()
)
val verifyCrypto by tasks.registering {
    inputs.files(cryptoJar)
    doLast {
        val hashes = cryptoJar.files.map { file ->
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            digest.joinToString("") { "%02x".format(it) }
        }
        check(hashes.toSet() == expectedCryptoDigest)
    }
}
tasks.named("preBuild").configure { dependsOn(verifyCrypto) }

dependencies {
    cryptoJar(libs.bc)
    cryptoJar(libs.pkix)
    cryptoJar(libs.bcutil)
    cryptoJar(libs.biometric)
    cryptoJar(libs.fragment)
    implementation(libs.fragment)
    implementation(libs.biometric)
    implementation(libs.pkix)
    implementation(libs.bcutil)
    implementation(libs.bc)
    implementation(files(sherpaAar).builtBy(verifySherpa))
    implementation(project(":xposed-module"))
    implementation(libs.libxposed.service)
    implementation(libs.sqlcipher)
    implementation(libs.androidx.sqlite)

    implementation(libs.androidx.core.ktx)
    implementation(libs.commons.compress)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)


    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.register<Zip>("packageMagiskModule") {
    group = "distribution"
    description = "Packages debug APK and magisk-module/ into a flashable Magisk/KernelSU ZIP."
    dependsOn("assembleDebug")

    archiveFileName.set("EchoVault-magisk-${android.defaultConfig.versionName}.zip")
    destinationDirectory.set(layout.buildDirectory.dir("outputs/magisk"))

    from(rootProject.layout.projectDirectory.dir("magisk-module")) {
        exclude("**/.DS_Store")
    }
    val abi = providers.gradleProperty("echoMagiskAbi").orElse("arm64-v8a").get()
    require(abi in setOf("arm64-v8a", "x86_64"))
    val apk = layout.buildDirectory.file("outputs/apk/debug/app-$abi-debug.apk")
    val installId = android.defaultConfig.applicationId
    inputs.property("targetAbi", abi)
    inputs.property("installId", requireNotNull(installId))
    duplicatesStrategy = DuplicatesStrategy.FAIL
    doFirst {
        check(installId == "com.melonhu.echovault") { "Production application ID required" }
        check(apk.get().asFile.length() in 1L until 30_000_000L)
    }
    from(apk) {
        rename { "EchoVault.apk" }
        into("system/priv-app/EchoVault")
    }
}

// Incremental APK updates can retain the previous DEX-sized ZIP gap. Repack the
// two generated debug outputs from scratch without invalidating compilation.
val prepareCompactDebugApks by tasks.registering(Delete::class) {
    for (abi in listOf("arm64-v8a", "x86_64")) {
        delete(layout.buildDirectory.file("outputs/apk/debug/app-$abi-debug.apk"))
    }
}
tasks.matching { it.name == "packageDebug" }.configureEach {
    dependsOn(prepareCompactDebugApks)
    val compact = rootProject.file("scripts/compact_echo_debug.py")
    val toolsDir = androidComponents.sdkComponents.sdkDirectory.get().dir("build-tools/36.0.0").asFile
    val signer = android.signingConfigs.getByName("debug")
    inputs.file(compact)
    doLast {
        for (abi in listOf("arm64-v8a", "x86_64")) {
            val apk = layout.buildDirectory.file("outputs/apk/debug/app-$abi-debug.apk").get().asFile
            if (apk.length() >= 30_000_000L) {
                val process = ProcessBuilder(
                    "python3", compact.path, apk.path, toolsDir.path,
                    requireNotNull(signer.storeFile).path, requireNotNull(signer.keyAlias)
                ).redirectErrorStream(true).start()
                process.outputStream.bufferedWriter().use {
                    it.write(requireNotNull(signer.storePassword))
                    it.newLine()
                }
                val report = process.inputStream.bufferedReader().readText()
                check(process.waitFor() == 0) { "APK compression failed $report" }
            }
            check(apk.length() in 1L until 30_000_000L) { "Unexpected APK size for $abi: ${apk.length()}" }
        }
    }
}

val syncMagiskTemplateAssets by tasks.registering(Sync::class) {
    from(rootProject.layout.projectDirectory.dir("magisk-module")) {
        exclude("**/.DS_Store")
    }
    into(layout.buildDirectory.dir("generated/magiskAssets/magisk_template"))
}

val prepareSearch by tasks.registering(Exec::class) {
    commandLine("python3", rootProject.file("scripts/prepare_search.py").path)
}
tasks.matching { it.name.startsWith("configureCMake") || it.name == "preBuild" }.configureEach {
    dependsOn(prepareSearch)
}
tasks.named("preBuild").configure { dependsOn(syncMagiskTemplateAssets) }
