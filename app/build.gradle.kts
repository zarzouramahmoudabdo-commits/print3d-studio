plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
}
android {
  namespace = "com.print3d.studio"
  compileSdk = 34
  defaultConfig {
    applicationId = "com.print3d.studio"
    minSdk = 26
    targetSdk = 34
    versionCode = (project.findProperty("vc") as String?)?.toInt() ?: 1
    versionName = (project.findProperty("vn") as String?) ?: "1.0.0"
  }
  signingConfigs {
    create("rel") {
      val ks = System.getenv("KS_FILE")
      if (ks != null) {
        storeFile = file(ks); storePassword = System.getenv("KS_PASS")
        keyAlias = "key"; keyPassword = System.getenv("KS_PASS")
      }
    }
  }
  buildTypes { release { signingConfig = signingConfigs.getByName("rel"); isMinifyEnabled = false } }
  buildFeatures { compose = true }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  kotlinOptions { jvmTarget = "17" }
}
dependencies {
  implementation(platform("androidx.compose:compose-bom:2024.09.00"))
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.ui:ui")
  implementation("androidx.activity:activity-compose:1.9.2")
  implementation("androidx.core:core-ktx:1.13.1")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
