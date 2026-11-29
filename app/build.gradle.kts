plugins{id("com.android.application");id("org.jetbrains.kotlin.android");id("com.google.devtools.ksp")}
android{
 namespace="com.rayansystem.phonebook"; compileSdk=34
 val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
 defaultConfig{applicationId="com.rayansystem.phonebook";minSdk=24;targetSdk=34
  // هر اجرای GitHub Actions شماره نسخه یکتا و افزایشی می‌گیرد.
  versionCode=1000 + ciRun
  versionName="1.4.$ciRun"}
 signingConfigs {
  create("release") {
   storeFile = file("release-key.jks")
   storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
   keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: ""
   keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
  }
 }
 buildTypes {
  getByName("release") { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("release") }
 }
 buildFeatures{compose=true; buildConfig=true}
 defaultConfig {
  buildConfigField("String", "FIREBASE_API_KEY", "\"${System.getenv("FIREBASE_API_KEY") ?: ""}\"")
  buildConfigField("String", "FIREBASE_APP_ID", "\"${System.getenv("FIREBASE_APP_ID") ?: ""}\"")
  buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${System.getenv("FIREBASE_PROJECT_ID") ?: ""}\"")
 }
 composeOptions{kotlinCompilerExtensionVersion="1.5.14"}
 compileOptions{sourceCompatibility=JavaVersion.VERSION_17;targetCompatibility=JavaVersion.VERSION_17}
 kotlinOptions{jvmTarget="17"}
}
dependencies{
 implementation(platform("androidx.compose:compose-bom:2024.06.00"))
 implementation("androidx.compose.material3:material3")
 implementation("androidx.compose.ui:ui")
 implementation("androidx.compose.foundation:foundation")
 implementation("androidx.activity:activity-compose:1.9.0")
 implementation("androidx.biometric:biometric:1.1.0")
 implementation("androidx.room:room-runtime:2.6.1")
 implementation("androidx.room:room-ktx:2.6.1")
 implementation("androidx.work:work-runtime-ktx:2.9.0")
 implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
 implementation("com.google.firebase:firebase-auth")
 implementation("com.google.firebase:firebase-firestore")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
 ksp("androidx.room:room-compiler:2.6.1")
}
