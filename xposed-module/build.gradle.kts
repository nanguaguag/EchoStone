plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.melonhu.echovault.xposed"
    compileSdk = 37

    defaultConfig {
        minSdk = 29
        val installId = providers.gradleProperty("echoInstallId").get()
        buildConfigField("String", "BRIDGE_AUTHORITY", "\"$installId.bridge\"")
        buildConfigField("String", "TARGET_PACKAGE", "\"$installId\"")
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    compileOnly(libs.libxposed.api)
    testImplementation(libs.junit)
}
