import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.android.apksig.SigningCertificateLineage

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

java { toolchain.languageVersion.set(JavaLanguageVersion.of(17)) }

val releaseStore = providers.environmentVariable("WYUTIMETABLE_RELEASE_STORE_FILE")
val releaseStorePassword = providers.environmentVariable("WYUTIMETABLE_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = providers.environmentVariable("WYUTIMETABLE_RELEASE_KEY_ALIAS")
val releaseKeyPassword = providers.environmentVariable("WYUTIMETABLE_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(releaseStore, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { it.isPresent }
// 当前正式 APK 的公开签名证书 SHA-256。
val expectedReleaseCert = "e23040cadbccb360b467113f3154134d0443339a86121c57c1b5f17ab410494e"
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
        check(fingerprint == expectedReleaseCert) { "Release 证书指纹与项目配置不匹配" }
    }
}
tasks.matching { it.name == "packageRelease" }.configureEach { dependsOn(verifyReleaseCertificate) }

// Android 8 使用旧证书的 v2 签名，Android 9 起使用携带轮换证明的新证书。
// 此步骤属于 assembleRelease，避免发布仍无法覆盖旧版的普通签名包。
val signReleaseMigration by tasks.registering {
    dependsOn("packageRelease")
    doLast {
        val legacyCert = "cfe0220257b4e3b197dc0833e004e92460245ba9e45b8d1bc92cc54d42f5c411"
        fun fingerprint(cert: java.security.cert.Certificate) = MessageDigest.getInstance("SHA-256")
            .digest(cert.encoded).joinToString("") { "%02x".format(it) }
        fun signer(source: String, expected: String): ApkSigner.SignerConfig {
            fun setting(key: String) = providers.environmentVariable("WYUTIMETABLE_${source}_$key").orNull
                ?: throw GradleException("缺少 ${source} 签名配置")
            try {
                val store = KeyStore.getInstance(rootProject.file(setting("STORE_FILE")), setting("STORE_PASSWORD").toCharArray())
                val alias = setting("KEY_ALIAS")
                val certificate = store.getCertificate(alias) as X509Certificate
                check(fingerprint(certificate) == expected) { "签名证书不匹配" }
                val key = store.getKey(alias, setting("KEY_PASSWORD").toCharArray()) as PrivateKey
                return ApkSigner.SignerConfig.Builder(source.lowercase(), key, listOf(certificate)).build()
            } catch (_: Exception) { throw GradleException("无法加载 $source 签名，请核对本机配置与证书") }
        }
        val lineage = SigningCertificateLineage.readFromFile(file("signing/release.lineage"))
        check(lineage.certificatesInLineage.map(::fingerprint) == listOf(legacyCert, expectedReleaseCert)) {
            "签名继承关系与历史发布证书不匹配"
        }
        val legacy = signer("LEGACY", legacyCert)
        val current = signer("RELEASE", expectedReleaseCert)
        val apk = layout.buildDirectory.file("outputs/apk/release/WyuTimetable-release-v-${android.defaultConfig.versionName!!.replace('.', '-')}.apk").get().asFile
        val rotated = temporaryDir.resolve(apk.name)
        // 已在 Android 8 安装过新证书版本的用户不能使用旧证书 v2 签名，另提供兼容包。
        val android8 = apk.resolveSibling(apk.name.replace("release-v-", "release-android8-v-"))
        ApkSigner.Builder(listOf(current)).setInputApk(apk).setOutputApk(android8)
            .setMinSdkVersion(26).setV1SigningEnabled(false).setV2SigningEnabled(true)
            .setV3SigningEnabled(true).setV4SigningEnabled(false).build().sign()
        val android8Verified = ApkVerifier.Builder(android8).setMinCheckedPlatformVersion(26)
            .setMaxCheckedPlatformVersion(27).build().verify()
        check(android8Verified.isVerified && android8Verified.signerCertificates.map(::fingerprint) ==
            listOf(expectedReleaseCert)) { "Android 8 兼容包签名校验失败" }
        ApkSigner.Builder(listOf(legacy, current)).setInputApk(apk).setOutputApk(rotated)
            .setSigningCertificateLineage(lineage).setMinSdkVersion(26).setMinSdkVersionForRotation(28)
            .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true)
            .setV4SigningEnabled(false).build().sign()
        for (api in listOf(26, 28, 33, 36)) {
            val verified = ApkVerifier.Builder(rotated).setMinCheckedPlatformVersion(api)
                .setMaxCheckedPlatformVersion(api).build().verify()
            check(verified.isVerified && verified.signerCertificates.map(::fingerprint) ==
                listOf(if (api < 28) legacyCert else expectedReleaseCert)) { "API $api 的迁移签名校验失败" }
        }
        Files.move(rotated.toPath(), apk.toPath(), StandardCopyOption.REPLACE_EXISTING)
        file("${apk.path}.idsig").delete()
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn(signReleaseMigration) }

android {
    namespace = "cn.wyu.timetable"
    compileSdk = 36
    buildToolsVersion = "35.0.1"
    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "cn.wyu.timetable"
        minSdk = 26
        targetSdk = 35
        versionCode = 85
        versionName = "5.3.8"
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
}
