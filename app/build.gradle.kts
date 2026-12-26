plugins {
 id("com.android.application")
 id("org.jetbrains.kotlin.android")
}
android {
 namespace="dev.mahim.marchix"
 compileSdk=35
 defaultConfig { applicationId="dev.mahim.marchix"; minSdk=23; targetSdk=35; versionCode=3; versionName="0.3.0" }
 buildTypes {
  debug {
   // Keep manifest-referenced provider metadata and resource XML intact in debug APKs.
   isMinifyEnabled=false
   isShrinkResources=false
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"),"proguard-rules.pro")
  }
  release {
   // Ship an R8-optimized APK, but sign it with the CI debug key so it can be installed
   // directly without requiring a private release keystore from the user.
   signingConfig = signingConfigs.getByName("debug")
   isMinifyEnabled=true
   isShrinkResources=true
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"),"proguard-rules.pro")
  }
 }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
 packaging { resources { excludes += setOf("META-INF/versions/**", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA") } }
}
dependencies {
 implementation("androidx.activity:activity-ktx:1.10.1")
 implementation("androidx.documentfile:documentfile:1.0.1")
 implementation("androidx.core:core:1.15.0")
 implementation("net.lingala.zip4j:zip4j:2.11.5")
 implementation("org.apache.commons:commons-compress:1.27.1")
 implementation("org.brotli:dec:0.1.2")
 implementation("org.tukaani:xz:1.10")
 implementation("com.github.junrar:junrar:7.6.1")
 implementation("com.github.luben:zstd-jni:1.5.6-9")
 // APK signing and certificate handling
 implementation("com.android.tools.build:apksig:8.13.2")
 implementation("org.bouncycastle:bcprov-jdk18on:1.80")
 implementation("org.bouncycastle:bcpkix-jdk18on:1.80")
 // Binary resources and DEX inspection / assembly foundations
 implementation("io.github.reandroid:ARSCLib:1.4.0")
 implementation("org.smali:dexlib2:2.5.2")
 implementation("org.smali:baksmali:2.5.2")
 implementation("org.smali:smali:2.5.2")
 implementation("androidx.fragment:fragment-ktx:1.8.5")
 implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 implementation("androidx.viewpager2:viewpager2:1.1.0")
 implementation("com.google.android.material:material:1.12.0")
 implementation("androidx.recyclerview:recyclerview:1.4.0")
 implementation("com.google.zxing:core:3.5.3")
 implementation("androidx.biometric:biometric:1.1.0")
 implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")
 implementation("androidx.interpolator:interpolator:1.0.0")
 implementation("androidx.transition:transition:1.5.1")

}