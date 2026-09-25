plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "cn.wyu.timetable"
    compileSdk = 35
    buildToolsVersion = "35.0.1"
    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "cn.wyu.timetable"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "2.5"
        testInstrumentationRunner = "cn.wyu.timetable.DeviceRegressionRunner"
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
            if (signingConfigs.getByName("shared").storeFile != null) {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        // 本地测试启用 JVM 版 org.json。
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation(project(":liquidglass"))
    // 液滴弹簧动画。
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // 本地单元测试使用 JVM 版 JSON。
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
