# Keep the sherpa-onnx JNI bridge classes reachable if minification is enabled.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
