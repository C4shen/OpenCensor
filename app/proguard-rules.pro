# Keep the entire ONNX Runtime Java/JNI boundary: libonnxruntime4j_jni.so looks up
# classes (OrtException, TensorInfo, ValueInfo, MapInfo, SequenceInfo, OnnxJavaType,
# OrtSession, OrtEnvironment, etc.) and methods by un-obfuscated name via FindClass/GetMethodID.
-keepattributes Exceptions,InnerClasses,Signature,RuntimeVisibleAnnotations
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Media3 ships its own consumer-rules.pro in its AARs; avoid overly broad rules
-dontwarn androidx.media3.**

# Keep OpenGL Effects & Shader renderers
-keep class com.opencensor.app.domain.render.** { *; }

# Keep model data classes and kotlinx.serialization generated serializers
-keep class com.opencensor.app.data.model.** { *; }
-keepclassmembers class com.opencensor.app.data.model.** {
    *** Companion;
}
