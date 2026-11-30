import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 凭据仅从本机配置或环境注入，不随项目配置提交；APK 中仍可提取此只读凭据。
val localReleaseProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val releaseToken = (providers.gradleProperty("githubReleaseToken").orNull
    ?: System.getenv("GITHUB_RELEASE_TOKEN")
    ?: localReleaseProperties.getProperty("githubReleaseToken") ?: "").trim()
val escapedReleaseToken = releaseToken.replace("\\", "\\\\").replace("\"", "\\\"")
val giteeReleaseToken = (providers.gradleProperty("giteeReleaseToken").orNull
    ?: providers.environmentVariable("GITEE_RELEASE_TOKEN").orNull
    ?: localReleaseProperties.getProperty("giteeReleaseToken") ?: "").trim()
val escapedGiteeReleaseToken = giteeReleaseToken.replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "cn.wyu.timetable"
    compileSdk = 35
    buildToolsVersion = "35.0.1"
    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "cn.wyu.timetable"
        minSdk = 26
        targetSdk = 35
        versionCode = 67
        versionName = "4.1.7"
        buildConfigField("String", "GITEE_RELEASE_TOKEN", "\"$escapedGiteeReleaseToken\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 调试和发布共用签名，便于直接覆盖安装。
    signingConfigs {
        create("shared") {
            val candidates = listOf(
                File(System.getenv("ANDROID_SDK_HOME") ?: "", ".android/debug.keystore"),
                File(System.getProperty("user.home"), ".android/debug.keystore"),
                File("D:/Android_SDK/.android/debug.keystore")
            )
            val store = candidates.firstOrNull { it.exists() }
            if (store != null) {
                storeFile = store
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            buildConfigField("String", "GITHUB_RELEASE_TOKEN", "\"$escapedReleaseToken\"")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (signingConfigs.getByName("shared").storeFile != null) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
        debug {
            buildConfigField("String", "GITHUB_RELEASE_TOKEN", "\"$escapedReleaseToken\"")
            if (signingConfigs.getByName("shared").storeFile != null) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
    }

    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "WyuTimetable-${buildType.name}-v-${versionName.replace('.', '-')}.apk"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-strikethrough:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("io.noties.markwon:ext-tasklist:4.6.2")
    implementation("io.noties.markwon:linkify:4.6.2")
    implementation("io.noties.markwon:image:4.6.2")
    implementation(project(":liquidglass"))
    // 液滴弹簧动画。
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
