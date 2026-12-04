# Markwon detects these optional SVG/GIF decoders with Class.forName before use.
# Bitmap images use Android's decoder; the optional libraries are not bundled.
-dontwarn com.caverock.androidsvg.SVG
-dontwarn com.caverock.androidsvg.SVGParseException
-dontwarn pl.droidsonroids.gif.GifDrawable
