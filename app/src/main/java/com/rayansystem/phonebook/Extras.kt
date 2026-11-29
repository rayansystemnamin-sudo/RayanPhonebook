package com.rayansystem.phonebook
import android.content.*
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.*
import android.widget.*
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.*
import java.io.File

class BackupWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
 override suspend fun doWork(): Result {
  runBackup(applicationContext, Db.get(applicationContext).dao().all())
  return Result.success()
 }
}

class CloudSyncWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
 override suspend fun doWork(): Result {
  val dao = Db.get(applicationContext).dao()
  return try {
   if (FirebaseCloud.auth()?.currentUser != null) FirebaseCloud.sync(applicationContext, dao)
   Result.success()
  } catch (_: Exception) { Result.retry() }
 }
}

class CallReceiver : BroadcastReceiver() {
 override fun onReceive(ctx: Context, i: Intent) {
  if (i.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
  if (i.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING) { Overlay.hide(ctx); return }
  if (!ctx.getSharedPreferences("p", 0).getBoolean("callid", false)) return
  @Suppress("DEPRECATION") val n = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: return
  val pr = goAsync()
  CoroutineScope(Dispatchers.IO).launch {
   val c = Db.get(ctx).dao().all().firstOrNull { c -> c.phoneList.any { norm(it) == norm(n) } }
   withContext(Dispatchers.Main) { if (c != null) Overlay.show(ctx.applicationContext, c) }
   pr.finish()
  }
 }
}

object Overlay {
 private var v: View? = null
 fun hide(ctx: Context) {
  v?.let { try { (ctx.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {} }; v = null }
 fun show(ctx: Context, c: Contact) {
  if (!Settings.canDrawOverlays(ctx)) return
  hide(ctx)
  val dp = ctx.resources.displayMetrics.density; val p = (14 * dp).toInt()
  val root = LinearLayout(ctx).apply {
   orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setPadding(p, p, p, p)
   background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF2A9A4E.toInt(), 0xFF1B3F6E.toInt())).apply { cornerRadius = 16 * dp }
  }
  if (c.photo.isNotBlank() && File(c.photo).exists()) root.addView(ImageView(ctx).apply {
   setImageBitmap(BitmapFactory.decodeFile(c.photo)); scaleType = ImageView.ScaleType.CENTER_CROP
   layoutParams = LinearLayout.LayoutParams((56 * dp).toInt(), (56 * dp).toInt()).apply { marginEnd = p } })
  val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
  col.addView(TextView(ctx).apply { text = c.name.ifBlank { "بدون نام" }; textSize = 19f; setTextColor(-1); setTypeface(typeface, android.graphics.Typeface.BOLD) })
  val sub = listOf(c.org, c.grp, c.phoneList.firstOrNull() ?: "").filter { it.isNotBlank() }.joinToString(" • ")
  col.addView(TextView(ctx).apply { text = sub; textSize = 13f; setTextColor(0xDDFFFFFF.toInt()) })
  root.addView(col); root.setOnClickListener { hide(ctx) }
  val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
  val lp = WindowManager.LayoutParams(ctx.resources.displayMetrics.widthPixels - (32 * dp).toInt(), WindowManager.LayoutParams.WRAP_CONTENT, type,
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
   .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (48 * dp).toInt() }
  try { (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(root, lp); v = root } catch (_: Exception) {}
 }
}
