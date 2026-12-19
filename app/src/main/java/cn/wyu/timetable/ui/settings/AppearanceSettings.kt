package cn.wyu.timetable.ui.settings

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.text.LineBreaker
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.ui.AppFontScale
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassSeekBar
import cn.wyu.timetable.ui.GlassSwitch
import cn.wyu.timetable.ui.setAppTextSize
import cn.wyu.timetable.ui.academic.DataValueText

/** 个性化分区：字号预览、主题选择和动画时长，独立管理控件与预览动画。 */
internal class AppearanceSettings(context: Context, private val prefs: PrefsRepository,
    private val onThemeChanged: (String) -> Unit, private val onFontSizeChanged: () -> Unit,
    private val onDailyQueryChanged: () -> Unit) : LinearLayout(context) {
    private val themeButtons = linkedMapOf<String, Button>()
    val fontSizeLabel = DataValueText(context).apply { setAppTextSize(13f) }
    val fontSizePreview = TextView(context).apply {
        text = "生活就像海洋，只有意志坚强的人，才能到达彼岸"
        setAppTextSize(16f)
        breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
    }
    private var fontPreviewAnimator: ValueAnimator? = null
    private val appearanceDivider = View(context).apply {
        setBackgroundColor(ContextCompat.getColor(context, R.color.grid_line))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val fontSizeSlider = GlassSeekBar(context).apply {
        max = (PrefsRepository.MAX_FONT_PERCENT - PrefsRepository.MIN_FONT_PERCENT) / PrefsRepository.FONT_PERCENT_STEP
        contentDescription = "应用字号"
        progress = (prefs.appFontPercent - PrefsRepository.MIN_FONT_PERCENT) / PrefsRepository.FONT_PERCENT_STEP
    }
    val animationSpeedLabel = DataValueText(context).apply { setAppTextSize(13f) }
    private val animationSpeedSlider = GlassSeekBar(context).apply {
        max = (PrefsRepository.MAX_ANIMATION_DURATION_MILLIS - PrefsRepository.MIN_ANIMATION_DURATION_MILLIS) /
            PrefsRepository.ANIMATION_DURATION_STEP_MILLIS
        progress = (prefs.animationDurationMillis - PrefsRepository.MIN_ANIMATION_DURATION_MILLIS) /
            PrefsRepository.ANIMATION_DURATION_STEP_MILLIS
        showSteps = true
        minimumHeight = Glass.dp(context, 48)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        orientation = VERTICAL
        clipChildren = false; clipToPadding = false
        addView(fontSizeLabel)
        addView(fontSizeSlider)
        addView(fontSizePreview)
        addView(appearanceDivider, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Glass.dp(context, 1)).apply {
            topMargin = Glass.dp(context, 16)
            bottomMargin = Glass.dp(context, 6)
        })
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            clipChildren = false
            clipToPadding = false
        }
        listOf("浅色" to PrefsRepository.THEME_LIGHT, "深色" to PrefsRepository.THEME_DARK,
            "跟随系统" to PrefsRepository.THEME_SYSTEM).forEachIndexed { index, (label, mode) ->
            row.addView(Button(context).apply {
                text = label
                breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
                themeButtons[mode] = this
                compoundDrawablePadding = Glass.dp(context, 3)
                setOnClickListener {
                    if (prefs.themeMode != mode) {
                        prefs.themeMode = mode
                        updateThemeSelection(mode)
                        onThemeChanged(mode)
                    }
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                if (index > 0) marginStart = Glass.dp(context, 8)
            })
        }
        updateThemeSelection(prefs.themeMode)
        addView(row, LinearLayout.LayoutParams(-1, -2))
        addView(animationSpeedLabel, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = Glass.dp(context, 16)
        })
        addView(animationSpeedSlider)
        addView(GlassSwitch(context, "每日变更检查").apply {
            isChecked = prefs.dailyQueryEnabled
            setOnCheckedChangeListener { _, enabled ->
                prefs.dailyQueryEnabled = enabled
                onDailyQueryChanged()
            }
        }, LayoutParams(-1, -2).apply { topMargin = Glass.dp(context, 8) })
        val themePadding = Glass.dp(context, 6)
        themeButtons.values.forEach { button ->
            button.setPaddingRelative(themePadding, button.paddingTop, themePadding, button.paddingBottom)
        }
        updateAnimationSpeedLabel()
        animationSpeedSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var tracking = false
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateAnimationSpeedLabel()
                if (fromUser && !tracking) prefs.animationDurationMillis = selectedAnimationDuration()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { tracking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                tracking = false
                prefs.animationDurationMillis = selectedAnimationDuration()
            }
        })
        updateFontSizePreview()
        fontSizeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var tracking = false
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateFontSizePreview(animate = fromUser && !tracking)
                // 键盘和无障碍操作无需等候触摸松手。
                if (fromUser && !tracking) applyFontSize()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { tracking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                tracking = false
                applyFontSize()
            }
        })
    }

    private fun selectedAnimationDuration(): Int = PrefsRepository.MIN_ANIMATION_DURATION_MILLIS +
        animationSpeedSlider.progress * PrefsRepository.ANIMATION_DURATION_STEP_MILLIS

    private fun updateThemeSelection(mode: String) {
        val selectedMode = mode.takeIf(themeButtons::containsKey) ?: PrefsRepository.THEME_SYSTEM
        val size = Glass.dp(context, 12)
        themeButtons.forEach { (key, button) ->
            val selected = key == selectedMode
            button.isSelected = selected
            androidx.core.view.ViewCompat.setStateDescription(button, if (selected) "当前主题" else null)
            val indicator = if (selected) requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_theme_selected))
                else android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            indicator.setBounds(0, 0, size, size)
            button.setCompoundDrawablesRelative(indicator, null, null, null)
        }
    }

    private fun updateAnimationSpeedLabel() {
        val description = "动画速度：${selectedAnimationDuration()}ms"
        animationSpeedLabel.show(description, animationSpeedLabel.text.takeIf { animationSpeedLabel.isShown && it.isNotEmpty() }, numbersOnly = true)
        animationSpeedSlider.setValueDescription(description)
    }

    private fun selectedFontPercent() = PrefsRepository.MIN_FONT_PERCENT +
        fontSizeSlider.progress * PrefsRepository.FONT_PERCENT_STEP

    private fun updateFontSizePreview(animate: Boolean = false) {
        val percent = selectedFontPercent()
        fontSizeLabel.show("应用字号：$percent%" + if (percent == 100) "（默认）" else "",
            fontSizeLabel.text.takeIf { fontSizeLabel.isShown && it.isNotEmpty() }, numbersOnly = true)
        val target = AppFontScale.textSizePx(context, 16f, percent)
        fontPreviewAnimator?.cancel()
        fontPreviewAnimator = null
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            fontSizePreview.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, target)
            return
        }
        // 键盘和无障碍逐档调整从当前字号接续；触摸拖动则直接跟手显示。
        fontPreviewAnimator = ValueAnimator.ofFloat(fontSizePreview.textSize, target).apply {
            duration = cn.wyu.timetable.ui.MotionTiming.duration(160)
            interpolator = android.view.animation.DecelerateInterpolator(1.4f)
            addUpdateListener {
                fontSizePreview.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, it.animatedValue as Float)
            }
            start()
        }
    }

    private fun applyFontSize() {
        val percent = selectedFontPercent()
        if (prefs.appFontPercent == percent) return
        prefs.appFontPercent = percent
        onFontSizeChanged()
    }

    fun retheme(accent: Int, divider: Int) {
        themeButtons.values.forEach { it.compoundDrawableTintList = ColorStateList.valueOf(accent) }
        appearanceDivider.setBackgroundColor(divider)
    }

    override fun onDetachedFromWindow() {
        fontPreviewAnimator?.cancel(); fontPreviewAnimator = null
        super.onDetachedFromWindow()
    }
}
