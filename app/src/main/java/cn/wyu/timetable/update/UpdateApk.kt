package cn.wyu.timetable.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.update.ReleaseUpdates.DownloadFailure
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.security.MessageDigest

/** 保存下载的安装包，并检查文件内容、版本和签名。 */
internal object UpdateApk {
    const val MAX_APK_SIZE = 100L * 1024 * 1024

    class Failure(val reason: DownloadFailure) : IllegalArgumentException(reason.label)

    /** 只接受与 Release 标签版本匹配的 APK，不回退到未标版本的附件。 */
    fun fileName(version: String) =
        "WyuTimetable-release-v-${version.replace('.', '-')}.apk"

    internal fun android8FileName(version: String) =
        "WyuTimetable-release-android8-v-${version.replace('.', '-')}.apk"

    @Suppress("DEPRECATION")
    internal fun needsAndroid8CurrentKey(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 28) return false
        val signers = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
        return signers?.singleOrNull()?.let {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { byte -> "%02x".format(byte) }
        } == "e23040cadbccb360b467113f3154134d0443339a86121c57c1b5f17ab410494e"
    }

    fun download(
        context: Context,
        update: ReleaseUpdates.Update,
        onProgress: (Int) -> Unit,
        openResponse: () -> HttpURLConnection
    ): File {
        val expectedSize = update.size
        if (expectedSize !in 1..MAX_APK_SIZE) throw Failure(DownloadFailure.DETAILS)
        val dir = File(context.cacheDir, "updates")
        if (!dir.isDirectory && !dir.mkdirs()) throw Failure(DownloadFailure.WRITE)
        if (dir.usableSpace < expectedSize) throw Failure(DownloadFailure.SPACE)
        val target = File(dir, fileName(update.version))
        // 取消后立即重试时，旧连接可能仍在退出，临时文件必须互相隔离。
        val part = saveArtifact { File.createTempFile("app-release-", ".part.apk", dir) }
        try {
            val response = openResponse()
            try {
                response.inputStream.use { input ->
                    saveArtifact { part.outputStream().buffered() }.use { output ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(64 * 1024)
                        var received = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            received += count
                            if (received > expectedSize) throw Failure(DownloadFailure.CORRUPTED)
                            digest.update(buffer, 0, count)
                            saveArtifact { output.write(buffer, 0, count) }
                            onProgress((received * 100 / expectedSize).toInt().coerceAtMost(99))
                        }
                        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                        if (received != expectedSize ||
                            (update.digest.isNotEmpty() && actual != update.digest))
                            throw Failure(DownloadFailure.CORRUPTED)
                        saveArtifact { output.flush() }
                    }
                }
            } finally {
                response.disconnect()
            }
            verify(context, part, update.version)
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            target.delete()
            if (!part.renameTo(target)) throw Failure(DownloadFailure.WRITE)
            return target
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }

    private inline fun <T> saveArtifact(write: () -> T): T = try {
        write()
    } catch (_: IOException) {
        throw Failure(DownloadFailure.WRITE)
    }

    @Suppress("DEPRECATION")
    fun verify(context: Context, file: File, version: String) {
        val modern = Build.VERSION.SDK_INT >= 28
        val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw Failure(DownloadFailure.INVALID_APK)
        val installed = pm.getPackageInfo(context.packageName, flags)
        val code = if (modern) archive.longVersionCode else archive.versionCode.toLong()
        if (archive.packageName != context.packageName) throw Failure(DownloadFailure.PACKAGE)
        if (archive.versionName != version || code <= BuildConfig.VERSION_CODE) throw Failure(DownloadFailure.VERSION)
        val candidate = if (modern) archive.signingInfo?.apkContentsSigners else archive.signatures
        val current = if (modern) installed.signingInfo?.apkContentsSigners else installed.signatures
        // 使用 PackageManager 解析的 APK 签名历史，只接受从当前签名向后继签名升级。
        val history = if (modern && archive.signingInfo?.hasMultipleSigners() == false)
            archive.signingInfo?.signingCertificateHistory?.toList() else null
        if (!UpdateSignatures.accepts(current?.toSet().orEmpty(), candidate?.toSet().orEmpty(), history))
            throw Failure(DownloadFailure.SIGNATURE)
    }
}
