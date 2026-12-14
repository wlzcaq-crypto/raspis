# Tesseract (JNI)
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
# App data models (kotlinx.serialization)
-keep,includedescriptorclasses class ru.raspis.app.data.**$$serializer { *; }
-keepclassmembers class ru.raspis.app.data.** { *** Companion; }
-keepclasseswithmembers class ru.raspis.app.data.** { kotlinx.serialization.KSerializer serializer(...); }
