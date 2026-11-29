package com.rayansystem.phonebook
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager
import androidx.core.content.ContextCompat
import androidx.activity.compose.setContent
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.work.*
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.concurrent.TimeUnit

class MainActivity : FragmentActivity() {
 override fun onCreate(s: Bundle?) {
  super.onCreate(s)
  val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
  Thread.setDefaultUncaughtExceptionHandler { t, e ->
   try { getSharedPreferences("crash", 0).edit().putString("trace", android.util.Log.getStackTraceString(e).take(3500)).commit() } catch (_: Throwable) {}
   prevHandler?.uncaughtException(t, e)
  }
  val dao = Db.get(this).dao()
  FirebaseCloud.initialize(this)
  WorkManager.getInstance(this).apply {
   enqueueUniquePeriodicWork("backup", ExistingPeriodicWorkPolicy.UPDATE,
    PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build())
   enqueueUniquePeriodicWork("cloud_sync", ExistingPeriodicWorkPolicy.UPDATE,
    PeriodicWorkRequestBuilder<CloudSyncWorker>(15, TimeUnit.MINUTES)
     .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
  }
  setContent {
   CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Green, tertiary = Sky, background = Color.White)) {
     App(dao) { onSuccess ->
      val manager = BiometricManager.from(this)
      if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS) {
       val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onSuccess() }
       })
       val info = BiometricPrompt.PromptInfo.Builder().setTitle("قفل رایان فون‌بوک").setSubtitle("برای ورود هویت خود را تأیید کنید")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build()
       prompt.authenticate(info)
      }
     }
    }
   }
  }
 }
}
