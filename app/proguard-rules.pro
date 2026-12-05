# Правила обфускации и удаления неиспользуемого кода.
# Включено в release (isMinifyEnabled = true, isShrinkResources = true).

# --- Приложение: сохраняем свои классы, чтобы не поломать отражение и Room ---
-keep class info.dspin.app.** { *; }
-keepclassmembers class info.dspin.app.** { *; }

# --- sherpa-onnx: нативный слой вызывает Java-методы через JNI по именам ---
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# --- Room ---
-keep class androidx.room.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# --- OkHttp ---
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# --- Kotlin ---
-keep class kotlin.** { *; }
-dontwarn kotlin.**

# --- Служебное: не засорять лог предупреждениями ---
-dontwarn javax.annotation.**
-dontwarn kotlinx.coroutines.**
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations
