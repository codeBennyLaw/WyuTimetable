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

package com.qmdeve.liquidglass.impl;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

import androidx.annotation.RequiresApi;

import com.qmdeve.liquidglass.Config;
import com.qmdeve.liquidglass.R;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

@RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
public final class LiquidGlassimpl implements Impl {

    private final View host, target;
    private final RenderNode node;
    private RenderEffect cachedBlurEffect;
    private boolean lastCustomContour;
    private final Matrix hostToScreen = new Matrix();
    private final Matrix sourceToScreen = new Matrix();
    private final Matrix screenToHost = new Matrix();
    private final Matrix sourceToHost = new Matrix();
    private final float[] sampleMatrix = new float[9], recordedMatrix = new float[9];
    private long recordedRevision = -1L;
    private int recordedWidth, recordedHeight, recordedMargin, recordedBackground;
    private final RuntimeShader liquidShader;
    private static volatile String shaderSource;
    private boolean disposed;
    private float lastCornerRadius, lastEccentricFactor, lastRefractionHeight, lastRefractionAmount,
            lastContrast, lastWhitePoint, lastChromaMultiplier, lastSigma,
            lastChromaticAberration, lastDepthEffect, lastBlurLevel,
            lastTintRed, lastTintGreen, lastTintBlue, lastTintAlpha, lastSurfaceAlpha;

    private boolean needsUpdate = true;
    private long lastBlurUpdateTime = 0;
    /** Sample margin around the surface, in px (see {@link #margin()}). */
    private int margin = 0;
    private final Config config;

    /** Number of surfaces currently rendering the effect (diagnostics). */
    private static final java.util.concurrent.atomic.AtomicInteger ACTIVE =
            new java.util.concurrent.atomic.AtomicInteger();

    public static int activeCount() {
        return ACTIVE.get();
    }

    public LiquidGlassimpl(View host, View target, Config config) {
        this.host = host;
        this.target = target;
        this.config = config;
        this.node = new RenderNode("AndroidLiquidGlassView");
        this.liquidShader = loadAgsl(target.getResources(), R.raw.liquidglass_effect);
        this.margin = margin();
        ACTIVE.incrementAndGet();

        lastCornerRadius = Float.NaN;
        lastEccentricFactor = Float.NaN;
        lastRefractionHeight = Float.NaN;
        lastRefractionAmount = Float.NaN;
        lastContrast = Float.NaN;
        lastWhitePoint = Float.NaN;
        lastChromaMultiplier = Float.NaN;
        lastSigma = Float.NaN;
        lastBlurLevel = Float.NaN;
        lastChromaticAberration = Float.NaN;
        lastDepthEffect = Float.NaN;
        lastTintRed = Float.NaN;
        lastTintGreen = Float.NaN;
        lastTintBlue = Float.NaN;
        lastTintAlpha = Float.NaN;
        lastSurfaceAlpha = Float.NaN;

    }

    /**
     * The shader refracts by sampling up to {@code refractionAmount} (plus the
     * chromatic spread) outside the surface. A render node is clipped to its
     * own position, so the node is grown by that much on every side and the
     * shader is told about it through the {@code offset} uniform — otherwise
     * the rim would sample empty pixels and the edge would look like a hole.
     */
    private int margin() {
        return Math.max(config.CONTOUR_SAMPLE_MARGIN, (int) Math.ceil(Math.abs(config.REFRACTION_OFFSET) * 1.9f));
    }

    private void applyNodePosition() {
        int w = host.getWidth(), h = host.getHeight();
        if (w == 0 || h == 0) return;
        node.setPosition(-margin, -margin, w + margin, h + margin);
    }

    @Override
    public void onSizeChanged(int w, int h) {
        applyNodePosition();
        // Capture only after layout and entrance transforms have settled for this frame.
        needsUpdate = true;
    }

    @Override
    public void onPreDraw() {
        if (disposed) return;
        int wanted = margin();
        if (wanted != margin) {
            margin = wanted;
            applyNodePosition();
            needsUpdate = true;
        }
        record();

        float cornerRadius = config.CORNER_RADIUS_PX;
        float eccentricFactor = config.ECCENTRIC_FACTOR;
        float refractionHeight = config.REFRACTION_HEIGHT;
        float refractionAmount = config.REFRACTION_OFFSET;
        float contrast = config.CONTRAST;
        float whitePoint = config.WHITE_POINT;
        float chromaMultiplier = config.CHROMA_MULTIPLIER;
        float blurLevel = config.BLUR_RADIUS;
        float chromaticAberration = config.DISPERSION;
        float depthEffect = config.DEPTH_EFFECT;
        float tintRed = config.TINT_COLOR_RED;
        float tintGreen = config.TINT_COLOR_GREEN;
        float tintBlue = config.TINT_COLOR_BLUE;
        float tintAlpha = config.TINT_ALPHA;
        float surfaceAlpha = config.SURFACE_ALPHA;

        boolean paramsChanged =
                lastCornerRadius != cornerRadius ||
                        lastEccentricFactor != eccentricFactor ||
                        lastRefractionHeight != refractionHeight ||
                        lastRefractionAmount != refractionAmount ||
                        lastContrast != contrast ||
                        lastWhitePoint != whitePoint ||
                        lastChromaMultiplier != chromaMultiplier ||
                        lastBlurLevel != blurLevel ||
                        lastChromaticAberration != chromaticAberration ||
                        lastDepthEffect != depthEffect ||
                        lastTintRed != tintRed ||
                        lastTintGreen != tintGreen ||
                        lastTintBlue != tintBlue ||
                        lastTintAlpha != tintAlpha ||
                        lastSurfaceAlpha != surfaceAlpha ||
                        lastCustomContour != config.CUSTOM_CONTOUR ||
                        needsUpdate;

        if (paramsChanged) {
            lastCornerRadius = cornerRadius;
            lastEccentricFactor = eccentricFactor;
            lastRefractionHeight = refractionHeight;
            lastRefractionAmount = refractionAmount;
            lastContrast = contrast;
            lastWhitePoint = whitePoint;
            lastChromaMultiplier = chromaMultiplier;
            lastBlurLevel = blurLevel;
            lastChromaticAberration = chromaticAberration;
            lastDepthEffect = depthEffect;
            lastTintRed = tintRed;
            lastTintGreen = tintGreen;
            lastTintBlue = tintBlue;
            lastTintAlpha = tintAlpha;
            lastSurfaceAlpha = surfaceAlpha;
            lastCustomContour = config.CUSTOM_CONTOUR;
            needsUpdate = false;
            applyRenderEffect();
        }
    }

    private void record() {
        if (target == null) return;
        int w = host.getWidth(), h = host.getHeight();
        if (w == 0 || h == 0) return;
        if (target.getWidth() == 0 || target.getHeight() == 0) return;

        // Both transforms include ancestor scaling, pivots, scrolling and the
        // window origin. A screen-position subtraction alone shifts the sampled
        // edge when the glass is stretched, differently at the left and right.
        hostToScreen.reset();
        host.transformMatrixToGlobal(hostToScreen);
        if (!hostToScreen.invert(screenToHost)) return;
        sourceToScreen.reset();
        target.transformMatrixToGlobal(sourceToScreen);
        sourceToHost.setConcat(screenToHost, sourceToScreen);

        long revision = target instanceof com.qmdeve.liquidglass.GlassSource
                ? ((com.qmdeve.liquidglass.GlassSource) target).getGlassSourceRevision() : -1L;
        sourceToHost.getValues(sampleMatrix);
        boolean sameTransform = true;
        for (int i = 0; i < sampleMatrix.length; i++) {
            // Ancestor scale/inverse operations can introduce sub-pixel rounding noise.
            float tolerance = (i == Matrix.MTRANS_X || i == Matrix.MTRANS_Y) ? .001f : .00001f;
            if (Math.abs(sampleMatrix[i] - recordedMatrix[i]) > tolerance) { sameTransform = false; break; }
        }
        if (revision >= 0L && revision == recordedRevision && sameTransform &&
                recordedWidth == w && recordedHeight == h && recordedMargin == margin &&
                recordedBackground == config.SAMPLE_BACKGROUND_COLOR && node.hasDisplayList()) return;

        // The surface plus its sample margin: the node is drawn clipped to the
        // surface itself, the margin only exists so the rim has real pixels to
        // pull in from the surroundings.
        Canvas rec = node.beginRecording(w + margin * 2, h + margin * 2);
        rec.drawColor(config.SAMPLE_BACKGROUND_COLOR);
        rec.translate(margin, margin);
        rec.concat(sourceToHost);
        try {
            if (target instanceof com.qmdeve.liquidglass.GlassSource) {
                ((com.qmdeve.liquidglass.GlassSource) target).drawGlassSource(rec);
            } else {
                target.draw(rec);
            }
        } finally {
            node.endRecording();
        }
        recordedRevision = revision;
        recordedWidth = w; recordedHeight = h; recordedMargin = margin;
        recordedBackground = config.SAMPLE_BACKGROUND_COLOR;
        System.arraycopy(sampleMatrix, 0, recordedMatrix, 0, sampleMatrix.length);
    }

    @Override
    public void draw(Canvas canvas) {
        if (!canvas.isHardwareAccelerated()) return;
        canvas.drawRenderNode(node);
    }

    private void applyRenderEffect() {
        if (target == null) return;
        int width = host.getWidth();
        int height = host.getHeight();
        if (width == 0 || height == 0) return;
        if (target.getWidth() == 0 || target.getHeight() == 0) return;

        float cornerRadiusPx = config.CORNER_RADIUS_PX;
        float refractionHeight = config.REFRACTION_HEIGHT;
        float refractionAmount = config.REFRACTION_OFFSET;
        float contrast = config.CONTRAST;
        float whitePoint = config.WHITE_POINT;
        float chromaMultiplier = config.CHROMA_MULTIPLIER;
        float blurLevel = Math.max(0f, config.BLUR_RADIUS);
        float chromaticAberration = config.DISPERSION;
        float depthEffect = config.DEPTH_EFFECT;
        float tintRed = config.TINT_COLOR_RED;
        float tintGreen = config.TINT_COLOR_GREEN;
        float tintBlue = config.TINT_COLOR_BLUE;
        float tintAlpha = config.TINT_ALPHA;
        float surfaceAlpha = config.SURFACE_ALPHA;
        // `size` is the surface, `offset` cancels the sample margin so the
        // shader's centred coordinates still start at the surface's own middle.
        float[] size = new float[]{width, height};
        float[] offset = new float[]{-margin, -margin};
        float[] cornerRadii = new float[]{
                cornerRadiusPx, cornerRadiusPx, cornerRadiusPx, cornerRadiusPx
        };

        RenderEffect contentEffect = null;
        if (blurLevel > 0.01f) {
            long now = System.currentTimeMillis();
            if (cachedBlurEffect == null || Math.abs(blurLevel - lastSigma) > 0.3f || now - lastBlurUpdateTime > 120) {
                try {
                    contentEffect = RenderEffect.createBlurEffect(blurLevel, blurLevel, Shader.TileMode.CLAMP);
                    cachedBlurEffect = contentEffect;
                    lastSigma = blurLevel;
                    lastBlurUpdateTime = now;
                } catch (Exception e) {
                    contentEffect = cachedBlurEffect;
                }
            } else {
                contentEffect = cachedBlurEffect;
            }
        }

        liquidShader.setFloatUniform("size", size);
        liquidShader.setFloatUniform("offset", offset);
        liquidShader.setFloatUniform("cornerRadii", cornerRadii);
        liquidShader.setFloatUniform("refractionHeight", refractionHeight);
        liquidShader.setFloatUniform("refractionAmount", refractionAmount);
        liquidShader.setFloatUniform("depthEffect", depthEffect);
        liquidShader.setFloatUniform("chromaticAberration", chromaticAberration);
        liquidShader.setFloatUniform("contrast", contrast);
        liquidShader.setFloatUniform("whitePoint", whitePoint);
        liquidShader.setFloatUniform("chromaMultiplier", chromaMultiplier);
        liquidShader.setFloatUniform("tintColor", new float[]{tintRed, tintGreen, tintBlue});
        liquidShader.setFloatUniform("tintAlpha", tintAlpha);
        liquidShader.setFloatUniform("surfaceAlpha", surfaceAlpha);
        liquidShader.setFloatUniform("customContour", config.CUSTOM_CONTOUR ? 1f : 0f);

        RenderEffect shaderEffect = RenderEffect.createRuntimeShaderEffect(liquidShader, "content");
        RenderEffect finalEffect = (contentEffect != null)
                ? RenderEffect.createChainEffect(shaderEffect, contentEffect)
                : shaderEffect;

        node.setRenderEffect(finalEffect);
    }

    @Override
    public void dispose() {
        if (disposed) return;
        disposed = true;
        node.setRenderEffect(null);
        node.discardDisplayList();
        ACTIVE.decrementAndGet();
    }

    private RuntimeShader loadAgsl(Resources resources, int resourceId) {
        // Source text is immutable; each surface still owns independent shader uniforms.
        String shaderCode = shaderSource;
        if (shaderCode == null) synchronized (LiquidGlassimpl.class) {
            shaderCode = shaderSource;
            if (shaderCode == null) shaderSource = shaderCode = loadRaw(resources, resourceId);
        }
        return new RuntimeShader(shaderCode);
    }

    private String loadRaw(Resources resources, int resourceId) {
        try (InputStream inputStream = resources.openRawResource(resourceId);
             BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (IOException e) {
            throw new RuntimeException("Error loading shader: " + resourceId, e);
        }
    }
}
