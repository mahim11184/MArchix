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
   isMinifyEnabled=true
   isShrinkResources=true
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"),"proguard-rules.pro")
  }
  release {
   isMinifyEnabled=true
   isShrinkResources=true
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"),"proguard-rules.pro")
  }
 }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
}
dependencies {
 implementation("androidx.activity:activity-ktx:1.10.1")
 implementation("androidx.documentfile:documentfile:1.0.1")
 implementation("androidx.core:core:1.15.0")
 implementation("net.lingala.zip4j:zip4j:2.11.5")
 implementation("org.apache.commons:commons-compress:1.27.1")
 implementation("org.tukaani:xz:1.10")
 implementation("com.github.luben:zstd-jni:1.5.6-9")
}