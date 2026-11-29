package com.rayansystem.phonebook
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.work.*
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
 override fun onCreate(s: Bundle?) {
  super.onCreate(s)
  val dao = Db.get(this).dao()
  WorkManager.getInstance(this).enqueueUniquePeriodicWork("backup", ExistingPeriodicWorkPolicy.KEEP,
   PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build())
  setContent {
   CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Green, tertiary = Sky, background = Color.White)) { App(dao) }
   }
  }
 }
}
