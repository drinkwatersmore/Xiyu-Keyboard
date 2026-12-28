# ML Kit GenAI (proofreading, rewriting) reaches AICore through reflection and Play services
# internals that R8 would strip; the same rules MyApps-AI ships for these artifacts.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-dontwarn com.google.mlkit.**

# ML Kit digital ink brings WorkManager 2.7 with Room 2.2, whose own rules keep the generated
# database class but not its constructor; R8 full mode then removes it and WorkManager's start-up
# initializer fails before any screen opens ("Failed to create an instance of WorkDatabase").
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# sherpa-onnx (bundled voice typing): its JNI code reads the config classes' fields by name and
# builds result objects through their constructors.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# The writing assistant's offline model (LocalLlm.kt): its JNI code calls LlmSink.onText by name.
-keep class com.yuanzhe.kotomo.ai.LlmNative { native <methods>; }
-keep interface com.yuanzhe.kotomo.ai.LlmSink { boolean onText(byte[]); }
-keep class * implements com.yuanzhe.kotomo.ai.LlmSink { boolean onText(byte[]); }
