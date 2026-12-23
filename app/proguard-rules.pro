# Preserve the drawing engine's hot paths and the Java model API used by
# standalone Android checks. Shrink and optimize the UI and dependencies.
-keep class org.libresketch.Drawing* { *; }
-keep class org.libresketch.HardwareLayers* { *; }
-keep class org.libresketch.Layer { *; }
-keep class org.libresketch.Brush { *; }
-keep class org.libresketch.Point { *; }
-keep class org.libresketch.Stroke { *; }

-keep,allowoptimization class org.libresketch.LayerTransform { public *; }
-keep,allowoptimization class org.libresketch.ImagePlacement { public *; }
-keep,allowoptimization class org.libresketch.Crop { public *; }
-keep,allowoptimization class org.libresketch.ProjectStore { public *; }
-keep,allowoptimization class org.libresketch.TextLabel { public *; }

# Names also appear in saved drawings, preferences and tool labels.
-keep,allowoptimization enum org.libresketch.* { *; }
