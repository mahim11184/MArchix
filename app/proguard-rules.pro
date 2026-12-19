# Project-specific R8 rules.
# APK toolkit cryptography and signing APIs use provider registration/reflection.
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-keep class com.android.apksig.** { *; }
