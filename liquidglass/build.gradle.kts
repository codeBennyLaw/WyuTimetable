// Vendored copy of https://github.com/qmdeve/AndroidLiquidGlassView (MIT).
// Rewritten for this project's AGP 8.x toolchain.
plugins {
    id("com.android.library")
}

java { toolchain.languageVersion.set(JavaLanguageVersion.of(17)) }

android {
    namespace = "com.qmdeve.liquidglass"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.annotation:annotation-jvm:1.9.1")
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
}
