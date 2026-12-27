# JNI entry points (llama.cpp bridge) are looked up by name from native code.
-keep class com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine { native <methods>; }
-keepclasseswithmembernames class * { native <methods>; }
# OpenCV Java bindings call into libopencv_java5.so by name.
-keep class org.opencv.** { *; }
-dontwarn org.opencv.**
# ONNX Runtime Java API is bound to JNI.
-keep class ai.onnxruntime.** { *; }
# kotlinx.serialization (generated serializers are found reflectively).
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class **$$serializer { *; }
-keep,includedescriptorclasses class com.sebinis2011.chaldeatranslator.**$$serializer { *; }
-keepclassmembers class com.sebinis2011.chaldeatranslator.** { *** Companion; }
