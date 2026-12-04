package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.Drawable
import android.view.View
import cn.wyu.timetable.ui.dialog.DialogBackdrop

/** 同时保留像素检查；这里读取归属状态，验证提前打开、交接和清理的时序。 */
internal object DialogBackdropProbe {
    private fun field(value: Any, name: String): Any? = value.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(value)

    private fun host(activity: Activity, dialog: Dialog): Any? {
        val parent = field(dialog, "parent")
        val target = parent?.let { field(it, "scene") } as? View ?: activity.window.decorView
        @Suppress("UNCHECKED_CAST")
        val hosts = DialogBackdrop::class.java.getDeclaredField("hosts").apply { isAccessible = true }
            .get(null) as Map<View, Any>
        return hosts[target]
    }

    fun alpha(activity: Activity, dialog: Dialog): Float = host(activity, dialog)?.let {
        (field(it, "scrim") as Drawable).alpha / 255f
    } ?: 0f

    fun radius(activity: Activity, dialog: Dialog): Int = host(activity, dialog)?.let {
        field(it, "lastRadius") as Int
    } ?: 0

    fun lease(activity: Activity, dialog: Dialog): DialogBackdrop {
        @Suppress("UNCHECKED_CAST")
        val levels = field(requireNotNull(host(activity, dialog)), "levels") as Map<DialogBackdrop, Float>
        return levels.keys.single()
    }
}
