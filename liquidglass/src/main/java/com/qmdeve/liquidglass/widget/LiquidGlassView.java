/*
 * MIT License
 *
 * Copyright (c) 2025-2026 Donny Yale
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * ===========================================
 * Project: AndroidLiquidGlassView
 * Created Date: 2025-11-01
 * Author: Donny Yale
 * GitHub: https://github.com/QmDeve/AndroidLiquidGlassView
 * WebSite: https://liquidglass.qmdeve.com
 * ===========================================
 */

package com.qmdeve.liquidglass.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.qmdeve.liquidglass.LiquidGlass;
import com.qmdeve.liquidglass.Config;
import com.qmdeve.liquidglass.util.LiquidTracker;
import com.qmdeve.liquidglass.util.Utils;

public class LiquidGlassView extends ViewGroup {

    private LiquidGlass glass;
    private ViewGroup customSource;
    private boolean samplingEnabled = true;
    private boolean ensureGlassQueued;
    private final Runnable ensureGlassTask = () -> {
        ensureGlassQueued = false;
        if (isAttachedToWindow() && getWidth() > 0 && getHeight() > 0) ensureGlass();
    };
    private final Context context;
    private float cornerRadius = Utils.dp2px(getResources(), 40), refractionHeight = Utils.dp2px(getResources(), 20), refractionOffset = -Utils.dp2px(getResources(), 70), tintAlpha = 0.0f, tintColorRed = 1.0f, tintColorGreen = 1.0f, tintColorBlue = 1.0f, blurRadius = 0.01f, dispersion = 0.5f, surfaceAlpha = 1.0f, downX, downY, startTx, startTy;
    private boolean draggableEnabled = false;
    private boolean elasticEnabled = false;
    private boolean touchEffectEnabled = false;
    /** When false, child views are allowed to draw outside the surface shape. */
    private boolean clipChildrenToShape = true;
    private Config config;
    private int sampleBackgroundColor;
    private LiquidTracker liquidTracker;

    // Glow effect variables
    private Paint glowPaint;
    private float glowX, glowY;
    private boolean isTouching = false;

    private final Path clipPath = new Path();
    private @Nullable Path surfaceContour;
    private int contourSampleMargin;
    private final RectF clipRect = new RectF();
    private int clipWidth = -1, clipHeight = -1;
    private float clipRadius = Float.NaN;

    private void updateClipPath() {
        if (clipWidth == getWidth() && clipHeight == getHeight() && clipRadius == cornerRadius) return;
        clipWidth = getWidth(); clipHeight = getHeight(); clipRadius = cornerRadius;
        clipRect.set(0, 0, clipWidth, clipHeight);
        clipPath.rewind();
        clipPath.addRoundRect(clipRect, cornerRadius, cornerRadius, Path.Direction.CW);
    }

    public LiquidGlassView(Context context) {
        super(context);
        this.context = context;
        init();
    }

    public LiquidGlassView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        this.context = context;
        init();
    }

    public LiquidGlassView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.context = context;
        init();
    }

    private void init() {
        setClipToPadding(false);
        setClipChildren(false);
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
            }
        });
        liquidTracker = new LiquidTracker(this);

        glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        glowPaint.setStyle(Paint.Style.FILL);
    }

    @Override
    public void draw(Canvas canvas) {
        if (surfaceContour != null) {
            int save = canvas.save();
            canvas.clipPath(surfaceContour);
            super.draw(canvas);
            canvas.restoreToCount(save);
            return;
        }
        if (!clipChildrenToShape) {
            super.draw(canvas);
            return;
        }
        updateClipPath();
        int save = canvas.save();
        canvas.clipPath(clipPath);
        super.draw(canvas);
        canvas.restoreToCount(save);
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {

        updateClipPath();

        int save = canvas.save();
        // Children may deliberately overflow the surface (the selection capsule
        // of a tab bar is taller than the bar itself), in which case only the
        // shader output stays clipped to the shape.
        if (surfaceContour != null) {
            canvas.clipPath(surfaceContour);
        } else if (clipChildrenToShape) {
            canvas.clipPath(clipPath);
        }

        super.dispatchDraw(canvas);

        canvas.restoreToCount(save);

        if (touchEffectEnabled && isTouching) {
            canvas.save();
            canvas.clipPath(clipPath);

            float radius = Math.max(getWidth(), getHeight()) * 0.8f;
            int[] colors = {Color.argb(60,255,255,255), Color.TRANSPARENT};
            float[] stops = {0f,1f};

            RadialGradient gradient =
                    new RadialGradient(glowX, glowY, radius, colors, stops, Shader.TileMode.CLAMP);

            glowPaint.setShader(gradient);
            canvas.drawRect(clipRect, glowPaint);

            canvas.restore();
        }
    }

    /** The caller owns the path and updates it on the UI thread. */
    public void setSurfaceContour(@Nullable Path contour, int sampleMargin) {
        boolean enabled = contour != null;
        boolean changed = enabled != (surfaceContour != null) || contourSampleMargin != sampleMargin;
        surfaceContour = contour;
        contourSampleMargin = sampleMargin;
        if (changed && glass != null) {
            config.CUSTOM_CONTOUR = enabled;
            config.CONTOUR_SAMPLE_MARGIN = sampleMargin;
            glass.updateParameters();
        }
        invalidate();
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        // Layout all child views
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                // Layout children to fill the entire view
                child.layout(
                        getPaddingLeft(),
                        getPaddingTop(),
                        getPaddingLeft() + child.getMeasuredWidth(),
                        getPaddingTop() + child.getMeasuredHeight()
                );
            }
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int contentWidth = 0, contentHeight = 0, state = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            // The sampling layer fills the final surface; it must not make a
            // WRAP_CONTENT dialog as tall as the whole available window.
            if (child == glass || child.getVisibility() == GONE) continue;
            measureChild(child, widthMeasureSpec, heightMeasureSpec);
            contentWidth = Math.max(contentWidth, child.getMeasuredWidth());
            contentHeight = Math.max(contentHeight, child.getMeasuredHeight());
            state = combineMeasuredStates(state, child.getMeasuredState());
        }
        setMeasuredDimension(
                resolveSizeAndState(Math.max(getSuggestedMinimumWidth(), contentWidth + getPaddingLeft() + getPaddingRight()), widthMeasureSpec, state),
                resolveSizeAndState(Math.max(getSuggestedMinimumHeight(), contentHeight + getPaddingTop() + getPaddingBottom()), heightMeasureSpec, state << MEASURED_HEIGHT_STATE_SHIFT));
        // Build the sampling child during initial measurement. Posting it from
        // onSizeChanged inserts a shader and requests layout after entry began.
        if (glass == null && getMeasuredWidth() > 0 && getMeasuredHeight() > 0) ensureGlass();
        if (glass != null) glass.measure(
                MeasureSpec.makeMeasureSpec(Math.max(0, getMeasuredWidth() - getPaddingLeft() - getPaddingRight()), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0, getMeasuredHeight() - getPaddingTop() - getPaddingBottom()), MeasureSpec.EXACTLY));
    }

    /**
     * Diagnostics: how many glass surfaces are actually rendering the shader
     * right now. Zero means the effect was skipped or degraded on this device.
     */
    public static int activeGlassSurfaces() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return 0;
        return com.qmdeve.liquidglass.impl.LiquidGlassimpl.activeCount();
    }

    /**
     * Bind sampling source
     *
     * @param source ViewGroup
     */
    /** A covered dialog keeps its last sample without continuing background capture. */
    public void setSamplingEnabled(boolean enabled) {
        samplingEnabled = enabled;
        if (glass != null) glass.setSamplingEnabled(enabled);
    }

    public void bind(ViewGroup source) {
        this.customSource = source;
        if (glass != null && source != null) {
            glass.init(source);
        }
    }

    /**
     * Set the corner radius px
     *
     * @param px float
     */
    public void setCornerRadius(float px) {
        float maxPx = getHeight() > 0 ? getHeight() / 2f : Utils.dp2px(getResources(), 99);
        this.cornerRadius = Math.max(0, Math.min(px, maxPx));
        invalidate();
        invalidateOutline();
        updateConfig();
    }

    /**
     * Set the refraction height px
     *
     * @param px float
     */
    public void setRefractionHeight(float px) {
        float minPx = Utils.dp2px(getResources(), 1);
        float maxPx = Utils.dp2px(getResources(), 50);
        this.refractionHeight = Math.max(minPx, Math.min(maxPx, px));
        updateConfig();
    }

    /**
     * Set the refraction offset px
     * Positive value will be converted to negative
     *
     * @param px float
     */
    public void setRefractionOffset(float px) {
        // Large dock capsules benefit from a wide sample offset, but small
        // control beads need a short offset or the refracted image is visibly
        // displaced outside the thumb. Callers still choose their own offset.
        float minPx = Utils.dp2px(getResources(), 1);
        float maxPx = Utils.dp2px(getResources(), 120);
        px = Math.max(minPx, Math.min(maxPx, px));
        this.refractionOffset = -px;
        updateConfig();
    }

    /**
     * Set the tint color (R)
     *
     * @param red float (0f-1f)
     */
    public void setTintColorRed(float red) {
        this.tintColorRed = red;
        updateConfig();
    }

    /**
     * Set the tint color (G)
     *
     * @param green float (0f-1f)
     */
    public void setTintColorGreen(float green) {
        this.tintColorGreen = green;
        updateConfig();
    }

    /**
     * Set the tint color (B)
     *
     * @param blue float (0f-1f)
     */
    public void setTintColorBlue(float blue) {
        this.tintColorBlue = blue;
        updateConfig();
    }

    /**
     * Set the tint Alpha
     *
     * @param alpha float (0f-1f)
     */
    public void setTintAlpha(float alpha) {
        this.tintAlpha = alpha;
        updateConfig();
    }

    /** Final alpha applied after the sampled lens is rendered. */
    /** Keep source gaps from turning into dark pixels under refraction. */
    public void setSampleBackgroundColor(int color) {
        sampleBackgroundColor = color;
        updateConfig();
    }

    public void setSurfaceAlpha(float alpha) {
        this.surfaceAlpha = Math.max(0f, Math.min(1f, alpha));
        updateConfig();
    }

    /**
     * Set dispersion
     *
     * @param dispersion float (0f-1f)
     */
    public void setDispersion(float dispersion) {
        this.dispersion = Math.max(0f, Math.min(1f, dispersion));
        updateConfig();
    }

    /**
     * Set the blur radius
     *
     * @param radius blur radius from 0 (no blur) to 50
     */
    public void setBlurRadius(float radius) {
        this.blurRadius = Math.max(0f, Math.min(50f, radius));
        updateConfig();
    }

    /**
     * Set whether the View is draggable or not
     *
     * @param enabled boolean
     */
    public void setDraggableEnabled(boolean enabled) {
        this.draggableEnabled = enabled;
        if (!enabled) {
            liquidTracker.recycle();
        }
    }

    /**
     * Set whether elastic effect is needed or not
     * @param enabled boolean
     */
    public void setElasticEnabled(boolean enabled) {
        this.elasticEnabled = enabled;
        if (!enabled) {
            liquidTracker.recycle();
        }
    }

    /**
     * Set whether the touch effect (iOS style press animation) is enabled
     * @param enabled boolean
     */
    public void setTouchEffectEnabled(boolean enabled) {
        this.touchEffectEnabled = enabled;
    }

    /**
     * Whether children are clipped to the surface shape. Turn it off when a
     * child is meant to be larger than the surface itself.
     *
     * @param clip boolean
     */
    public void setClipChildrenToShape(boolean clip) {
        this.clipChildrenToShape = clip;
        invalidate();
    }

    private void updateConfig() {
        if (glass == null) {
            rebuild();
            return;
        }

        int w = getWidth();
        int h = getHeight();
        if (w <= 0) w = Utils.getDeviceWidthPx(context);
        if (h <= 0) h = getResources().getDisplayMetrics().heightPixels;

        config.SAMPLE_BACKGROUND_COLOR = sampleBackgroundColor;
        config.CORNER_RADIUS_PX = cornerRadius;
        config.REFRACTION_HEIGHT = refractionHeight;
        config.REFRACTION_OFFSET = refractionOffset;
        config.BLUR_RADIUS = blurRadius;
        config.WIDTH = w;
        config.HEIGHT = h;
        config.DISPERSION = dispersion;
        config.TINT_ALPHA = tintAlpha;
        config.SURFACE_ALPHA = surfaceAlpha;
        config.TINT_COLOR_BLUE = tintColorBlue;
        config.TINT_COLOR_GREEN = tintColorGreen;
        config.TINT_COLOR_RED = tintColorRed;

        // This only invalidates; the renderer samples the final configuration
        // in pre-draw, without posting a sampling task for every setter.
        glass.updateParameters();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        scheduleGlass();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(ensureGlassTask);
        ensureGlassQueued = false;
        removeGlass();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw || h != oldh) {
            if (w > 0 && h > 0) {
                float maxPx = h / 2f;
                if (cornerRadius > maxPx) {
                    cornerRadius = maxPx;
                }
                invalidateOutline();
                // Preserve the shader and RenderNode across content/IME resizing.
                // The child receives its own final size during the same layout.
                updateConfig();
            }
        }
    }

    private void rebuild() { scheduleGlass(); }

    private void scheduleGlass() {
        if (glass == null && !ensureGlassQueued && isAttachedToWindow() && getWidth() > 0 && getHeight() > 0) {
            ensureGlassQueued = true;
            post(ensureGlassTask);
        }
    }

    private void ensureGlass() {
        if (glass != null) return;

        int w = getMeasuredWidth();
        int h = getMeasuredHeight();
        if (w <= 0) w = Utils.getDeviceWidthPx(context);
        if (h <= 0) h = getResources().getDisplayMetrics().heightPixels;

        config = new Config();
        config.CUSTOM_CONTOUR = surfaceContour != null;
        config.CONTOUR_SAMPLE_MARGIN = contourSampleMargin;
        config.SAMPLE_BACKGROUND_COLOR = sampleBackgroundColor;
        config.configure(new Config.Overrides()
                .noFilter()
                .contrast(0f)
                .whitePoint(0f)
                .chromaMultiplier(1f)
                .blurRadius(blurRadius)
                .cornerRadius(cornerRadius)
                .refractionHeight(refractionHeight)
                .refractionOffset(refractionOffset)
                .tintAlpha(tintAlpha)
                .tintColorRed(tintColorRed)
                .tintColorGreen(tintColorGreen)
                .tintColorBlue(tintColorBlue)
                .dispersion(dispersion)
                .size(w, h)
        );
        config.SURFACE_ALPHA = surfaceAlpha;

        glass = new LiquidGlass(getContext(), config);
        glass.setSamplingEnabled(samplingEnabled);

        LayoutParams lp = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT
        );
        addView(glass, 0, lp);

        ViewGroup source = customSource;
        if (source == null && getParent() instanceof ViewGroup) {
            return;
        }
        glass.init(source);
    }

    private void removeGlass() {
        if (glass != null) {
            removeView(glass);
            glass = null;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(android.view.MotionEvent e) {
        if (!draggableEnabled && !touchEffectEnabled) return super.onTouchEvent(e);
        if (elasticEnabled) liquidTracker.applyMovement(e);

        switch (e.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                if (touchEffectEnabled) {
                    isTouching = true;
                    liquidTracker.animateScale(1.02f);

                    glowX = e.getX();
                    glowY = e.getY();
                    invalidate();
                }

                if (draggableEnabled) {
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startTx = getTranslationX();
                    startTy = getTranslationY();
                    return true;
                }
                break;
            case android.view.MotionEvent.ACTION_MOVE: {
                if (touchEffectEnabled) {
                    glowX = e.getX();
                    glowY = e.getY();
                    invalidate();
                }

                if (draggableEnabled) {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    float tx = startTx + dx;
                    float ty = startTy + dy;

                    ViewGroup parent = (ViewGroup) getParent();
                    if (parent != null) {
                        int pw = parent.getWidth(), ph = parent.getHeight();
                        int w = getWidth(), h = getHeight();
                        if (pw > 0 && ph > 0 && w > 0 && h > 0) {
                            float minX = -getLeft();
                            float maxX = pw - getLeft() - w;
                            float minY = -getTop();
                            float maxY = ph - getTop() - h;
                            if (tx < minX) tx = minX;
                            if (tx > maxX) tx = maxX;
                            if (ty < minY) ty = minY;
                            if (ty > maxY) ty = maxY;
                        }
                    }
                    setTranslationX(tx);
                    setTranslationY(ty);
                    return true;
                }
                break;
            }
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                if (touchEffectEnabled) {
                    isTouching = false;
                    liquidTracker.animateScale(1f);
                    invalidate();
                }
                if (draggableEnabled) return true;
                break;
        }

        boolean superResult = super.onTouchEvent(e);
        return touchEffectEnabled || superResult;
    }
}
