@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
package com.rayansystem.phonebook
import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.io.File

val Green = Color(0xFF2A9A4E); val Lime = Color(0xFF7CB342); val Sky = Color(0xFF1AB5EA); val Navy = Color(0xFF1B3F6E)
const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

fun dial(ctx: Context, n: String) = try { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n)))) } catch (_: Exception) {}
fun sms(ctx: Context, n: String) {
 val pkg = ctx.getSharedPreferences("p", 0).getString("msgpkg", "") ?: ""
 val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(n)))
 try {
  if (pkg.isNotEmpty() && installed(ctx, pkg)) ctx.startActivity(i.setPackage(pkg))
  else ctx.startActivity(Intent.createChooser(i, "ارسال پیام"))
 } catch (_: Exception) {}
}

@Composable fun Bar(content: @Composable RowScope.() -> Unit) = Row(
 Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Green, Navy))).padding(horizontal = 6.dp, vertical = 10.dp),
 verticalAlignment = Alignment.CenterVertically, content = content)

@Composable fun Avatar(c: Contact, size: Dp) {
 val bm = remember(c.photo) { if (c.photo.isNotBlank() && File(c.photo).exists()) BitmapFactory.decodeFile(c.photo)?.asImageBitmap() else null }
 if (bm != null) Image(bm, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
 else Box(Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(Green, Lime))), Alignment.Center) {
  Text(c.name.trim().take(1).ifBlank { "#" }, color = Color.White, fontSize = (size.value / 2.2).sp, fontWeight = FontWeight.Bold) }
}

@Composable fun App(dao: PhoneDao) {
 val ctx = LocalContext.current; val scope = rememberCoroutineScope()
 var all by remember { mutableStateOf(listOf<Contact>()) }
 suspend fun reload() { all = dao.all().sortedBy { it.name.lowercase() } }
 LaunchedEffect(Unit) { reload() }
 fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
 var screen by remember { mutableStateOf("list") }; var editing by remember { mutableStateOf<Contact?>(null) }
 var pending by remember { mutableStateOf<List<Contact>?>(null) }; var mergeN by remember { mutableStateOf(0) }
 var q by remember { mutableStateOf("") }; var filter by remember { mutableStateOf("all") }
 var sel by remember { mutableStateOf(setOf<Long>()) }
 var menu by remember { mutableStateOf(false) }; var selMenu by remember { mutableStateOf(false) }
 var bulk by remember { mutableStateOf<String?>(null) }; var bulkText by remember { mutableStateOf("") }
 var confirm by remember { mutableStateOf(false) }
 val snack = remember { SnackbarHostState() }
 var lastDeleted by remember { mutableStateOf(listOf<Contact>()) }
 var pushList by remember { mutableStateOf<List<Contact>?>(null) }

 BackHandler(screen != "list" || sel.isNotEmpty()) { if (screen != "list") screen = "list" else sel = emptySet() }

 fun doImport(incoming: List<Contact>) { scope.launch {
  if (incoming.isEmpty()) { toast("مخاطبی پیدا نشد"); return@launch }
  if (clusters(all + incoming).isEmpty()) { dao.insertAll(incoming); reload(); toast("${incoming.size} مخاطب وارد شد") } else pending = incoming } }
 fun applyBulk(f: (Contact) -> Contact) { scope.launch { dao.updateAll(all.filter { it.id in sel }.map(f)); sel = emptySet(); reload() } }
 fun deleteContacts(l: List<Contact>) { scope.launch {
  dao.deleteAll(l); lastDeleted = l; sel = emptySet(); reload()
  scope.launch {
   val r = snack.showSnackbar("${l.size} مخاطب حذف شد", "برگرداندن", duration = SnackbarDuration.Long)
   if (r == SnackbarResult.ActionPerformed) { dao.insertAll(l); lastDeleted = emptyList(); reload() }
  } } }
 fun undoLast() { scope.launch { if (lastDeleted.isNotEmpty()) { dao.insertAll(lastDeleted); lastDeleted = emptyList(); reload(); toast("بازگردانده شد") } } }

 val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
  if (uri != null) scope.launch {
   try {
    val list = withContext(Dispatchers.IO) {
     val b = ctx.contentResolver.openInputStream(uri)!!.readBytes()
     if (b.size > 1 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()) Xlsx.read(b)
     else VCard.parse(String(b, Charsets.UTF_8)).map { (c, p) -> if (p != null) c.copy(photo = savePhoto(ctx, p)) else c }
    }
    doImport(list)
   } catch (e: Exception) { toast("خطا در خواندن فایل") }
  } }
 val saveVcf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { uri ->
  if (uri != null) scope.launch(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)?.use { it.write(VCard.export(all).toByteArray()) } } }
 val saveXlsx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(XLSX)) { uri ->
  if (uri != null) scope.launch(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)?.use { Xlsx.write(all, it) } } }
 val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
  if (ok) scope.launch { doImport(withContext(Dispatchers.IO) { readPhone(ctx) }) } else toast("دسترسی به مخاطبین داده نشد") }

 val permPush = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
  val l = pushList; pushList = null
  if (l != null && r.values.all { it }) scope.launch { val n = withContext(Dispatchers.IO) { writePhone(ctx, l) }; toast("$n مخاطب در گوشی ذخیره شد") }
  else toast("دسترسی داده نشد") }
 fun push(l: List<Contact>) { pushList = l; permPush.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }

 when (screen) {
  "settings" -> SettingsScreen(all, { screen = "list" }) { f -> scope.launch {
   val l = withContext(Dispatchers.IO) { VCard.parse(f.readText()).map { (c, p) -> if (p != null) c.copy(photo = savePhoto(ctx, p)) else c } }
   screen = "list"; doImport(l) } }
  "about" -> About { screen = "list" }
  "edit" -> EditScreen(editing, all.map { it.grp }.filter { it.isNotBlank() }.distinct(), { screen = "list" },
   if (editing != null) ({ deleteContacts(listOf(editing!!)); screen = "list" }) else null) { c ->
   scope.launch { if (c.id == 0L) dao.insert(c) else dao.update(c); reload(); screen = "list" } }
  else -> {
   val groups = all.map { it.grp }.filter { it.isNotBlank() }.distinct()
   val shown = all.filter {
    when (filter) { "all" -> true; "fav" -> it.fav; "nonum" -> it.phoneList.isEmpty(); else -> it.grp == filter } &&
     (q.isBlank() || it.name.contains(q, true) || it.phones.contains(q))
   }
   Scaffold(snackbarHost = { SnackbarHost(snack) }, floatingActionButton = { FloatingActionButton({ editing = null; screen = "edit" }, containerColor = Green, contentColor = Color.White) { Icon(Icons.Default.Add, "افزودن") } }) { pad ->
    Column(Modifier.padding(pad)) {
     if (sel.isNotEmpty()) Bar {
      IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, null, tint = Color.White) }
      Text("${sel.size} انتخاب", color = Color.White, modifier = Modifier.weight(1f))
      IconButton({ sel = shown.map { it.id }.toSet() }) { Icon(Icons.Default.Check, "انتخاب همه", tint = Color.White) }
      IconButton({ applyBulk { it.copy(fav = true) } }) { Icon(Icons.Default.Star, "علاقه‌مندی", tint = Color.White) }
      IconButton({ confirm = true }) { Icon(Icons.Default.Delete, "حذف", tint = Color.White) }
      Box { IconButton({ selMenu = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
       DropdownMenu(selMenu, { selMenu = false }) {
        DropdownMenuItem({ Text("تعیین گروه (ویرایش گروهی)") }, { selMenu = false; bulkText = ""; bulk = "grp" })
        DropdownMenuItem({ Text("تعیین سازمان (ویرایش گروهی)") }, { selMenu = false; bulkText = ""; bulk = "org" })
        DropdownMenuItem({ Text("تبدیل شماره‌ها به قالب +98") }, { selMenu = false
         applyBulk { c -> c.copy(phones = c.phoneList.joinToString("\n") { p -> if (p.startsWith("09") && p.length == 11) "+98" + p.substring(1) else p }) } })
        DropdownMenuItem({ Text("حذف از علاقه‌مندی‌ها") }, { selMenu = false; applyBulk { it.copy(fav = false) } })
        DropdownMenuItem({ Text("ذخیره انتخاب‌شده‌ها در مخاطبین گوشی") }, { selMenu = false; push(all.filter { it.id in sel }) })
       } }
     } else Bar {
      Image(painterResource(R.drawable.ic_launcher), null, Modifier.size(36.dp).clip(CircleShape).background(Color.White))
      Text("  دفتر تلفن رایان سیستم", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
      Box { IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
       DropdownMenu(menu, { menu = false }) {
        DropdownMenuItem({ Text("وارد کردن از فایل (VCF / Excel)") }, { menu = false; openDoc.launch(arrayOf("*/*")) })
        DropdownMenuItem({ Text("وارد کردن از مخاطبین گوشی") }, { menu = false; perm.launch(Manifest.permission.READ_CONTACTS) })
        DropdownMenuItem({ Text("صادر کردن VCF") }, { menu = false; saveVcf.launch("contacts.vcf") })
        DropdownMenuItem({ Text("صادر کردن Excel") }, { menu = false; saveXlsx.launch("contacts.xlsx") })
        DropdownMenuItem({ Text("ذخیره همه در مخاطبین گوشی") }, { menu = false; push(all) })
        if (lastDeleted.isNotEmpty()) DropdownMenuItem({ Text("برگرداندن آخرین حذف") }, { menu = false; undoLast() })
        DropdownMenuItem({ Text("تنظیمات (پشتیبان، تماس ورودی، پیام)") }, { menu = false; screen = "settings" })
        DropdownMenuItem({ Text("ادغام مخاطبین تکراری") }, { menu = false
         val n = clusters(all).size; if (n == 0) toast("مخاطب تکراری یافت نشد") else mergeN = n })
        DropdownMenuItem({ Text("درباره ما") }, { menu = false; screen = "about" })
       } }
     }
     OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(8.dp), placeholder = { Text("جستجوی نام یا شماره") },
      leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
     LazyRow(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item { FilterChip(filter == "all", { filter = "all" }, { Text("همه (${all.size})") }) }
      item { FilterChip(filter == "fav", { filter = "fav" }, { Text("علاقه‌مندی‌ها") }) }
      item { FilterChip(filter == "nonum", { filter = "nonum" }, { Text("بدون شماره (${all.count { it.phoneList.isEmpty() }})") }) }
      items(groups) { g -> FilterChip(filter == g, { filter = g }, { Text(g) }) }
     }
     LazyColumn(Modifier.fillMaxSize()) {
      items(shown, key = { it.id }) { c ->
       fun toggle() { sel = if (c.id in sel) sel - c.id else sel + c.id }
       Row(Modifier.fillMaxWidth().background(if (c.id in sel) Sky.copy(alpha = .2f) else Color.Transparent)
        .combinedClickable(onClick = { if (sel.isNotEmpty()) toggle() else { editing = c; screen = "edit" } }, onLongClick = { toggle() })
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(c, 44.dp); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
         Text(c.name.ifBlank { "بدون نام" }, fontWeight = FontWeight.Bold)
         Text(c.phoneList.firstOrNull() ?: "بدون شماره", color = Color.Gray, fontSize = 13.sp)
        }
        if (c.fav) Icon(Icons.Default.Star, null, tint = Color(0xFFFFB300))
       }
      }
     }
    }
   }
  }
 }

 if (confirm) AlertDialog({ confirm = false }, title = { Text("حذف ${sel.size} مخاطب؟") }, text = { Text("این کار قابل بازگشت نیست.") },
  confirmButton = { TextButton({ confirm = false; deleteContacts(all.filter { it.id in sel }) }) { Text("حذف") } },
  dismissButton = { TextButton({ confirm = false }) { Text("انصراف") } })
 bulk?.let { kind -> AlertDialog({ bulk = null }, title = { Text(if (kind == "grp") "نام گروه" else "نام سازمان") },
  text = { OutlinedTextField(bulkText, { bulkText = it }, singleLine = true) },
  confirmButton = { TextButton({ bulk = null; val t = bulkText.trim(); applyBulk { if (kind == "grp") it.copy(grp = t) else it.copy(org = t) } }) { Text("اعمال") } },
  dismissButton = { TextButton({ bulk = null }) { Text("انصراف") } }) }
 if (mergeN > 0) AlertDialog({ mergeN = 0 }, title = { Text("ادغام تکراری‌ها") }, text = { Text("$mergeN گروه مخاطب تکراری پیدا شد. ادغام شوند؟") },
  confirmButton = { TextButton({ mergeN = 0; scope.launch { withContext(Dispatchers.IO) { runBackup(ctx, all) }; mergeAll(dao, all); reload(); toast("ادغام انجام شد") } }) { Text("ادغام") } },
  dismissButton = { TextButton({ mergeN = 0 }) { Text("انصراف") } })
 pending?.let { inc -> AlertDialog({ pending = null }, title = { Text("شماره تکراری") },
  text = { Text("${clusters(all + inc).size} مورد تکراری پیدا شد. موارد تکراری ادغام شوند؟") },
  confirmButton = { TextButton({ pending = null; scope.launch { withContext(Dispatchers.IO) { runBackup(ctx, all) }; mergeAll(dao, all + inc); reload(); toast("وارد و ادغام شد") } }) { Text("ادغام") } },
  dismissButton = { Row { TextButton({ pending = null; scope.launch { dao.insertAll(inc); reload() } }) { Text("بدون ادغام") }
   TextButton({ pending = null }) { Text("لغو") } } }) }
}

@Composable fun EditScreen(c: Contact?, groups: List<String>, onBack: () -> Unit, onDelete: (() -> Unit)?, onSave: (Contact) -> Unit) {
 val ctx = LocalContext.current
 var name by remember { mutableStateOf(c?.name ?: "") }; var phones by remember { mutableStateOf(c?.phones ?: "") }
 var email by remember { mutableStateOf(c?.email ?: "") }; var org by remember { mutableStateOf(c?.org ?: "") }
 var note by remember { mutableStateOf(c?.note ?: "") }; var grp by remember { mutableStateOf(c?.grp ?: "") }
 var fav by remember { mutableStateOf(c?.fav ?: false) }; var photo by remember { mutableStateOf(c?.photo ?: "") }
 val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
  if (u != null) ctx.contentResolver.openInputStream(u)?.use { photo = savePhoto(ctx, it.readBytes()) } }
 Column(Modifier.fillMaxSize()) {
  Bar {
   IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }
   Text(if (c == null) "مخاطب جدید" else "ویرایش مخاطب", color = Color.White, modifier = Modifier.weight(1f))
   if (onDelete != null) IconButton(onDelete) { Icon(Icons.Default.Delete, null, tint = Color.White) }
   IconButton({ onSave(Contact(c?.id ?: 0, name.trim(), phones.trim(), email.trim(), org.trim(), note.trim(), grp.trim(), fav, photo)) }) { Icon(Icons.Default.Check, "ذخیره", tint = Color.White) }
  }
  Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
    Box(Modifier.clickable { pick.launch("image/*") }) { Avatar(Contact(name = name, photo = photo), 96.dp) } }
   Text("برای انتخاب عکس روی تصویر بزنید", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = Color.Gray, fontSize = 12.sp)
   OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("نام") }, singleLine = true)
   OutlinedTextField(phones, { phones = it }, Modifier.fillMaxWidth(), label = { Text("شماره‌ها (هر شماره در یک خط)") }, minLines = 2)
   phones.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.forEach { p ->
    Row(verticalAlignment = Alignment.CenterVertically) {
     Text(p, Modifier.weight(1f))
     IconButton({ dial(ctx, p) }) { Icon(Icons.Default.Call, "تماس", tint = Green) }
     IconButton({ sms(ctx, p) }) { Icon(Icons.Default.Email, "پیام", tint = Sky) }
    } }
   OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("ایمیل") }, singleLine = true)
   OutlinedTextField(org, { org = it }, Modifier.fillMaxWidth(), label = { Text("سازمان / شغل") }, singleLine = true)
   OutlinedTextField(grp, { grp = it }, Modifier.fillMaxWidth(), label = { Text("گروه / دسته") }, singleLine = true)
   if (groups.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(groups) { g -> AssistChip({ grp = g }, { Text(g) }) } }
   OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("یادداشت / مشخصات اضافه") }, minLines = 3)
   Row(verticalAlignment = Alignment.CenterVertically) { Text("علاقه‌مندی", Modifier.weight(1f)); Switch(fav, { fav = it }) }
  }
 }
}

@Composable fun About(onBack: () -> Unit) {
 val ctx = LocalContext.current
 val ver = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" } }
 Column(Modifier.fillMaxSize()) {
  Bar { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }; Text("درباره ما", color = Color.White) }
  Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
   Image(painterResource(R.drawable.logo), null, Modifier.fillMaxWidth().height(200.dp), contentScale = ContentScale.Fit)
   Spacer(Modifier.height(16.dp))
   Text("رایان سیستم نمین", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
   TextButton({ dial(ctx, "09214797283") }) { Icon(Icons.Default.Call, null, tint = Green); Text("  09214797283", fontSize = 18.sp) }
   Spacer(Modifier.height(16.dp))
   Text("نسخه $ver", color = Color.Gray)
  }
 }
}

@Composable fun SettingsScreen(all: List<Contact>, onBack: () -> Unit, onRestore: (File) -> Unit) {
 val ctx = LocalContext.current; val scope = rememberCoroutineScope()
 val sp = remember { ctx.getSharedPreferences("p", 0) }
 var callId by remember { mutableStateOf(sp.getBoolean("callid", false)) }
 var pkg by remember { mutableStateOf(sp.getString("msgpkg", "") ?: "") }
 var files by remember { mutableStateOf(backupFiles(ctx)) }
 val permCall = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
  if (r.values.all { it }) {
   callId = true; sp.edit().putBoolean("callid", true).apply()
   if (!Settings.canDrawOverlays(ctx)) ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
  } }
 Column(Modifier.fillMaxSize()) {
  Bar { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }; Text("تنظیمات", color = Color.White) }
  Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
   Row(verticalAlignment = Alignment.CenterVertically) {
    Text("شناسایی تماس ورودی", Modifier.weight(1f), fontWeight = FontWeight.Bold)
    Switch(callId, { on -> if (on) permCall.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG))
     else { callId = false; sp.edit().putBoolean("callid", false).apply() } })
   }
   Text("نام و عکس مخاطب ذخیره‌شده در این برنامه هنگام تماس نمایش داده می‌شود. مجوز «نمایش روی سایر برنامه‌ها» لازم است. " +
    "شیائومی: مجوز «نمایش پنجره بالا در پس‌زمینه» و «شروع خودکار». هواوی: راه‌اندازی برنامه ← مدیریت دستی (همه موارد روشن). " +
    "سامسونگ: Appear on top و خارج‌کردن برنامه از بهینه‌سازی باتری.", color = Color.Gray, fontSize = 12.sp)
   HorizontalDivider()
   Text("برنامه پیام (پیام‌نگار)", fontWeight = FontWeight.Bold)
   (listOf("" to "پیش‌فرض سیستم (انتخاب هنگام ارسال)") + MSG_APPS.filter { installed(ctx, it.second) }).forEach { (p, n) ->
    Row(Modifier.fillMaxWidth().clickable { pkg = p; sp.edit().putString("msgpkg", p).apply() }, verticalAlignment = Alignment.CenterVertically) {
     RadioButton(pkg == p, { pkg = p; sp.edit().putString("msgpkg", p).apply() }); Text(n) } }
   HorizontalDivider()
   Text("پشتیبان‌گیری خودکار", fontWeight = FontWeight.Bold)
   Text("هر روز یک نسخه VCF ساخته می‌شود و ۷ نسخه آخر نگه داشته می‌شود. قبل از هر ادغام هم نسخه پشتیبان ساخته می‌شود. " +
    "برای محافظت در برابر حذف برنامه، گاهی «صادر کردن VCF» را هم بزنید.", color = Color.Gray, fontSize = 12.sp)
   Button({ scope.launch { withContext(Dispatchers.IO) { runBackup(ctx, all) }; files = backupFiles(ctx) } }) { Text("پشتیبان‌گیری همین حالا") }
   files.forEach { f -> Row(verticalAlignment = Alignment.CenterVertically) {
    Text(f.name.removePrefix("backup-").removeSuffix(".vcf"), Modifier.weight(1f)); TextButton({ onRestore(f) }) { Text("بازیابی") } } }
  }
 }
}
