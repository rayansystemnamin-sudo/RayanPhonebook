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
import androidx.compose.foundation.shape.RoundedCornerShape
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

@Composable fun App(dao: PhoneDao, onBiometricUnlock: ((() -> Unit) -> Unit)) {
 val ctx = LocalContext.current
 val lockPrefs = remember { ctx.getSharedPreferences("p", Context.MODE_PRIVATE) }
 var unlocked by remember { mutableStateOf(!lockPrefs.getBoolean("lock_enabled", false)) }
 if (unlocked) AppUnlockedContent(dao, onBiometricUnlock)
 else LockScreen(onPinCorrect = { unlocked = true }, onBiometric = { onBiometricUnlock { unlocked = true } })
}

@Composable private fun AppUnlockedContent(dao: PhoneDao, onBiometricUnlock: ((() -> Unit) -> Unit)) {
 val ctx = LocalContext.current
 val scope = rememberCoroutineScope()
 var all by remember { mutableStateOf(listOf<Contact>()) }
 suspend fun reload() { all = dao.all().sortedBy { it.name.lowercase() } }
 fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
 var screen by remember { mutableStateOf("list") }
 var editing by remember { mutableStateOf<Contact?>(null) }
 var detailContact by remember { mutableStateOf<Contact?>(null) }

 var pending by remember { mutableStateOf<List<Contact>?>(null) }
 var mergeN by remember { mutableStateOf(0) }
 var q by remember { mutableStateOf("") }
 var filter by remember { mutableStateOf("all") }
 var sel by remember { mutableStateOf(setOf<Long>()) }
 var menu by remember { mutableStateOf(false) }
 var selMenu by remember { mutableStateOf(false) }
 var bulk by remember { mutableStateOf<String?>(null) }
 var bulkText by remember { mutableStateOf("") }
 var confirm by remember { mutableStateOf(false) }
 var groupDialog by remember { mutableStateOf(false) }
 var groupText by remember { mutableStateOf("") }
 var selectGroupDialog by remember { mutableStateOf(false) }
 var manageGroupsDialog by remember { mutableStateOf(false) }
 var sortMenu by remember { mutableStateOf(false) }
 var sortMode by remember { mutableStateOf("name") }
 val storedGroups = remember {
  ctx.getSharedPreferences("phonebook_groups", Context.MODE_PRIVATE)
   .getStringSet("groups", emptySet())?.toSet() ?: emptySet()
 }
 var customGroups by remember { mutableStateOf(storedGroups.toList().sorted()) }
 val groups: List<String> = (customGroups + all.map { it.grp })
  .filter { it.isNotBlank() }.distinct().sorted()
 fun persistGroups(values: List<String>) {
  customGroups = values.distinct().filter { it.isNotBlank() }.sorted()
  ctx.getSharedPreferences("phonebook_groups", Context.MODE_PRIVATE).edit()
   .putStringSet("groups", customGroups.toSet()).apply()
 }
 val snack = remember { SnackbarHostState() }
 var lastDeleted by remember { mutableStateOf(listOf<Contact>()) }
 var pushList by remember { mutableStateOf<List<Contact>?>(null) }
 var vcfToExport by remember { mutableStateOf<List<Contact>>(emptyList()) }

 LaunchedEffect(Unit) { reload() }
 BackHandler(screen != "list" || sel.isNotEmpty()) {
  if (screen != "list") screen = "list" else sel = emptySet()
 }

 fun doImport(incoming: List<Contact>) { scope.launch {
  if (incoming.isEmpty()) { toast("مخاطبی پیدا نشد"); return@launch }
  if (clusters(all + incoming).isEmpty()) { dao.insertAll(incoming); reload(); toast("${incoming.size} مخاطب وارد شد") }
  else pending = incoming
 } }
 fun applyBulk(f: (Contact) -> Contact) { scope.launch {
  val targets = all.filter { it.id in sel }
  if (targets.isNotEmpty()) dao.updateAll(targets.map(f))
  sel = emptySet(); reload()
 } }
 fun deleteContacts(l: List<Contact>) { scope.launch {
  if (l.isEmpty()) return@launch
  withContext(Dispatchers.IO) { runBackup(ctx, all) }
  FirebaseCloud.markDeleted(ctx, l)
  dao.deleteAll(l); lastDeleted = l; sel = emptySet(); reload()
  val r = snack.showSnackbar("${l.size} مخاطب حذف شد", "برگرداندن", duration = SnackbarDuration.Long)
  if (r == SnackbarResult.ActionPerformed) {
   FirebaseCloud.clearDeleted(ctx, l)
   dao.insertAll(l); lastDeleted = emptyList(); reload()
  }
 } }
 fun undoLast() { scope.launch {
  if (lastDeleted.isNotEmpty()) { FirebaseCloud.clearDeleted(ctx, lastDeleted); dao.insertAll(lastDeleted); lastDeleted = emptyList(); reload(); toast("بازگردانده شد") }
 } }
 fun chooseContacts(predicate: (Contact) -> Boolean, label: String) {
  val ids = all.filter(predicate).map { it.id }.toSet()
  sel = ids
  toast("${ids.size} مخاطب $label انتخاب شد")
 }

 val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
  if (uri != null) scope.launch {
   try {
    val list = withContext(Dispatchers.IO) {
     val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
      ?: throw IllegalStateException("فایل قابل خواندن نیست")
     val isXlsx = bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
     if (isXlsx) Xlsx.read(bytes) else {
      val text = when {
       bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16LE)
       bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16BE)
       else -> String(bytes, Charsets.UTF_8)
      }
      val parsed = VCard.parse(text)
      if (parsed.isEmpty()) throw IllegalArgumentException("فایل VCF معتبر نیست یا مخاطبی ندارد")
      parsed.map { (c, photo) -> if (photo != null) c.copy(photo = savePhoto(ctx, photo)) else c }
     }
    }
    doImport(list)
   } catch (e: Exception) {
    toast(e.message?.takeIf { it.isNotBlank() } ?: "خواندن فایل ناموفق بود؛ فایل باید VCF یا Excel باشد")
   }
  } }
 val saveVcf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { uri ->
  if (uri != null) scope.launch(Dispatchers.IO) {
   ctx.contentResolver.openOutputStream(uri)?.use { it.write(VCard.export(vcfToExport).toByteArray()) }
   withContext(Dispatchers.Main) { toast("فایل VCF ذخیره شد") }
  } }
 val saveXlsx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(XLSX)) { uri ->
  if (uri != null) scope.launch(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)?.use { Xlsx.write(all, it) } }
  }
 val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
  if (ok) scope.launch {
   try {
    val incoming = withContext(Dispatchers.IO) { readPhone(ctx) }
    if (incoming.isEmpty()) toast("مخاطبی دارای شماره تلفن در گوشی پیدا نشد") else doImport(incoming)
   } catch (e: SecurityException) {
    toast("دسترسی مخاطبین از تنظیمات گوشی مجاز نیست؛ مجوز مخاطبین را فعال کنید")
   } catch (e: Exception) {
    toast("خواندن مخاطبین گوشی ناموفق بود: ${e.message ?: "خطای ناشناخته"}")
   }
  } else toast("دسترسی به مخاطبین داده نشد")
 }
 val permPush = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
  val l = pushList; pushList = null
  if (l != null && r.values.all { it }) scope.launch {
   val n = withContext(Dispatchers.IO) { writePhone(ctx, l) }; toast("$n مخاطب در گوشی ذخیره شد")
  } else toast("دسترسی داده نشد")
 }
 fun push(l: List<Contact>) { pushList = l; permPush.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }

 when (screen) {
  "settings" -> SettingsScreen(all, { screen = "list" }) { incoming ->
   screen = "list"; doImport(incoming)
  }
  "support" -> SupportScreen({ screen = "list" })
  "account" -> AccountScreen(dao, { screen = "list" })
  "detail" -> detailContact?.let { c -> ContactDetailScreen(c,
   onBack = { screen = "list" },
   onCall = { n -> dial(ctx, n) },
   onSms = { n -> sms(ctx, n) },
   onEdit = { editing = c; screen = "edit" },
   onDelete = { deleteContacts(listOf(c)); detailContact = null; screen = "list" },
   onFavorite = { scope.launch { dao.update(c.copy(fav = !c.fav)); reload(); detailContact = c.copy(fav = !c.fav) } }
  ) }
  "about" -> About({ screen = "list" }, { screen = "support" })
  "edit" -> EditScreen(editing, (customGroups + all.map { it.grp }).filter { it.isNotBlank() }.distinct().sorted(), { screen = "list" },
   if (editing != null) ({ deleteContacts(listOf(editing!!)); screen = "list" }) else null) { c ->
   scope.launch {
    if (c.id == 0L) dao.insert(c) else dao.update(c)
    if (c.grp.isNotBlank() && c.grp !in customGroups) persistGroups(customGroups + c.grp)
    reload(); screen = "list"
   }
  }
  else -> {
   val groups = (customGroups + all.map { it.grp }).filter { it.isNotBlank() }.distinct().sorted()
   val duplicateIds = remember(all) { clusters(all).flatten().map { all[it].id }.toSet() }
   val filtered = all.filter { c ->
    val filterOk = when (filter) {
     "all" -> true
     "fav" -> c.fav
     "nonum" -> c.phoneList.isEmpty()
     "noname" -> c.name.isBlank()
     "duplicates" -> c.id in duplicateIds
     "ungrouped" -> c.grp.isBlank()
     else -> c.grp == filter
    }
    filterOk && (q.isBlank() || listOf(c.name, c.phones, c.email, c.org, c.note, c.grp).any { it.contains(q, true) })
   }
   val shown = when (sortMode) {
    "fav" -> filtered.sortedWith(compareByDescending<Contact> { it.fav }.thenBy { it.name.lowercase() })
    "phone" -> filtered.sortedBy { it.phoneList.firstOrNull().orEmpty() }
    "new" -> filtered.sortedByDescending { it.id }
    else -> filtered.sortedBy { it.name.lowercase() }
   }
   Scaffold(snackbarHost = { SnackbarHost(snack) }, floatingActionButton = {
    FloatingActionButton({ editing = null; screen = "edit" }, containerColor = Green, contentColor = Color.White) {
     Icon(Icons.Default.Add, "افزودن")
    }
   }) { pad ->
    Column(Modifier.padding(pad).fillMaxSize().background(Color(0xFFF5F7FB))) {
     if (sel.isNotEmpty()) Bar {
      IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, null, tint = Color.White) }
      Text("${sel.size} انتخاب", color = Color.White, modifier = Modifier.weight(1f))
      TextButton({
       val visibleIds = shown.map { it.id }.toSet()
       sel = if (visibleIds.isNotEmpty() && visibleIds.all { it in sel }) sel - visibleIds else sel + visibleIds
      }) { Text(if (shown.isNotEmpty() && shown.all { it.id in sel }) "لغو انتخاب صفحه" else "انتخاب نمایش‌داده‌شده‌ها", color = Color.White) }
      IconButton({
       val chosen = all.filter { it.id in sel }
       if (chosen.isNotEmpty()) { vcfToExport = chosen; saveVcf.launch("rayan-selected.vcf") }
       else toast("مخاطبی انتخاب نشده است")
      }) { Icon(Icons.Default.Share, "خروجی VCF انتخاب‌شده‌ها", tint = Color.White) }
      IconButton({ applyBulk { it.copy(fav = true) } }) { Icon(Icons.Default.Star, "علاقه‌مندی", tint = Color.White) }
      IconButton({ confirm = true }) { Icon(Icons.Default.Delete, "حذف", tint = Color.White) }
      Box {
       IconButton({ selMenu = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
       DropdownMenu(selMenu, { selMenu = false }) {
        DropdownMenuItem({ Text("انتخاب همه مخاطبین") }, { selMenu = false; chooseContacts({ true }, "همه") })
        DropdownMenuItem({ Text("انتخاب فقط بدون شماره‌ها") }, { selMenu = false; chooseContacts({ it.phoneList.isEmpty() }, "بدون شماره") })
        DropdownMenuItem({ Text("حذف گروهی مخاطبین بدون شماره") }, { selMenu = false; chooseContacts({ it.phoneList.isEmpty() }, "بدون شماره"); confirm = true })
        DropdownMenuItem({ Text("انتخاب فقط بدون نام‌ها") }, { selMenu = false; chooseContacts({ it.name.isBlank() }, "بدون نام") })
        DropdownMenuItem({ Text("انتخاب مخاطبین تکراری") }, { selMenu = false; chooseContacts({ it.id in duplicateIds }, "تکراری") })
        DropdownMenuItem({ Text("انتخاب بدون دسته") }, { selMenu = false; chooseContacts({ it.grp.isBlank() }, "بدون دسته") })
        DropdownMenuItem({ Text("انتخاب بر اساس دسته…") }, { selMenu = false; selectGroupDialog = true })
        DropdownMenuItem({ Text("ایجاد دسته و انتقال انتخاب‌شده‌ها") }, { selMenu = false; bulkText = ""; bulk = "grp" })
        DropdownMenuItem({ Text("تعیین سازمان (ویرایش گروهی)") }, { selMenu = false; bulkText = ""; bulk = "org" })
        DropdownMenuItem({ Text("تبدیل شماره‌ها به قالب +98") }, { selMenu = false
         applyBulk { c -> c.copy(phones = c.phoneList.joinToString("\n") { p -> if (p.startsWith("09") && p.length == 11) "+98" + p.substring(1) else p }) }
        })
        DropdownMenuItem({ Text("حذف از علاقه‌مندی‌ها") }, { selMenu = false; applyBulk { it.copy(fav = false) } })
        DropdownMenuItem({ Text("ذخیره انتخاب‌شده‌ها در مخاطبین گوشی") }, { selMenu = false; push(all.filter { it.id in sel }) })
       }
      }
     } else Bar {
      Image(painterResource(R.drawable.ic_launcher), null, Modifier.size(36.dp).clip(CircleShape).background(Color.White))
      Text("  دفتر تلفن رایان سیستم", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
      Box {
       IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
       DropdownMenu(menu, { menu = false }) {
        DropdownMenuItem({ Text("انتخاب همه مخاطبین") }, { menu = false; chooseContacts({ true }, "همه") })
        DropdownMenuItem({ Text("انتخاب فقط بدون شماره‌ها") }, { menu = false; chooseContacts({ it.phoneList.isEmpty() }, "بدون شماره") })
        DropdownMenuItem({ Text("حذف گروهی مخاطبین بدون شماره") }, { menu = false; chooseContacts({ it.phoneList.isEmpty() }, "بدون شماره"); confirm = true })
        DropdownMenuItem({ Text("انتخاب فقط بدون نام‌ها") }, { menu = false; chooseContacts({ it.name.isBlank() }, "بدون نام") })
        DropdownMenuItem({ Text("انتخاب بر اساس دسته") }, { menu = false; selectGroupDialog = true })
        DropdownMenuItem({ Text("وارد کردن از فایل (VCF / Excel)") }, { menu = false; openDoc.launch(arrayOf("*/*")) })
        DropdownMenuItem({ Text("وارد کردن از مخاطبین گوشی") }, { menu = false; perm.launch(Manifest.permission.READ_CONTACTS) })
        DropdownMenuItem({ Text("صادر کردن همه به VCF") }, { menu = false; vcfToExport = all; saveVcf.launch("contacts.vcf") })
        DropdownMenuItem({ Text("صادر کردن Excel") }, { menu = false; saveXlsx.launch("contacts.xlsx") })
        DropdownMenuItem({ Text("ذخیره همه در مخاطبین گوشی") }, { menu = false; push(all) })
        DropdownMenuItem({ Text("ایجاد دسته جدید") }, { menu = false; groupText = ""; groupDialog = true })
        DropdownMenuItem({ Text("مدیریت دسته‌ها") }, { menu = false; manageGroupsDialog = true })
        DropdownMenuItem({ Text("مرتب‌سازی مخاطبین") }, { menu = false; sortMenu = true })
        if (lastDeleted.isNotEmpty()) DropdownMenuItem({ Text("برگرداندن آخرین حذف") }, { menu = false; undoLast() })
        DropdownMenuItem({ Text("حساب کاربری و همگام‌سازی ابری") }, { menu = false; screen = "account" })
        DropdownMenuItem({ Text("تنظیمات (پشتیبان، تماس ورودی، پیام)") }, { menu = false; screen = "settings" })
        DropdownMenuItem({ Text("ادغام مخاطبین تکراری") }, { menu = false
         val n = clusters(all).size; if (n == 0) toast("مخاطب تکراری یافت نشد") else mergeN = n
        })
        DropdownMenuItem({ Text("گزارش مشکل و ارتباط با سازنده") }, { menu = false; screen = "support" })
        DropdownMenuItem({ Text("درباره ما") }, { menu = false; screen = "about" })
       }
      }
      DropdownMenu(sortMenu, { sortMenu = false }) {
       DropdownMenuItem({ Text("مرتب‌سازی بر اساس نام") }, { sortMenu = false; sortMode = "name" })
       DropdownMenuItem({ Text("علاقه‌مندی‌ها در ابتدا") }, { sortMenu = false; sortMode = "fav" })
       DropdownMenuItem({ Text("مرتب‌سازی بر اساس شماره") }, { sortMenu = false; sortMode = "phone" })
       DropdownMenuItem({ Text("آخرین مخاطبین اضافه‌شده") }, { sortMenu = false; sortMode = "new" })
      }
     }
     OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      placeholder = { Text("جستجوی نام، شماره، ایمیل یا سازمان") },
      leadingIcon = { Icon(Icons.Default.Search, null, tint = Green) },
      trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Default.Close, "پاک کردن جستجو") } },
      singleLine = true, shape = RoundedCornerShape(26.dp),
      colors = OutlinedTextFieldDefaults.colors(
       focusedBorderColor = Green, unfocusedBorderColor = Color(0xFFE1E6ED),
       focusedContainerColor = Color.White, unfocusedContainerColor = Color.White
      ))
     LazyRow(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item { FilterChip(filter == "all", { filter = "all" }, { Text("همه (${all.size})") }) }
      item { FilterChip(filter == "fav", { filter = "fav" }, { Text("علاقه‌مندی‌ها (${all.count { it.fav }})") }) }
      item { FilterChip(filter == "nonum", { filter = "nonum" }, { Text("بدون شماره (${all.count { it.phoneList.isEmpty() }})") }) }
      item { FilterChip(filter == "noname", { filter = "noname" }, { Text("بدون نام (${all.count { it.name.isBlank() }})") }) }
      item { FilterChip(filter == "duplicates", { filter = "duplicates" }, { Text("تکراری (${duplicateIds.size})") }) }
      item { FilterChip(filter == "ungrouped", { filter = "ungrouped" }, { Text("بدون دسته (${all.count { it.grp.isBlank() }})") }) }
      items(groups) { g -> FilterChip(filter == g, { filter = g }, { Text("$g (${all.count { it.grp == g }})") }) }
     }
     Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
      Text("نمایش ${shown.size} از ${all.size} مخاطب", color = Color.Gray, fontSize = 12.sp)
      Text(if (sel.isNotEmpty()) "${sel.size} انتخاب شده" else "برای انتخاب، لمس طولانی کنید", color = Color.Gray, fontSize = 12.sp)
     }
     LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 88.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
      items(shown, key = { it.id }) { c ->
       fun toggle() { sel = if (c.id in sel) sel - c.id else sel + c.id }
       Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (c.id in sel) Color(0xFFE6F4FA) else Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)) {
        Row(Modifier.fillMaxWidth()
         .combinedClickable(onClick = { if (sel.isNotEmpty()) toggle() else { detailContact = c; screen = "detail" } }, onLongClick = { toggle() })
         .padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
         if (c.id in sel) {
          Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
           Avatar(c, 48.dp); Text("✓", color = Color.White, fontWeight = FontWeight.Black, fontSize = 24.sp)
          }
         } else Avatar(c, 48.dp)
         Spacer(Modifier.width(12.dp))
         Column(Modifier.weight(1f)) {
          Text(c.name.ifBlank { "بدون نام" }, fontWeight = FontWeight.SemiBold, color = Color(0xFF172B4D))
          Text(c.phoneList.firstOrNull() ?: "بدون شماره", color = Color(0xFF65758B), fontSize = 13.sp)
          if (c.grp.isNotBlank() || c.org.isNotBlank())
           Text(listOf(c.grp, c.org).filter { it.isNotBlank() }.joinToString(" • "), color = Navy, fontSize = 11.sp)
         }
         if (c.fav) Icon(Icons.Default.Star, null, tint = Color(0xFFFFB300))
         if (c.phoneList.isNotEmpty() && c.id !in sel) {
          IconButton(onClick = { dial(ctx, c.phoneList.first()) }) {
           Icon(Icons.Default.Call, "تماس با ${c.name}", tint = Green)
          }
         }
        }
       }
      }
     }
    }
   }
  }
 }

 if (confirm) AlertDialog({ confirm = false }, title = { Text("حذف ${sel.size} مخاطب؟") },
  text = { Text("مخاطبین انتخاب‌شده حذف می‌شوند. قبل از حذف نسخه پشتیبان ساخته می‌شود و امکان بازگردانی از پیام پایین صفحه وجود دارد.") },
  confirmButton = { TextButton({ confirm = false; deleteContacts(all.filter { it.id in sel }) }) { Text("حذف انتخاب‌شده‌ها") } },
  dismissButton = { TextButton({ confirm = false }) { Text("انصراف") } })
 bulk?.let { kind -> AlertDialog({ bulk = null }, title = { Text(if (kind == "grp") "نام دسته جدید" else "نام سازمان") },
  text = { OutlinedTextField(bulkText, { bulkText = it }, singleLine = true, placeholder = { Text("نام را وارد کنید") }) },
  confirmButton = { TextButton({
   val t = bulkText.trim(); bulk = null
   if (t.isNotBlank()) {
    if (kind == "grp") persistGroups(customGroups + t)
    applyBulk { if (kind == "grp") it.copy(grp = t) else it.copy(org = t) }
   }
  }) { Text("اعمال") } },
  dismissButton = { TextButton({ bulk = null }) { Text("انصراف") } }) }
 if (groupDialog) AlertDialog({ groupDialog = false }, title = { Text("ایجاد دسته جدید") },
  text = { OutlinedTextField(groupText, { groupText = it }, singleLine = true, label = { Text("نام دسته") }) },
  confirmButton = { TextButton({
   val g = groupText.trim(); groupDialog = false
   if (g.isNotBlank()) { persistGroups(customGroups + g); filter = g; toast("دسته «$g» ایجاد شد") }
  }) { Text("ایجاد") } },
  dismissButton = { TextButton({ groupDialog = false }) { Text("انصراف") } })
 if (selectGroupDialog) AlertDialog({ selectGroupDialog = false }, title = { Text("انتخاب مخاطبین یک دسته") },
  text = {
   Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
    if (groups.isEmpty()) Text("هنوز دسته‌ای ساخته نشده است")
    groups.forEach { g -> TextButton({
     sel = all.filter { it.grp == g }.map { it.id }.toSet(); selectGroupDialog = false
     toast("${sel.size} مخاطب از دسته $g انتخاب شد")
    }, Modifier.fillMaxWidth()) { Text("$g (${all.count { it.grp == g }})") } }
   }
  }, confirmButton = { TextButton({ selectGroupDialog = false }) { Text("بستن") } })
 if (manageGroupsDialog) AlertDialog({ manageGroupsDialog = false }, title = { Text("مدیریت دسته‌ها") },
  text = {
   Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
    if (groups.isEmpty()) Text("دسته‌ای وجود ندارد")
    groups.forEach { g -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
     Text("$g (${all.count { it.grp == g }})", Modifier.weight(1f))
     TextButton({
      scope.launch {
       val assigned = all.filter { it.grp == g }
       if (assigned.isNotEmpty()) dao.updateAll(assigned.map { it.copy(grp = "") })
       persistGroups(customGroups - g); reload(); toast("دسته حذف شد؛ مخاطبین باقی ماندند")
      }
     }) { Text("حذف دسته") }
    } }
   }
  }, confirmButton = { TextButton({ manageGroupsDialog = false }) { Text("بستن") } },
  dismissButton = { TextButton({ manageGroupsDialog = false; groupText = ""; groupDialog = true }) { Text("دسته جدید") } })
 if (mergeN > 0) AlertDialog({ mergeN = 0 }, title = { Text("ادغام تکراری‌ها") },
  text = { Text("$mergeN گروه مخاطب تکراری پیدا شد. قبل از ادغام نسخه پشتیبان ساخته می‌شود.") },
  confirmButton = { TextButton({ mergeN = 0; scope.launch {
   withContext(Dispatchers.IO) { runBackup(ctx, all) }
   mergeAll(dao, all); reload(); toast("ادغام انجام شد")
  } }) { Text("ادغام") } },
  dismissButton = { TextButton({ mergeN = 0 }) { Text("انصراف") } })
 pending?.let { inc -> AlertDialog({ pending = null }, title = { Text("شماره تکراری") },
  text = { Text("${clusters(all + inc).size} مورد تکراری پیدا شد. موارد تکراری ادغام شوند؟") },
  confirmButton = { TextButton({ pending = null; scope.launch {
   withContext(Dispatchers.IO) { runBackup(ctx, all) }
   mergeAll(dao, all + inc); reload(); toast("وارد و ادغام شد")
  } }) { Text("ادغام") } },
  dismissButton = { Row {
   TextButton({ pending = null; scope.launch { dao.insertAll(inc); reload() } }) { Text("بدون ادغام") }
   TextButton({ pending = null }) { Text("لغو") }
  } }) }
}

@Composable fun ContactDetailScreen(c: Contact, onBack: () -> Unit, onCall: (String) -> Unit, onSms: (String) -> Unit,
 onEdit: () -> Unit, onDelete: () -> Unit, onFavorite: () -> Unit) {
 var more by remember { mutableStateOf(false) }
 var chooseNumber by remember { mutableStateOf(false) }
 val hasNumbers = c.phoneList.isNotEmpty()
 Column(Modifier.fillMaxSize().background(Color(0xFFF5F7FB))) {
  Bar {
   IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }
   Text("اطلاعات مخاطب", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
   Box { IconButton({ more = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
    DropdownMenu(more, { more = false }) {
     DropdownMenuItem(text = { Text(if (c.fav) "حذف از علاقه‌مندی‌ها" else "افزودن به علاقه‌مندی‌ها") }, onClick = { more = false; onFavorite() })
     DropdownMenuItem(text = { Text("ویرایش مخاطب") }, onClick = { more = false; onEdit() })
     DropdownMenuItem(text = { Text("حذف مخاطب") }, onClick = { more = false; onDelete() })
    }
   }
  }
  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
   Spacer(Modifier.height(12.dp)); Avatar(c, 104.dp); Spacer(Modifier.height(12.dp))
   Text(c.name.ifBlank { "بدون نام" }, fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Navy)
   if (c.org.isNotBlank()) Text(c.org, color = Color.Gray)
   Spacer(Modifier.height(22.dp))
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
     Column(horizontalAlignment = Alignment.CenterHorizontally) {
      IconButton(enabled = hasNumbers, onClick = { if (c.phoneList.size == 1) onCall(c.phoneList.first()) else chooseNumber = true }) { Icon(Icons.Default.Call, null, tint = if (hasNumbers) Green else Color.LightGray, modifier = Modifier.size(28.dp)) }
      Text("تماس", color = if (hasNumbers) Navy else Color.Gray)
     }
     Column(horizontalAlignment = Alignment.CenterHorizontally) {
      IconButton(enabled = hasNumbers, onClick = { if (c.phoneList.size == 1) onSms(c.phoneList.first()) else chooseNumber = true }) { Text("✉", color = if (hasNumbers) Sky else Color.LightGray, fontSize = 28.sp) }
      Text("پیامک", color = if (hasNumbers) Navy else Color.Gray)
     }
     Column(horizontalAlignment = Alignment.CenterHorizontally) {
      IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, null, tint = Sky, modifier = Modifier.size(28.dp)) }
      Text("ویرایش", color = Navy)
     }
    }
   }
   Spacer(Modifier.height(14.dp))
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
     Text("شماره تلفن", fontWeight = FontWeight.Bold, color = Navy)
     if (c.phoneList.isEmpty()) Text("این مخاطب شماره‌ای ندارد", color = Color.Gray)
     c.phoneList.forEach { n -> Row(verticalAlignment = Alignment.CenterVertically) {
      Text(n, Modifier.weight(1f)); TextButton(onClick = { onCall(n) }) { Text("تماس") }; TextButton(onClick = { onSms(n) }) { Text("پیام") }
     } }
     if (c.email.isNotBlank()) { Divider(); Text("ایمیل: ${c.email}") }
     if (c.org.isNotBlank()) { Divider(); Text("سازمان: ${c.org}") }
     if (c.grp.isNotBlank()) { Divider(); Text("دسته: ${c.grp}") }
     if (c.note.isNotBlank()) { Divider(); Text("یادداشت: ${c.note}") }
    }
   }
  }
 }
 if (chooseNumber) AlertDialog(onDismissRequest = { chooseNumber = false }, title = { Text("انتخاب شماره") },
  text = { Column { c.phoneList.forEach { n -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
   Text(n, Modifier.weight(1f)); TextButton(onClick = { chooseNumber = false; onCall(n) }) { Text("تماس") }; TextButton(onClick = { chooseNumber = false; onSms(n) }) { Text("پیام") }
  } } } }, confirmButton = { TextButton({ chooseNumber = false }) { Text("بستن") } })
}

@Composable fun EditScreen(c: Contact?, groups: List<String>, onBack: () -> Unit, onDelete: (() -> Unit)?, onSave: (Contact) -> Unit) {
 val ctx = LocalContext.current
 var name by remember { mutableStateOf(c?.name ?: "") }; var phones by remember { mutableStateOf(c?.phoneList?.joinToString("\n") ?: "") }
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
   IconButton({ onSave(Contact(c?.id ?: 0, name.trim(), phones.split("\n").map { localPhone(it.trim()) }.filter { it.isNotBlank() }.distinctBy { norm(it) }.joinToString("\n"), email.trim(), org.trim(), note.trim(), grp.trim(), fav, photo)) }) { Icon(Icons.Default.Check, "ذخیره", tint = Color.White) }
  }
  Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
    Box(Modifier.clickable { pick.launch("image/*") }) { Avatar(Contact(name = name, photo = photo), 96.dp) } }
   Text("برای انتخاب عکس روی تصویر بزنید", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = Color.Gray, fontSize = 12.sp)
   OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("نام") }, singleLine = true)
   OutlinedTextField(phones, { phones = it }, Modifier.fillMaxWidth(), label = { Text("شماره‌ها (هر شماره در یک خط)") }, minLines = 2)
   phones.split("\n").map { localPhone(it.trim()) }.filter { it.isNotEmpty() }.forEach { p ->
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

@Composable fun About(onBack: () -> Unit, onSupport: () -> Unit) {
 val ctx = LocalContext.current
 val ver = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" } }
 Column(Modifier.fillMaxSize().background(Color(0xFFF6F8FC))) {
  Bar { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }; Text("درباره ما", color = Color.White, fontWeight = FontWeight.Bold) }
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
   Image(painterResource(R.drawable.logo), null, Modifier.fillMaxWidth().height(180.dp), contentScale = ContentScale.Fit)
   Spacer(Modifier.height(14.dp))
   Text("دفتر تلفن رایان سیستم", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Navy)
   Text("مدیریت هوشمند و امن مخاطبین", color = Color.Gray, fontSize = 14.sp)
   Spacer(Modifier.height(12.dp))
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
     Text("نسخه $ver", fontWeight = FontWeight.SemiBold, color = Navy)
     Text("توسعه‌دهنده: رایان سیستم نمین", color = Color.Gray, fontSize = 13.sp)
    }
   }
   Spacer(Modifier.height(16.dp))
   Button(onSupport, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Green)) {
    Icon(Icons.Default.Info, null); Spacer(Modifier.width(8.dp)); Text("ارتباط با سازنده و ارسال گزارش")
   }
  }
 }
}

@Composable fun LockScreen(onPinCorrect: () -> Unit, onBiometric: () -> Unit) {
 val ctx = LocalContext.current
 val prefs = remember { ctx.getSharedPreferences("p", Context.MODE_PRIVATE) }
 var pin by remember { mutableStateOf("") }
 var error by remember { mutableStateOf("") }
 Column(Modifier.fillMaxSize().background(Color(0xFFF5F7FB)).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
  Image(painterResource(R.drawable.ic_launcher), null, Modifier.size(76.dp).clip(CircleShape))
  Spacer(Modifier.height(16.dp)); Text("رایان فون‌بوک", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
  Text("برای ورود، رمز برنامه را وارد کنید", color = Color.Gray)
  Spacer(Modifier.height(18.dp))
  OutlinedTextField(pin, { pin = it; error = "" }, label = { Text("رمز ورود") }, singleLine = true)
  if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
  Button(onClick = {
   val saved = prefs.getString("app_pin_hash", "").orEmpty()
   if (saved.isNotBlank() && pinDigest(pin) == saved) onPinCorrect() else error = "رمز ورود صحیح نیست"
  }, modifier = Modifier.fillMaxWidth()) { Text("ورود") }
  OutlinedButton(onClick = onBiometric, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Lock, null); Spacer(Modifier.width(8.dp)); Text("ورود با اثر انگشت (در صورت پشتیبانی)") }
 }
}

@Composable fun AccountScreen(dao: PhoneDao, onBack: () -> Unit) {
 val ctx = LocalContext.current
 val scope = rememberCoroutineScope()
 var email by remember { mutableStateOf("") }
 var password by remember { mutableStateOf("") }
 var busy by remember { mutableStateOf(false) }
 var status by remember { mutableStateOf("") }
 var userEmail by remember { mutableStateOf(FirebaseCloud.auth()?.currentUser?.email.orEmpty()) }
 val configured = remember { FirebaseCloud.initialize(ctx) }
 fun launchAuth(register: Boolean) {
  if (!configured) { status = "اتصال Firebase هنوز تنظیم نشده است. راهنمای README را اجرا و سه Secret مربوط به Firebase را در GitHub وارد کنید."; return }
  if (email.isBlank() || password.length < 6) { status = "ایمیل را وارد کنید و گذرواژه حداقل ۶ نویسه باشد."; return }
  busy = true; status = ""
  scope.launch {
   try {
    if (register) FirebaseCloud.register(email, password) else FirebaseCloud.signIn(email, password)
    userEmail = FirebaseCloud.auth()?.currentUser?.email.orEmpty()
    status = "ورود موفق بود. همگام‌سازی اولیه را اجرا کنید."
   } catch (e: Exception) { status = e.localizedMessage ?: "ورود ناموفق بود" }
   busy = false
  }
 }
 Column(Modifier.fillMaxSize().background(Color(0xFFF6F8FC))) {
  Bar { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }; Text("حساب کاربری و همگام‌سازی", color = Color.White, fontWeight = FontWeight.Bold) }
  Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
     Text("اتصال ابری Firebase", fontWeight = FontWeight.Bold, color = Navy)
     Text(if (configured) "پیکربندی Firebase شناسایی شد." else "Firebase هنوز به پروژه متصل نشده است. پس از ساخت پروژه Firebase، مقادیر API Key، App ID و Project ID را در GitHub Secrets قرار دهید.", color = Color.Gray, fontSize = 12.sp)
     if (userEmail.isNotBlank()) {
      Text("واردشده با: $userEmail", fontWeight = FontWeight.SemiBold)
      Button(enabled = !busy, onClick = { busy = true; scope.launch { try { val result = FirebaseCloud.sync(ctx, dao); status = "همگام‌سازی انجام شد؛ ${result.first} مخاطب ارسال و ${result.second} مخاطب دریافت شد." } catch (e: Exception) { status = e.localizedMessage ?: "همگام‌سازی ناموفق بود" }; busy = false } }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "در حال انجام…" else "همگام‌سازی همین حالا") }
      OutlinedButton(onClick = { FirebaseCloud.signOut(); userEmail = ""; status = "از حساب خارج شدید" }, modifier = Modifier.fillMaxWidth()) { Text("خروج از حساب") }
     } else {
      OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("ایمیل") }, singleLine = true)
      OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("گذرواژه (حداقل ۶ نویسه)") }, singleLine = true)
      Button(enabled = !busy, onClick = { launchAuth(false) }, modifier = Modifier.fillMaxWidth()) { Text("ورود") }
      OutlinedButton(enabled = !busy, onClick = { launchAuth(true) }, modifier = Modifier.fillMaxWidth()) { Text("ساخت حساب جدید") }
      TextButton(enabled = !busy, onClick = {
       if (!configured) status = "Firebase هنوز پیکربندی نشده است"
       else if (email.isBlank()) status = "ابتدا ایمیل حساب را وارد کنید"
       else { busy = true; scope.launch { try { FirebaseCloud.resetPassword(email); status = "لینک بازیابی گذرواژه به ایمیل ارسال شد" } catch (e: Exception) { status = e.localizedMessage ?: "ارسال ایمیل بازیابی ناموفق بود" }; busy = false } }
      }, modifier = Modifier.fillMaxWidth()) { Text("فراموشی رمز و بازیابی حساب") }
     }
     if (status.isNotBlank()) Text(status, color = if (status.contains("موفق")) Green else MaterialTheme.colorScheme.error, fontSize = 12.sp)
    }
   }
   Text("همگام‌سازی به‌صورت ادغام انجام می‌شود؛ مخاطبین دارای کلید یکسان بر اساس شماره تلفن به‌روزرسانی می‌شوند و مخاطبین جدید دستگاه دیگر دریافت می‌شوند. حذف مخاطب پس از همگام‌سازی به‌صورت نشانگر حذف امن به دستگاه‌های دیگر منتقل می‌شود. داده‌ها در Firestore ذخیره می‌شوند؛ این قابلیت رمزگذاری سرتاسری اختصاصی ندارد.", color = Color.Gray, fontSize = 12.sp)
   Text("برای بازیابی حساب، ایمیل را وارد کنید و گزینه «فراموشی رمز» را بزنید تا لینک تغییر گذرواژه از Firebase برایتان ارسال شود.", color = Color.Gray, fontSize = 12.sp)
  }
 }
}

@Composable fun SupportScreen(onBack: () -> Unit) {
 val ctx = LocalContext.current
 val ver = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "نامشخص" } catch (_: Exception) { "نامشخص" } }
 var report by remember { mutableStateOf("") }
 val diagnostic = "\n\n--- اطلاعات برنامه ---\nبرنامه: دفتر تلفن رایان سیستم\nنسخه: $ver\nاندروید: ${android.os.Build.VERSION.RELEASE}\nمدل دستگاه: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
 val message = "سلام، درباره برنامه دفتر تلفن رایان سیستم پیام دارم.\n\n${report.trim()}$diagnostic"
 fun email() {
  val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:rayansystem.namin@gmail.com?subject=${Uri.encode("گزارش برنامه دفتر تلفن رایان سیستم")}&body=${Uri.encode(message)}"))
  try { ctx.startActivity(i) } catch (_: Exception) { Toast.makeText(ctx, "برنامه ایمیل روی دستگاه پیدا نشد", Toast.LENGTH_LONG).show() }
 }
 fun whatsapp() {
  val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/989214797283?text=${Uri.encode(message)}"))
  try { ctx.startActivity(i) } catch (_: Exception) { Toast.makeText(ctx, "واتساپ یا مرورگر در دسترس نیست", Toast.LENGTH_LONG).show() }
 }
 fun telegram() {
  val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/share/url?url=&text=${Uri.encode(message)}"))
  try { ctx.startActivity(i) } catch (_: Exception) { Toast.makeText(ctx, "تلگرام یا مرورگر در دسترس نیست", Toast.LENGTH_LONG).show() }
 }
 Column(Modifier.fillMaxSize().background(Color(0xFFF6F8FC))) {
  Bar {
   IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }
   Text("پشتیبانی و گزارش مشکل", color = Color.White, fontWeight = FontWeight.Bold)
  }
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
     Text("ارتباط با سازنده", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Navy)
     Text("رایان سیستم نمین", color = Color.Gray)
     Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Call, null, tint = Green); Spacer(Modifier.width(8.dp)); Text("+98 921 479 7283") }
     Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Email, null, tint = Green); Spacer(Modifier.width(8.dp)); Text("rayansystem.namin@gmail.com") }
    }
   }
   Text("ارسال گزارش یا پیشنهاد", fontWeight = FontWeight.Bold, color = Navy)
   OutlinedTextField(report, { report = it }, Modifier.fillMaxWidth().heightIn(min = 130.dp),
    label = { Text("متن پیام") }, placeholder = { Text("شرح مشکل، پیشنهاد یا درخواست خود را بنویسید…") }, minLines = 4)
   Text("اطلاعات نسخه و مدل دستگاه به پیام اضافه می‌شود. هیچ‌یک از مخاطبین یا شماره‌های دفتر تلفن ارسال نمی‌شود.", color = Color.Gray, fontSize = 12.sp)
   Button(onClick = { email() }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Navy)) {
    Icon(Icons.Default.Email, null); Spacer(Modifier.width(8.dp)); Text("ارسال گزارش با ایمیل")
   }
   Button(onClick = { whatsapp() }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF168B55))) {
    Icon(Icons.Default.Share, null); Spacer(Modifier.width(8.dp)); Text("ارسال از طریق واتساپ")
   }
   OutlinedButton(onClick = { telegram() }, Modifier.fillMaxWidth()) {
    Icon(Icons.Default.Share, null); Spacer(Modifier.width(8.dp)); Text("ارسال گزارش با تلگرام (انتخاب گیرنده)")
   }
   OutlinedButton(onClick = { try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/+989214797283"))) } catch (_: Exception) { Toast.makeText(ctx, "تلگرام در دسترس نیست", Toast.LENGTH_LONG).show() } }, Modifier.fillMaxWidth()) {
    Icon(Icons.Default.Share, null); Spacer(Modifier.width(8.dp)); Text("گفتگو با سازنده در تلگرام")
   }
   OutlinedButton(onClick = { dial(ctx, "+989214797283") }, Modifier.fillMaxWidth()) {
    Icon(Icons.Default.Call, null); Spacer(Modifier.width(8.dp)); Text("تماس تلفنی با سازنده")
   }
  }
 }
}

@Composable fun SettingsScreen(all: List<Contact>, onBack: () -> Unit, onRestore: (List<Contact>) -> Unit) {
 val ctx = LocalContext.current; val scope = rememberCoroutineScope()
 val sp = remember { ctx.getSharedPreferences("p", 0) }
 var callId by remember { mutableStateOf(sp.getBoolean("callid", false)) }
 var pkg by remember { mutableStateOf(sp.getString("msgpkg", "") ?: "") }
 var files by remember { mutableStateOf(backupFiles(ctx)) }
 var showEncryptDialog by remember { mutableStateOf(false) }
 var showDecryptDialog by remember { mutableStateOf(false) }
 var securePassword by remember { mutableStateOf("") }
 var encryptedBytes by remember { mutableStateOf<ByteArray?>(null) }
 var secureError by remember { mutableStateOf("") }
 var lockEnabled by remember { mutableStateOf(sp.getBoolean("lock_enabled", false)) }
 var showPinDialog by remember { mutableStateOf(false) }
 var newPin by remember { mutableStateOf("") }
 var pinError by remember { mutableStateOf("") }
 val saveEncrypted = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
  if (uri != null) scope.launch(Dispatchers.IO) {
   try {
    val bytes = SecureBackup.encrypt(VCard.export(all).toByteArray(Charsets.UTF_8), securePassword)
    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
    withContext(Dispatchers.Main) { securePassword = ""; showEncryptDialog = false; Toast.makeText(ctx, "پشتیبان رمزگذاری‌شده ذخیره شد", Toast.LENGTH_LONG).show() }
   } catch (e: Exception) { withContext(Dispatchers.Main) { secureError = e.message ?: "خطا در رمزگذاری" } }
  }
 }
 val openEncrypted = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
  if (uri != null) scope.launch(Dispatchers.IO) {
   try { val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }; withContext(Dispatchers.Main) { encryptedBytes = bytes; securePassword = ""; secureError = ""; showDecryptDialog = true } }
   catch (e: Exception) { withContext(Dispatchers.Main) { Toast.makeText(ctx, "خواندن فایل ناموفق بود", Toast.LENGTH_LONG).show() } }
  }
 }
 val permCall = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
  if (r.values.all { it }) {
   callId = true; sp.edit().putBoolean("callid", true).apply()
   if (!Settings.canDrawOverlays(ctx)) ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
  } }
 Column(Modifier.fillMaxSize().background(Color(0xFFF6F8FC))) {
  Bar { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }; Text("تنظیمات", color = Color.White, fontWeight = FontWeight.Bold) }
  Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
     Row(verticalAlignment = Alignment.CenterVertically) {
      Text("قفل برنامه با رمز یا اثر انگشت", Modifier.weight(1f), fontWeight = FontWeight.Bold)
      Switch(lockEnabled, { enabled -> if (enabled) showPinDialog = true else { lockEnabled = false; sp.edit().putBoolean("lock_enabled", false).apply() } })
     }
     Text("برای ورود به برنامه از رمز اختصاصی یا اثر انگشت یا تشخیص چهره سازگار استفاده کنید.", color = Color.Gray, fontSize = 12.sp)
     if (lockEnabled) TextButton(onClick = { showPinDialog = true }) { Text("تغییر رمز برنامه") }
    }
   }
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
     Row(verticalAlignment = Alignment.CenterVertically) {
      Text("شناسایی تماس ورودی", Modifier.weight(1f), fontWeight = FontWeight.Bold)
      Switch(callId, { on -> if (on) permCall.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG))
       else { callId = false; sp.edit().putBoolean("callid", false).apply() } })
     }
     Text("نام و عکس مخاطب ذخیره‌شده در این برنامه هنگام تماس نمایش داده می‌شود. مجوز نمایش روی سایر برنامه‌ها لازم است.", color = Color.Gray, fontSize = 12.sp)
    }
   }
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
     Text("برنامه پیام (پیام‌نگار)", fontWeight = FontWeight.Bold)
     (listOf("" to "پیش‌فرض سیستم (انتخاب هنگام ارسال)") + MSG_APPS.filter { installed(ctx, it.second) }).forEach { (p, n) ->
      Row(Modifier.fillMaxWidth().clickable { pkg = p; sp.edit().putString("msgpkg", p).apply() }, verticalAlignment = Alignment.CenterVertically) {
       RadioButton(pkg == p, { pkg = p; sp.edit().putString("msgpkg", p).apply() }); Text(n)
      }
     }
    }
   }
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
     Text("پشتیبان‌گیری امن و انتقال بین دستگاه‌ها", fontWeight = FontWeight.Bold, color = Navy)
     Text("پشتیبان رمزگذاری‌شده با AES-256-GCM ساخته می‌شود. می‌توانید هنگام ذخیره، Google Drive را انتخاب کنید و سپس همان فایل را در دستگاه دیگر بازیابی کنید. گذرواژه را در جای امن نگه دارید؛ بدون آن بازیابی ممکن نیست.", color = Color.Gray, fontSize = 12.sp)
     Button({ securePassword = ""; secureError = ""; showEncryptDialog = true }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Settings, null); Spacer(Modifier.width(6.dp)); Text("ساخت پشتیبان رمزگذاری‌شده") }
     OutlinedButton({ openEncrypted.launch(arrayOf("application/octet-stream", "*/*")) }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(6.dp)); Text("بازیابی پشتیبان رمزگذاری‌شده") }
    }
   }
   Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
     Text("پشتیبان محلی خودکار", fontWeight = FontWeight.Bold)
     Text("هر روز یک نسخه VCF محلی ساخته می‌شود و ۷ نسخه آخر نگه داشته می‌شود. این نسخه‌ها رمزگذاری‌شده نیستند؛ برای انتقال یا نگهداری ابری از پشتیبان رمزگذاری‌شده استفاده کنید.", color = Color.Gray, fontSize = 12.sp)
     Button({ scope.launch { withContext(Dispatchers.IO) { runBackup(ctx, all) }; files = backupFiles(ctx) } }) { Text("پشتیبان‌گیری همین حالا") }
     files.forEach { f -> Row(verticalAlignment = Alignment.CenterVertically) {
      Text(f.name.removePrefix("backup-").removeSuffix(".vcf"), Modifier.weight(1f)); TextButton({
       scope.launch(Dispatchers.IO) {
        val l = VCard.parse(f.readText()).map { (c, p) -> if (p != null) c.copy(photo = savePhoto(ctx, p)) else c }
        withContext(Dispatchers.Main) { onRestore(l) }
       }
      }) { Text("بازیابی") }
     } }
    }
   }
  }
 }
 if (showPinDialog) AlertDialog(onDismissRequest = { showPinDialog = false; newPin = "" }, title = { Text("تنظیم رمز برنامه") },
  text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
   Text("رمز حداقل ۴ رقمی یا نویسه‌ای وارد کنید. این رمز فقط روی همین دستگاه نگهداری می‌شود.")
   OutlinedTextField(newPin, { newPin = it; pinError = "" }, label = { Text("رمز جدید") }, singleLine = true)
   if (pinError.isNotBlank()) Text(pinError, color = MaterialTheme.colorScheme.error)
  } },
  confirmButton = { TextButton(onClick = { if (newPin.length < 4) pinError = "رمز باید حداقل ۴ نویسه باشد" else {
   sp.edit().putString("app_pin_hash", pinDigest(newPin)).putBoolean("lock_enabled", true).apply()
   lockEnabled = true; showPinDialog = false; newPin = ""; Toast.makeText(ctx, "قفل برنامه فعال شد", Toast.LENGTH_LONG).show()
  } }) { Text("ذخیره") } },
  dismissButton = { TextButton({ showPinDialog = false; newPin = "" }) { Text("انصراف") } })
 if (showEncryptDialog) AlertDialog(onDismissRequest = { showEncryptDialog = false }, title = { Text("رمزگذاری پشتیبان") },
  text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
   Text("گذرواژه‌ای حداقل ۸ نویسه‌ای انتخاب کنید. محل ذخیره می‌تواند حافظه گوشی یا Google Drive باشد.")
   OutlinedTextField(securePassword, { securePassword = it; secureError = "" }, label = { Text("گذرواژه پشتیبان") }, singleLine = true)
   if (secureError.isNotBlank()) Text(secureError, color = MaterialTheme.colorScheme.error)
  } },
  confirmButton = { TextButton(onClick = { if (securePassword.length < 8) secureError = "گذرواژه باید حداقل ۸ نویسه باشد" else saveEncrypted.launch("RayanPhonebook-secure-backup.rpb") }) { Text("ادامه") } },
  dismissButton = { TextButton({ showEncryptDialog = false }) { Text("انصراف") } })
 if (showDecryptDialog) AlertDialog(onDismissRequest = { showDecryptDialog = false; encryptedBytes = null }, title = { Text("بازیابی پشتیبان") },
  text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
   Text("گذرواژه‌ای را وارد کنید که هنگام ساخت این فایل استفاده کرده‌اید.")
   OutlinedTextField(securePassword, { securePassword = it; secureError = "" }, label = { Text("گذرواژه") }, singleLine = true)
   if (secureError.isNotBlank()) Text(secureError, color = MaterialTheme.colorScheme.error)
  } },
  confirmButton = { TextButton(onClick = {
   scope.launch(Dispatchers.IO) {
    try {
     val plain = SecureBackup.decrypt(encryptedBytes ?: byteArrayOf(), securePassword)
     val contacts = VCard.parse(String(plain, Charsets.UTF_8)).map { (c, photo) -> if (photo != null) c.copy(photo = savePhoto(ctx, photo)) else c }
     withContext(Dispatchers.Main) { showDecryptDialog = false; encryptedBytes = null; securePassword = ""; onRestore(contacts); Toast.makeText(ctx, "پشتیبان رمزگشایی شد؛ مخاطبین برای واردکردن آماده‌اند", Toast.LENGTH_LONG).show() }
    } catch (_: Exception) { withContext(Dispatchers.Main) { secureError = "گذرواژه نادرست است یا فایل آسیب دیده است" } }
   }
  }) { Text("رمزگشایی و بازیابی") } },
  dismissButton = { TextButton({ showDecryptDialog = false; encryptedBytes = null }) { Text("انصراف") } })
}
