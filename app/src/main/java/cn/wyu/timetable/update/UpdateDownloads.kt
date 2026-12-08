package cn.wyu.timetable.update

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import cn.wyu.timetable.BuildConfig
import org.json.JSONObject
import java.io.File
import java.time.Instant

/** 下载状态独立于页面；只在主线程改变，完成的安装包可在进程重建后恢复。 */
object UpdateDownloads {
    enum class Stage { IDLE, DOWNLOADING, READY, FAILED, COMPLETE }
    data class State(
        val stage: Stage = Stage.IDLE,
        val update: ReleaseUpdates.Update? = null,
        val progress: Int = 0,
        val file: File? = null,
        val autoInstall: Boolean = false,
        val permissionRequested: Boolean = false,
        val failure: ReleaseUpdates.DownloadFailure? = null
    )

    var state = State()
        private set
    private val handler = Handler(Looper.getMainLooper())
    private val observers = mutableSetOf<(State) -> Unit>()
    private var restored = false
    private var restoring = false
    private var pendingStart: ReleaseUpdates.Update? = null
    @Volatile private var generation = 0L

    fun observe(context: Context, observer: (State) -> Unit) {
        restore(context)
        observers += observer
        observer(state)
    }

    fun removeObserver(observer: (State) -> Unit) { observers -= observer }

    fun start(context: Context, update: ReleaseUpdates.Update) {
        restore(context)
        if (restoring) {
            if (pendingStart == null) pendingStart = update
            return
        }
        // 快速重复点击或重新检查更新，复用当前任务与已下载的安装包。
        if (state.stage == Stage.DOWNLOADING || state.stage == Stage.READY) return
        val task = ++generation
        publish(State(Stage.DOWNLOADING, update))
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, UpdateDownloadService::class.java)
                .putExtra("update", encode(update).toString()).putExtra("task", task))
        }.onFailure { failed(update, ReleaseUpdates.DownloadFailure.START) }
    }

    internal fun progress(update: ReleaseUpdates.Update, percent: Int) {
        if (state.stage != Stage.DOWNLOADING || state.update != update) return
        val next = percent.coerceIn(state.progress, 99)
        if (next != state.progress) publish(state.copy(progress = next))
    }

    internal fun ready(context: Context, update: ReleaseUpdates.Update, file: File) {
        if (state.stage != Stage.DOWNLOADING || state.update != update) return
        prefs(context).edit().putString("ready", encode(update).put("file", file.name).toString()).apply()
        publish(State(Stage.READY, update, 100, file, autoInstall = true))
    }

    internal fun complete(context: Context, update: ReleaseUpdates.Update) {
        if (state.stage != Stage.DOWNLOADING || state.update != update) return
        val completed = State(Stage.COMPLETE, update, 100)
        publish(completed)
        handler.postDelayed({ if (state === completed) dismiss(context) }, 2_000L)
    }

    internal fun failed(update: ReleaseUpdates.Update, reason: ReleaseUpdates.DownloadFailure) {
        if (state.stage != Stage.DOWNLOADING || state.update != update) return
        publish(State(Stage.FAILED, update, failure = reason))
    }

    internal fun requestInstallation() {
        // 进程重建时，恢复出的 READY 会自行请求安装。
        if (state.stage == Stage.READY && !state.autoInstall && !state.permissionRequested) {
            publish(state.copy(autoInstall = true))
        }
    }

    fun permissionRequested() {
        publish(state.copy(autoInstall = false, permissionRequested = true))
    }

    fun installationStarted() {
        publish(state.copy(autoInstall = false, permissionRequested = false))
    }

    fun deferInstallation() {
        publish(state.copy(autoInstall = false, permissionRequested = false))
    }

    fun dismiss(context: Context) {
        if (state.stage == Stage.DOWNLOADING) return
        if (restoring) {
            generation++
            restoring = false
            restored = true
            pendingStart = null
        }
        prefs(context).edit().remove("ready").apply()
        context.getSystemService(NotificationManager::class.java).cancel(UpdateDownloadService.NOTIFICATION_ID)
        publish(State())
    }

    fun cancel(context: Context) {
        if (state.stage != Stage.DOWNLOADING) return
        generation++
        publish(State())
        context.stopService(Intent(context, UpdateDownloadService::class.java))
    }

    internal fun isCurrentTask(task: Long) = generation == task

    private fun publish(next: State) {
        check(Looper.myLooper() == Looper.getMainLooper())
        state = next
        observers.toList().forEach { it(next) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("update_download", Context.MODE_PRIVATE)

    private fun restore(context: Context) {
        if (restored || restoring) return
        if (BuildConfig.DEBUG) { restored = true; return }
        restoring = true
        val task = generation
        val app = context.applicationContext
        Thread({
            val saved = runCatching { prefs(app).getString("ready", null) }.getOrNull()
            val recovered = saved?.let { recover(app, it) }
            handler.post {
                if (generation != task) return@post
                val requested = pendingStart
                pendingStart = null
                restoring = false
                restored = true
                if (recovered != null) publish(recovered)
                else {
                    if (saved != null) dismiss(app)
                    if (requested != null) start(app, requested)
                }
            }
        }, "restore-apk").start()
    }

    private fun recover(context: Context, saved: String): State? = runCatching {
        val json = JSONObject(saved)
        val update = decode(json)
        val directory = File(context.cacheDir, "updates").canonicalFile
        val file = File(directory, json.getString("file")).canonicalFile
        require(file.parentFile == directory && file.isFile)
        ReleaseUpdates.verifyApk(context, file, update.version)
        State(Stage.READY, update, 100, file, autoInstall = true)
    }.getOrNull()

    internal fun encode(update: ReleaseUpdates.Update): JSONObject = JSONObject()
        .put("version", update.version).put("notes", update.notes).put("assetId", update.assetId)
        .put("size", update.size).put("digest", update.digest)
        .put("source", update.source.name).put("tag", update.tag).put("releaseId", update.releaseId)
        .put("publishedAt", update.publishedAt?.toString().orEmpty())

    internal fun decode(json: JSONObject): ReleaseUpdates.Update {
        val version = json.getString("version")
        val source = json.optString("source").ifEmpty { ReleaseUpdates.Source.GITHUB.name }
        return ReleaseUpdates.Update(
            version, json.getString("notes"), json.getLong("assetId"),
            json.getLong("size"), json.getString("digest"),
            json.optString("publishedAt").takeIf { it.isNotBlank() }?.let(Instant::parse),
            ReleaseUpdates.Source.valueOf(source), json.optString("tag").ifEmpty { "v$version" }, json.optLong("releaseId")
        )
    }
}
