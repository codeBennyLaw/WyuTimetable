package cn.wyu.timetable.ui.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.TextView
import android.widget.Toast
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.update.ReleaseUpdates
import cn.wyu.timetable.ui.setAppTextSize
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TableAwareMovementMethod
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tables.TableTheme
import io.noties.markwon.ext.tasklist.TaskListPlugin
import io.noties.markwon.image.DefaultDownScalingMediaDecoder
import io.noties.markwon.image.ImagesPlugin
import io.noties.markwon.image.destination.ImageDestinationProcessor
import io.noties.markwon.linkify.LinkifyPlugin
import java.net.URI

/** 两处更新说明共用原生富文本，滚动与实时玻璃继续使用同一套视图。 */
internal object ReleaseMarkdown {
    fun create(context: Context, source: String, emptyText: String = "暂无文字说明"): TextView {
        val accent = context.getColor(R.color.accent)
        val line = context.getColor(R.color.grid_line)
        val markwon = Markwon.builder(context)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TaskListPlugin.create(context))
            .usePlugin(TablePlugin.create(TableTheme.buildWithDefaults(context)
                .tableBorderColor(line).tableCellPadding(Glass.dp(context, 6))
                .tableHeaderRowBackgroundColor(line).build()))
            .usePlugin(LinkifyPlugin.create())
            .usePlugin(ImagesPlugin.create { plugin ->
                val metrics = context.resources.displayMetrics
                plugin.defaultMediaDecoder(DefaultDownScalingMediaDecoder.create(context.resources,
                    metrics.widthPixels, metrics.heightPixels))
            })
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder.linkColor(accent).blockMargin(Glass.dp(context, 18))
                        .blockQuoteColor(accent).codeBackgroundColor(line).codeBlockBackgroundColor(line)
                        .headingTextSizeMultipliers(floatArrayOf(1.5f, 1.3f, 1.15f, 1.1f, 1f, 1f))
                }

                override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                    builder.linkResolver { view, destination ->
                        val link = resolve(destination) ?: return@linkResolver
                        runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                            .onFailure { Toast.makeText(view.context, "暂时无法打开链接", Toast.LENGTH_SHORT).show() }
                    }
                    builder.imageDestinationProcessor(object : ImageDestinationProcessor() {
                        override fun process(destination: String): String {
                            if (destination.startsWith("data:image/")) return destination
                            return resolve(destination)?.takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty()
                        }
                    })
                }
            }).build()
        return TextView(context).apply {
            setAppTextSize(14f)
            setTextColor(context.getColor(R.color.on_surface))
            setLinkTextColor(accent)
            setLineSpacing(Glass.dp(context, 3).toFloat(), 1f)
            movementMethod = TableAwareMovementMethod.create()
            contentDescription = null
            markwon.setMarkdown(this, source.trim().ifBlank { emptyText })
        }
    }

    private fun resolve(destination: String): String? = runCatching {
        val uri = URI(ReleaseUpdates.REPOSITORY + "/").resolve(destination)
        uri.toString().takeIf { uri.scheme?.lowercase() in setOf("https", "http", "mailto") }
    }.getOrNull()
}
