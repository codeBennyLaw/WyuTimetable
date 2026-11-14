package com.qmdeve.liquidglass;

import android.graphics.Canvas;

/** A source may supply its last rendered frame without redrawing its live view tree. */
public interface GlassSource {
    void drawGlassSource(Canvas canvas);

    /** Optional local-content revision. Unversioned sources are sampled on every frame. */
    default long getGlassSourceRevision() { return -1L; }
}
