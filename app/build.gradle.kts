import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

java { toolchain.languageVersion.set(JavaLanguageVersion.of(17)) }

val localReleaseProperties by lazy {
    Properties().apply {
        rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }
}

fun releaseTokenLiteral(propertyName: String, environmentName: String): String {
    val token = providers.gradleProperty(propertyName).orNull
        ?: providers.environmentVariable(environmentName).orNull
        ?: localReleaseProperties.getProperty(propertyName).orEmpty()
    return "\"" + token.trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

val releaseStore = providers.environmentVariable("WYUTIMETABLE_RELEASE_STORE_FILE")
val releaseStorePassword = providers.environmentVariable("WYUTIMETABLE_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = providers.environmentVariable("WYUTIMETABLE_RELEASE_KEY_ALIAS")
val releaseKeyPassword = providers.environmentVariable("WYUTIMETABLE_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(releaseStore, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { it.isPresent }
// 4.1.8 正式 APK 的公开签名证书 SHA-256。变更须单独验证覆盖安装。
val expectedReleaseCert = "cfe0220257b4e3b197dc0833e004e92460245ba9e45b8d1bc92cc54d42f5c411"
val verifyReleaseCertificate by tasks.registering {
    doLast {
        check(hasReleaseSigning) {
            "Release 签名配置缺失，请设置 WYUTIMETABLE_RELEASE_STORE_FILE、WYUTIMETABLE_RELEASE_STORE_PASSWORD、" +
                "WYUTIMETABLE_RELEASE_KEY_ALIAS 与 WYUTIMETABLE_RELEASE_KEY_PASSWORD"
        }
        val store = rootProject.file(releaseStore.get())
        check(store.isFile) { "Release 签名库不存在" }
        val certificate = try {
            val keys = KeyStore.getInstance(store, releaseStorePassword.get().toCharArray())
            val alias = releaseKeyAlias.get()
            if (!keys.isKeyEntry(alias)) null else keys.getCertificate(alias)
        } catch (_: Exception) { throw GradleException("无法打开 Release 签名库，请核对配置") }
        check(certificate != null) { "Release 签名库中找不到配置的签名密钥" }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        check(fingerprint == expectedReleaseCert) { "Release 证书指纹与 4.1.8 不匹配，无法覆盖安装" }
    }
}
tasks.matching { it.name == "packageRelease" }.configureEach { dependsOn(verifyReleaseCertificate) }

android {
    namespace = "cn.wyu.timetable"
    compileSdk = 36
    buildToolsVersion = "35.0.1"
    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "cn.wyu.timetable"
        minSdk = 26
        targetSdk = 35
        versionCode = 77
        versionName = "5.3.0"
        buildConfigField("String", "GITHUB_RELEASE_TOKEN", releaseTokenLiteral("githubReleaseToken", "GITHUB_RELEASE_TOKEN"))
        buildConfigField("String", "GITEE_RELEASE_TOKEN", releaseTokenLiteral("giteeReleaseToken", "GITEE_RELEASE_TOKEN"))
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = rootProject.file(releaseStore.get())
                storePassword = releaseStorePassword.get()
                keyAlias = releaseKeyAlias.get()
                keyPassword = releaseKeyPassword.get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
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
