package cn.wyu.timetable.ui

import android.app.Dialog
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.backup.BackupCodec
import cn.wyu.timetable.backup.BackupRepository
import cn.wyu.timetable.backup.BackupSection
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Executors

/** 在 Activity 创建期间注册系统文件选择器；设置页只负责显示入口。 */
class DataTransferController(
    private val activity: ComponentActivity,
    private val onImported: (Set<BackupSection>) -> Unit
) {
    companion object {
        private const val PENDING_FILE = "backup.pendingExport"
        private val io = Executors.newSingleThreadExecutor()
    }
    private val repository get() = BackupRepository(AppCore.db, AppCore.daySwaps)
    private var pendingExport: String? = null
    private var importOrigin: DialogOrigin? = null
    private var exportOrigin: DialogOrigin? = null
    private val createDocument = activity.activityResultRegistry.register("backup.create", activity,
        ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = pendingFile()
        val origin = exportOrigin
        exportOrigin = null
        pendingExport = null
        if (uri == null) file?.delete()
        else if (file == null || !file.isFile) error("导出已中断，请重新选择要导出的数据", origin)
        else io.execute {
            val result = runCatching {
                requireNotNull(activity.contentResolver.openOutputStream(uri, "wt")) { "无法写入所选文件" }.use { output ->
                    file.inputStream().use { it.copyTo(output) }
                }
            }
            file.delete()
            deliver { result.fold({ toast("数据已导出") }, { error("无法保存备份，请重新选择保存位置", origin) }) }
        }
    }
    private val openDocument = activity.activityResultRegistry.register("backup.open", activity, ActivityResultContracts.OpenDocument()) { uri ->
        val origin = importOrigin
        importOrigin = null
        if (uri != null) readBackup(uri, origin)
    }

    fun saveState(state: Bundle) { state.putString(PENDING_FILE, pendingExport) }
    fun restoreState(state: Bundle?) { pendingExport = state?.getString(PENDING_FILE) }

    fun chooseImport() {
        if (AppCore.syncEngine.isRunning) { toast("请等待课表刷新完成后再导入"); return }
        importOrigin = DialogOrigin.current
        runCatching { openDocument.launch(arrayOf("*/*")) }.onFailure { error("无法打开系统文件选择器", importOrigin); importOrigin = null }
    }

    fun showExport() {
        val origin = DialogOrigin.current
        val form = newForm()
        val toggles = BackupSection.entries.associateWith { section ->
            option(form, section, section.description, section != BackupSection.ACCOUNT || AppCore.account.get() != null)
        }
        val passwordBox = newForm().also { form.addView(it) }
        passwordBox.addView(note("备份密码用于导入此文件，与教务密码无关。"))
        val password = passwordField(passwordBox, "备份密码（至少 8 位）")
        val repeat = passwordField(passwordBox, "再次输入备份密码")
        fun passwordVisibility() { passwordBox.visibility = if (toggles.getValue(BackupSection.ACCOUNT).isChecked) View.VISIBLE else View.GONE }
        passwordVisibility()
        toggles.getValue(BackupSection.ACCOUNT).setOnCheckedChangeListener { _, _ -> passwordVisibility() }
        val status = note("").apply { visibility = View.GONE }.also(form::addView)
        var busy = false
        var cancelled = false
        lateinit var dialog: Dialog
        dialog = GlassDialog.show(activity, "导出数据", message = "选择要包含的数据，保存为可导入的备份文件。",
            content = form, origin = origin, positive = "导出", dismissOnPositive = false, dismissOnOutside = false,
            scrollFromStart = true,
            dismissOnBack = false, onNegative = { cancelled = true },
            onPositive = positive@{
                if (busy) return@positive
                val selected = toggles.filterValues { it.isChecked }.keys
                val secret = if (BackupSection.ACCOUNT in selected) password.text.toString() else ""
                val invalid = when {
                    selected.isEmpty() -> "请至少选择一项数据"
                    BackupSection.ACCOUNT in selected && secret.length < 8 -> "备份密码至少需要 8 位"
                    BackupSection.ACCOUNT in selected && secret != repeat.text.toString() -> "两次输入的备份密码不一致"
                    else -> null
                }
                if (invalid != null) { status(status, invalid, true); return@positive }
                busy = true
                enable(form, false); findText(dialog.window!!.decorView, "导出")?.isEnabled = false
                status(status, "正在准备备份…")
                io.execute {
                    val result = runCatching {
                        val snapshot = AppCore.syncEngine.withLocalDataAccess { repository.capture(selected) }
                        val encoded = BackupCodec.encode(snapshot, secret)
                        val directory = File(activity.cacheDir, "backups").apply { check(isDirectory || mkdirs()) }
                        // 文件选择器打开前只暂存最终文件，账号明文不落到临时文件。
                        val file = File(directory, "${UUID.randomUUID()}.wyubak")
                        try { file.writeBytes(encoded); file } catch (failure: Exception) { file.delete(); throw failure }
                    }
                    deliver(onDropped = { result.getOrNull()?.delete() }) {
                        if (cancelled || !dialog.isShowing) { result.getOrNull()?.delete(); return@deliver }
                        result.fold({ file ->
                            password.text.clear(); repeat.text.clear()
                            pendingExport = file.name
                            exportOrigin = origin
                            closeThen(dialog) {
                                val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(Instant.now())
                                runCatching { createDocument.launch("WyuTimetable-$stamp.wyubak") }.onFailure {
                                    file.delete(); pendingExport = null; exportOrigin = null; error("无法打开系统文件选择器", origin)
                                }
                            }
                        }, { failure ->
                            busy = false; enable(form, true); findText(dialog.window!!.decorView, "导出")?.isEnabled = true
                            status(status, failure.message ?: "无法准备备份，请稍后重试", true)
                        })
                    }
                }
            })
    }

    private fun readBackup(uri: Uri, origin: DialogOrigin?) {
        io.execute {
            val result = runCatching {
                val bytes = requireNotNull(activity.contentResolver.openInputStream(uri)) { "无法读取文件" }.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= BackupCodec.MAX_BYTES) { "备份文件超过 32 MB" }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                BackupCodec.envelope(bytes)
            }
            deliver { result.fold({ envelope ->
                if (envelope.getBoolean("encrypted")) unlock(envelope, origin)
                else decodeAndPreview(envelope, origin)
            }, { error("无法读取备份，请确认选择的是完整的五邑课表备份文件", origin) }) }
        }
    }

    private fun unlock(envelope: JSONObject, origin: DialogOrigin?) {
        val form = newForm()
        val password = passwordField(form, "备份密码")
        val status = note("").apply { visibility = View.GONE }.also(form::addView)
        var busy = false
        var cancelled = false
        lateinit var dialog: Dialog
        dialog = GlassDialog.show(activity, "打开备份", message = "请输入导出此备份时设置的备份密码。",
            content = form, origin = origin, positive = "继续", dismissOnPositive = false, dismissOnOutside = false,
            dismissOnBack = false, onNegative = { cancelled = true },
            onPositive = positive@{
                if (busy) return@positive
                val secret = password.text.toString()
                if (secret.isEmpty()) { status(status, "请输入备份密码", true); return@positive }
                busy = true; password.isEnabled = false; findText(dialog.window!!.decorView, "继续")?.isEnabled = false
                status(status, "正在打开备份…")
                io.execute {
                    val result = runCatching { BackupCodec.decode(envelope, secret).also(repository::validate) }
                    deliver {
                        if (cancelled || !dialog.isShowing) return@deliver
                        result.fold({ payload ->
                            password.text.clear()
                            closeThen(dialog) { preview(payload, origin) }
                        }, { failure ->
                            busy = false; password.isEnabled = true; findText(dialog.window!!.decorView, "继续")?.isEnabled = true
                            status(status, failure.message ?: "无法打开此备份", true)
                        })
                    }
                }
            })
    }

    private fun decodeAndPreview(envelope: JSONObject, origin: DialogOrigin?) {
        io.execute {
            val result = runCatching { BackupCodec.decode(envelope).also(repository::validate) }
            deliver { result.fold({ preview(it, origin) }, { error("备份格式不完整或版本不受支持，未导入数据", origin) }) }
        }
    }

    private fun preview(payload: JSONObject, origin: DialogOrigin?) {
        val form = newForm()
        val created = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
            .format(Instant.parse(payload.getString("createdAt")))
        form.addView(note("备份时间：$created"))
        val toggles = repository.available(payload).associateWith { section ->
            option(form, section, repository.describe(payload, section), section != BackupSection.ACCOUNT ||
                payload.getJSONObject("sections").getJSONObject("account").length() > 0)
        }
        val status = note("").apply { visibility = View.GONE }.also(form::addView)
        var busy = false
        lateinit var dialog: Dialog
        dialog = GlassDialog.show(activity, "导入数据", message = "所选类别会替换本地同类内容，未选类别保持不变。",
            content = form, origin = origin, positive = "导入", dismissOnPositive = false, dismissOnOutside = false, dismissOnBack = false,
            scrollFromStart = true,
            onPositive = positive@{
                if (busy) return@positive
                val selected = toggles.filterValues { it.isChecked }.keys
                if (selected.isEmpty()) { status(status, "请至少选择一项数据", true); return@positive }
                if (AppCore.syncEngine.isRunning) { status(status, "请等待课表刷新完成后再导入", true); return@positive }
                busy = true; enable(form, false); findText(dialog.window!!.decorView, "导入")?.isEnabled = false
                findText(dialog.window!!.decorView, "取消")?.isEnabled = false
                status(status, "正在恢复数据…")
                io.execute {
                    val result = runCatching { AppCore.syncEngine.withLocalDataAccess { repository.restore(payload, selected) } }
                    deliver {
                        if (!dialog.isShowing) return@deliver
                        result.fold({ closeThen(dialog) { toast("数据已导入"); onImported(selected) } }, {
                            busy = false; enable(form, true); findText(dialog.window!!.decorView, "导入")?.isEnabled = true
                            findText(dialog.window!!.decorView, "取消")?.isEnabled = true
                            status(status, "导入失败，请检查备份文件是否完整", true)
                        })
                    }
                }
            })
    }

    private fun newForm() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false
    }
    private fun option(form: LinearLayout, section: BackupSection, description: String, checked: Boolean): GlassSwitch {
        val group = newForm()
        val toggle = GlassSwitch(activity, section.label).apply { isChecked = checked; Widgets.styleSwitch(this) }
        group.addView(toggle)
        group.addView(note(description))
        form.addView(group, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = Glass.dp(activity, 12)
        })
        return toggle
    }
    private fun note(value: String) = TextView(activity).apply {
        text = value; textSize = 13f; setTextColor(activity.getColor(R.color.on_surface_muted))
        setPadding(0, Glass.dp(activity, 4), 0, Glass.dp(activity, 4))
    }
    private fun passwordField(form: LinearLayout, hint: String) = EditText(activity).apply {
        this.hint = hint; contentDescription = hint
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setSingleLine(true); importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        Widgets.styleField(this)
    }.also { form.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = Glass.dp(activity, 8)
    }) }
    private fun status(view: TextView, text: String, failed: Boolean = false) {
        view.text = text; view.visibility = View.VISIBLE
        view.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        view.setTextColor(activity.getColor(if (failed) R.color.countdown_next else R.color.on_surface_muted))
        view.post { view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), false) }
    }
    private fun enable(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) for (i in 0 until view.childCount) enable(view.getChildAt(i), enabled)
    }
    private fun findText(view: View, label: String): TextView? {
        if (view is TextView && view.text.toString() == label) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findText(view.getChildAt(i), label)?.let { return it }
        return null
    }
    private fun pendingFile(): File? = pendingExport?.takeIf { it.matches(Regex("[a-f0-9-]+\\.wyubak")) }
        ?.let { File(File(activity.cacheDir, "backups"), it) }
    private fun closeThen(dialog: Dialog, action: () -> Unit) {
        GlassDialog.dismissThen(dialog) { if (alive()) action() }
    }
    private fun deliver(onDropped: () -> Unit = {}, action: () -> Unit) {
        activity.runOnUiThread { if (alive()) action() else onDropped() }
    }
    private fun alive() = !activity.isFinishing && !activity.isDestroyed
    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    private fun error(message: String, origin: DialogOrigin? = DialogOrigin.current) {
        GlassDialog.show(activity, "数据备份", message = message, origin = origin, positive = "知道了", negative = null)
    }
}
