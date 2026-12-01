# Namen nicht verschleiern: erleichtert Fehlersuche, Optimierung bleibt aktiv
-dontobfuscate

# Kiwix: der native Code greift per Name auf Klassen, Felder und Methoden zu
-keep class org.kiwix.** { *; }
-keep class com.getkeepsafe.relinker.** { *; }

# Eigene JNI-Brücke zu llama.cpp
-keep class app.rucksack.ai.LlamaNative { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# MapLibre bringt eigene Regeln mit; zur Sicherheit die Klassen behalten, die der native Teil anspricht
-keep class org.maplibre.android.** { *; }
-keep class org.maplibre.geojson.** { *; }

# ONNX Runtime (Arterkennung): JNI greift per Name auf die Klassen zu
-keep class ai.onnxruntime.** { *; }

-dontwarn org.kiwix.**
-dontwarn org.maplibre.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
