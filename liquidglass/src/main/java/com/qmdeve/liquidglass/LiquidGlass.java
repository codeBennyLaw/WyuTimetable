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

package com.qmdeve.liquidglass;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import com.qmdeve.liquidglass.impl.Impl;
import com.qmdeve.liquidglass.impl.LiquidGlassimpl;

import java.lang.ref.WeakReference;

@SuppressLint("ViewConstructor")
public class LiquidGlass extends FrameLayout {
    private Impl impl;
    private boolean samplingEnabled = true;
    private ViewGroup target;
    private ViewTreeObserver sourceObserver;
    private ViewTreeObserver hostObserver;
    private final Config config;
    private float outlineRadius = Float.NaN;
    private final RectF clipRect = new RectF();
    private final android.graphics.Rect visibleRect = new android.graphics.Rect();
    private final Path clipPath = new Path();
    private int clipWidth = -1, clipHeight = -1;
    private float clipRadius = Float.NaN;

    private static class PreDrawListener implements ViewTreeObserver.OnPreDrawListener {
        private final WeakReference<LiquidGlass> liquidGlassRef;
        private final boolean sourceFrame;

        public PreDrawListener(LiquidGlass liquidGlass, boolean sourceFrame) {
            this.liquidGlassRef = new WeakReference<>(liquidGlass);
            this.sourceFrame = sourceFrame;
        }

        @Override
        public boolean onPreDraw() {
            LiquidGlass liquidGlass = liquidGlassRef.get();
            if (liquidGlass != null && liquidGlass.canSample()) {
                try {
                    if (sourceFrame && liquidGlass.hostObserver != liquidGlass.sourceObserver) {
                        // Across windows, a changed source schedules one host frame.
                        // Sampling happens in the host's pre-draw, after its transforms settle.
                        liquidGlass.invalidate();
                    } else {
                        liquidGlass.impl.onPreDraw();
                    }
                } catch (Throwable error) {
                    // The device cannot run the AGSL effect: degrade silently.
                    liquidGlass.failSoft();
                }
            }
            return true;
        }
    }

    private boolean canSample() {
        if (impl == null || !samplingEnabled || !isShown() || getWindowVisibility() != VISIBLE) return false;
        // isShown() does not account for the animated clip or a scrolling viewport.
        // A page near its origin can otherwise still capture every offscreen glass control.
        View ancestor = this;
        while (true) {
            if (ancestor.getAlpha() == 0f) return false;
            if (!(ancestor.getParent() instanceof View)) break;
            ancestor = (View) ancestor.getParent();
        }
        return getGlobalVisibleRect(visibleRect);
    }

    private static class RoundRectOutlineProvider extends ViewOutlineProvider {
        private final float cornerRadius;

        public RoundRectOutlineProvider(float cornerRadius) {
            this.cornerRadius = cornerRadius;
        }

        @Override
        public void getOutline(View v, Outline o) {
            o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), cornerRadius);
        }
    }

    private final PreDrawListener sourcePreDrawListener = new PreDrawListener(this, true);
    private final PreDrawListener hostPreDrawListener = new PreDrawListener(this, false);

    public LiquidGlass(Context c, Config config) {
        super(c);
        this.config = config;
        init();
    }

    public void init(ViewGroup target) {
        if (this.target == target && impl != null) return;
        if (this.target != null) removePreDrawListener();
        if (impl != null) { impl.dispose(); impl = null; }

        this.target = target;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                impl = new LiquidGlassimpl(this, target, config);
                addPreDrawListener();
                requestLayout();
                invalidate();
            } catch (Throwable error) {
                impl = null;
                removePreDrawListener();
            }
        } else {
            removePreDrawListener();
        }
    }

    /** Drop the effect and fall back to the host view's own background. */
    void failSoft() {
        removePreDrawListener();
        if (impl != null) {
            try {
                impl.dispose();
            } catch (Throwable ignored) {
                // nothing to release
            }
            impl = null;
        }
    }

    private void init() {
        setWillNotDraw(false);
        // The window is hardware accelerated and the effect has its own
        // RenderNode. An extra view layer would rasterize the live surface again.
        updateOutlineProvider();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (impl != null) {
            try {
                if (config.CUSTOM_CONTOUR) {
                    impl.draw(canvas);
                    return;
                }
                if (clipWidth != getWidth() || clipHeight != getHeight() || clipRadius != config.CORNER_RADIUS_PX) {
                    clipWidth = getWidth(); clipHeight = getHeight(); clipRadius = config.CORNER_RADIUS_PX;
                    clipRect.set(0, 0, clipWidth, clipHeight);
                    clipPath.rewind();
                    clipPath.addRoundRect(clipRect, clipRadius, clipRadius, Path.Direction.CW);
                }
                int save = canvas.save();
                canvas.clipPath(clipPath);
                impl.draw(canvas);
                canvas.restoreToCount(save);
            } catch (Throwable error) {
                failSoft();
            }
        }
    }

    public void updateParameters() {
        // Setters can change several uniforms in one animation frame. Sample
        // once in pre-draw after all parameters and page positions are final.
        invalidate();
        updateOutlineProvider();
    }

    private void updateOutlineProvider() {
        float radius = config.CUSTOM_CONTOUR ? 0f : config.CORNER_RADIUS_PX;
        if (outlineRadius == radius) return;
        outlineRadius = radius;
        if (radius > 0) {
            setOutlineProvider(new RoundRectOutlineProvider(radius));
            setClipToOutline(true);
            invalidateOutline();
        } else {
            setOutlineProvider(null);
            setClipToOutline(false);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (impl != null) {
            try {
                impl.onSizeChanged(w, h);
            } catch (Throwable error) {
                failSoft();
            }
        }
        outlineRadius = Float.NaN;
        updateOutlineProvider();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (impl == null && target != null) init(target);
        else addPreDrawListener();
    }

    @Override
    protected void onDetachedFromWindow() {
        removePreDrawListener();
        if (impl != null) { impl.dispose(); impl = null; }
        super.onDetachedFromWindow();
    }

    public void setSamplingEnabled(boolean enabled) {
        if (samplingEnabled == enabled) return;
        samplingEnabled = enabled;
        if (enabled) { addPreDrawListener(); invalidate(); }
        else removePreDrawListener();
    }

    private void addPreDrawListener() {
        if (!samplingEnabled || target == null || !isAttachedToWindow()) return;
        ViewTreeObserver source = target.getViewTreeObserver();
        ViewTreeObserver host = getViewTreeObserver();
        if (sourceObserver == source && hostObserver == host) return;
        removePreDrawListener();
        sourceObserver = source;
        hostObserver = host;
        sourceObserver.addOnPreDrawListener(sourcePreDrawListener);
        // In-window surfaces share a traversal and need only one callback.
        if (hostObserver != sourceObserver) hostObserver.addOnPreDrawListener(hostPreDrawListener);
    }

    private void removePreDrawListener() {
        if (sourceObserver != null && sourceObserver.isAlive())
            sourceObserver.removeOnPreDrawListener(sourcePreDrawListener);
        if (hostObserver != null && hostObserver != sourceObserver && hostObserver.isAlive())
            hostObserver.removeOnPreDrawListener(hostPreDrawListener);
        sourceObserver = null;
        hostObserver = null;
    }
}
