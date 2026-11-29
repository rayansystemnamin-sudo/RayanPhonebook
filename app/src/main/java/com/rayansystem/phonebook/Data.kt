package com.rayansystem.phonebook
import android.content.ContentProviderOperation
import android.content.Context
import android.provider.ContactsContract.CommonDataKinds as CK
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.graphics.*
import android.provider.ContactsContract
import android.util.Base64
import android.util.Xml
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.xmlpull.v1.XmlPullParser
import java.io.*
import java.util.zip.*

@Entity data class Contact(
 @PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String = "", val phones: String = "",
 val email: String = "", val org: String = "", val note: String = "", val grp: String = "",
 val fav: Boolean = false, val photo: String = "", val created: Long = 0, val updated: Long = 0)
fun stamp() = System.currentTimeMillis()
/** Converts Iranian international phone formats to the local display/storage format.
 * Example: +98 921 479 7283 -> 09214797283. Other countries are left intact.
 */
fun localPhone(raw: String): String {
 val mapped = raw.map { ch -> when (ch) {
  in '۰'..'۹' -> '0' + (ch - '۰')
  in '٠'..'٩' -> '0' + (ch - '٠')
  else -> ch
 } }.joinToString("").trim()
 val digits = mapped.filter { it.isDigit() }
 return when {
  digits.startsWith("0098") && digits.length == 14 -> "0" + digits.substring(4)
  digits.startsWith("98") && digits.length == 12 -> "0" + digits.substring(2)
  digits.startsWith("980") && digits.length == 13 -> "0" + digits.substring(3)
  digits.length == 10 && digits.startsWith("9") -> "0$digits"
  digits.length == 11 && digits.startsWith("09") -> digits
  else -> mapped
 }
}
val Contact.phoneList get() = phones.split("\n").map { localPhone(it) }.map { it.trim() }.filter { it.isNotEmpty() }

@Dao interface PhoneDao {
 @Query("SELECT * FROM Contact") suspend fun all(): List<Contact>
 @Insert suspend fun insert(c: Contact): Long
 @Insert suspend fun insertAll(l: List<Contact>)
 @Update suspend fun update(c: Contact)
 @Update suspend fun updateAll(l: List<Contact>)
 @Delete suspend fun deleteAll(l: List<Contact>)
}
val MIGRATION_1_2 = object : Migration(1, 2) {
 override fun migrate(db: SupportSQLiteDatabase) {
  db.execSQL("ALTER TABLE Contact ADD COLUMN created INTEGER NOT NULL DEFAULT 0")
  db.execSQL("ALTER TABLE Contact ADD COLUMN updated INTEGER NOT NULL DEFAULT 0")
 }
}
@Database(entities = [Contact::class], version = 2, exportSchema = false)
abstract class Db : RoomDatabase() {
 abstract fun dao(): PhoneDao
 companion object {
  @Volatile private var inst: Db? = null
  fun get(c: Context): Db = inst ?: synchronized(this) {
   inst ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "phonebook.db").addMigrations(MIGRATION_1_2).build().also { inst = it } }
 }
}

fun norm(s: String) = s.map { when (it) { in '۰'..'۹' -> '0' + (it - '۰'); in '٠'..'٩' -> '0' + (it - '٠'); else -> it } }
 .filter { it.isDigit() }.joinToString("").takeLast(10)

// ---- ادغام ----
fun clusters(l: List<Contact>): List<List<Int>> {
 val p = IntArray(l.size) { it }
 fun f(x: Int): Int { var r = x; while (p[r] != r) r = p[r]; return r }
 val seen = HashMap<String, Int>()
 l.forEachIndexed { i, c -> c.phoneList.map(::norm).filter { it.length >= 7 }.forEach { n ->
  val j = seen[n]; if (j == null) seen[n] = i else p[f(i)] = f(j) } }
 return l.indices.groupBy { f(it) }.values.filter { it.size > 1 }
}
fun infoScore(c: Contact) = listOf(c.name, c.email, c.org, c.note, c.grp, c.photo).count { it.isNotBlank() } + c.phoneList.size
fun mergeInto(a: Contact, b: Contact): Contact {
 var note = a.note
 if (b.note.isNotBlank() && !note.contains(b.note)) note = (note + "\n" + b.note).trim()
 // نام یا ایمیل متفاوت هیچ‌وقت دور ریخته نمی‌شود؛ در یادداشت نگه‌داری می‌شود.
 val diffName = a.name.isNotBlank() && b.name.isNotBlank() && !a.name.trim().equals(b.name.trim(), true)
 if (diffName) { val t = "نام دیگر: ${b.name.trim()}"; if (!note.contains(t)) note = (note + "\n" + t).trim() }
 val diffMail = a.email.isNotBlank() && b.email.isNotBlank() && !a.email.trim().equals(b.email.trim(), true)
 if (diffMail) { val t = "ایمیل دیگر: ${b.email.trim()}"; if (!note.contains(t)) note = (note + "\n" + t).trim() }
 return a.copy(
  name = a.name.ifBlank { b.name },
  phones = (a.phoneList + b.phoneList).distinctBy { norm(it) }.joinToString("\n"),
  email = a.email.ifBlank { b.email }, org = a.org.ifBlank { b.org }, grp = a.grp.ifBlank { b.grp },
  note = note, fav = a.fav || b.fav, photo = a.photo.ifBlank { b.photo },
  created = listOf(a.created, b.created).filter { it > 0 }.minOrNull() ?: 0, updated = stamp())
}
fun dupGroups(l: List<Contact>): List<List<Contact>> = clusters(l).map { g -> g.map { l[it] } }
/** ادغام دستی چند مخاطب در یکی؛ مخاطب کامل‌تر پایه می‌شود. */
suspend fun mergeSelected(dao: PhoneDao, list: List<Contact>): Contact? {
 if (list.size < 2) return null
 val sorted = list.sortedByDescending { infoScore(it) }
 val merged = sorted.drop(1).fold(sorted[0]) { a, b -> mergeInto(a, b) }
 dao.update(merged); dao.deleteAll(sorted.drop(1).filter { it.id != 0L && it.id != merged.id })
 return merged
}
suspend fun mergeAll(dao: PhoneDao, all: List<Contact>) {
 val cl = clusters(all); val used = cl.flatten().toSet()
 val ins = all.filterIndexed { i, c -> i !in used && c.id == 0L }.toMutableList()
 val upd = mutableListOf<Contact>(); val del = mutableListOf<Contact>()
 for (g in cl) {
  val m = g.map { all[it] }; val base = m.firstOrNull { it.id != 0L } ?: m[0]
  val r = m.filter { it !== base }.fold(base) { a, b -> mergeInto(a, b) }
  if (r.id == 0L) ins += r else upd += r
  del += m.filter { it.id != 0L && it.id != r.id }
 }
 dao.insertAll(ins); dao.updateAll(upd); dao.deleteAll(del)
}

// ---- عکس ----
fun savePhoto(ctx: Context, b: ByteArray): String {
 val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
 BitmapFactory.decodeByteArray(b, 0, b.size, o)
 var s = 1; while (o.outWidth / s > 600) s *= 2
 val bm = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return ""
 val f = File(ctx.filesDir, "p${System.nanoTime()}.jpg")
 f.outputStream().use { bm.compress(Bitmap.CompressFormat.JPEG, 85, it) }
 return f.absolutePath
}

// ---- مخاطبین گوشی ----
fun readPhone(ctx: Context): List<Contact> {
 val result = LinkedHashMap<Long, Pair<String, MutableList<String>>>()
 val projection = arrayOf(
  ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
  ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
  ContactsContract.CommonDataKinds.Phone.NUMBER
 )
 ctx.contentResolver.query(
  ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
  projection,
  null,
  null,
  ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC"
 )?.use { cursor ->
  val idCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
  val nameCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
  val numberCol = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
  while (cursor.moveToNext()) {
   val id = cursor.getLong(idCol)
   val name = cursor.getString(nameCol).orEmpty()
   val number = cursor.getString(numberCol).orEmpty()
   val item = result.getOrPut(id) { name to mutableListOf() }
   if (number.isNotBlank()) item.second.add(localPhone(number))
  }
 }
 return result.values.map { (name, numbers) ->
  Contact(name = name, phones = numbers.distinctBy { norm(it) }.joinToString("\n"))
 }
}

// ---- VCF ----
object VCard {
 private fun e(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")
 private fun u(s: String) = s.replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")
 fun export(l: List<Contact>): String = buildString {
  for (c in l) {
   append("BEGIN:VCARD\nVERSION:3.0\nFN:${e(c.name)}\nN:;${e(c.name)};;;\n")
   c.phoneList.forEach { append("TEL;TYPE=CELL:$it\n") }
   if (c.email.isNotBlank()) append("EMAIL:${c.email}\n")
   if (c.org.isNotBlank()) append("ORG:${e(c.org)}\n")
   if (c.note.isNotBlank()) append("NOTE:${e(c.note)}\n")
   if (c.grp.isNotBlank()) append("CATEGORIES:${e(c.grp)}\n")
   if (c.fav) append("X-FAVORITE:1\n")
   val f = File(c.photo)
   if (c.photo.isNotBlank() && f.exists()) append("PHOTO;ENCODING=b;TYPE=JPEG:${Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)}\n")
   append("END:VCARD\n")
  }
 }
 private fun qp(s: String): String {
  val o = ByteArrayOutputStream(); var i = 0
  while (i < s.length) {
   val h = if (s[i] == '=' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
   if (h != null) { o.write(h); i += 3 } else { o.write(s[i].code); i++ }
  }
  return String(o.toByteArray(), Charsets.UTF_8)
 }
 fun parse(text: String): List<Pair<Contact, ByteArray?>> {
  // RFC 6350 line unfolding (folded lines start with a space or tab).
  val lines = mutableListOf<String>()
  text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n').forEach { raw ->
   if ((raw.startsWith(" ") || raw.startsWith("\t")) && lines.isNotEmpty()) {
    lines[lines.lastIndex] = lines.last() + raw.drop(1)
   } else if (lines.isNotEmpty() && lines.last().endsWith("=") && lines.last().contains("QUOTED-PRINTABLE", true)) {
    lines[lines.lastIndex] = lines.last().dropLast(1) + raw
   } else lines.add(raw)
  }
  val out = ArrayList<Pair<Contact, ByteArray?>>()
  var fn = ""; var n = ""; val ph = mutableListOf<String>()
  var em = ""; var org = ""; var note = ""; var grp = ""; var fav = false; var pic: ByteArray? = null
  fun reset() { fn = ""; n = ""; ph.clear(); em = ""; org = ""; note = ""; grp = ""; fav = false; pic = null }
  for (line in lines) {
   val colon = line.indexOf(':')
   if (colon <= 0) continue
   val rawKey = line.substring(0, colon)
   val key = rawKey.substringAfterLast('.').substringBefore(';').uppercase()
   var value = line.substring(colon + 1)
   if (rawKey.contains("QUOTED-PRINTABLE", true)) value = qp(value)
   when (key) {
    "BEGIN" -> if (value.equals("VCARD", true)) reset()
    "FN" -> fn = u(value)
    "N" -> {
     val parts = value.split(';')
     // vCard N order is Family;Given;Additional;Prefix;Suffix.
     n = listOf(parts.getOrElse(1) { "" }, parts.getOrElse(0) { "" }, parts.getOrElse(2) { "" })
      .map { u(it).trim() }.filter { it.isNotBlank() }.joinToString(" ")
    }
    "TEL" -> if (value.isNotBlank()) ph.add(localPhone(u(value).trim().removePrefix("tel:").removePrefix("TEL:")))
    "EMAIL" -> if (em.isBlank()) em = u(value).trim()
    "ORG" -> org = u(value).split(';').filter { it.isNotBlank() }.joinToString(" - ")
    "NOTE" -> note = u(value)
    "CATEGORIES" -> grp = u(value.split(',').firstOrNull().orEmpty())
    "X-FAVORITE" -> fav = value.trim() == "1" || value.trim().equals("true", true)
    "PHOTO" -> {
     val raw = if (value.startsWith("data:", true)) value.substringAfter(',') else value
     val encoded = raw.replace(Regex("\\s"), "")
     pic = try { Base64.decode(encoded, Base64.DEFAULT) } catch (_: Exception) { null }
    }
    "END" -> if (value.equals("VCARD", true)) {
     out.add(Pair(Contact(name = fn.ifBlank { n }, phones = ph.distinctBy { norm(it) }.joinToString("\n"),
      email = em, org = org, note = note, grp = grp, fav = fav), pic))
    }
   }
  }
  return out
 }
}

// ---- Excel (xlsx) ----
object Xlsx {
 private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").filter { it >= ' ' || it == '\n' }
 private val H = listOf("نام", "شماره‌ها", "ایمیل", "سازمان", "گروه", "یادداشت")
 fun write(l: List<Contact>, out: OutputStream) = ZipOutputStream(out).use { z ->
  fun put(n: String, t: String) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
  val x = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
  val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
  put("[Content_Types].xml", "$x<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>")
  put("_rels/.rels", "$x<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$rel/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
  put("xl/workbook.xml", "$x<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$rel\"><sheets><sheet name=\"Contacts\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>")
  put("xl/_rels/workbook.xml.rels", "$x<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$rel/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>")
  val sb = StringBuilder("$x<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>")
  val rows = listOf(H) + l.map { listOf(it.name, it.phoneList.joinToString(";"), it.email, it.org, it.grp, it.note) }
  rows.forEachIndexed { r, row ->
   sb.append("<row r=\"${r + 1}\">")
   row.forEachIndexed { c, v -> sb.append("<c r=\"${'A' + c}${r + 1}\" t=\"inlineStr\"><is><t>${esc(v)}</t></is></c>") }
   sb.append("</row>")
  }
  put("xl/worksheets/sheet1.xml", sb.append("</sheetData></worksheet>").toString())
 }
 private fun parser(b: ByteArray) = Xml.newPullParser().apply { setInput(ByteArrayInputStream(b), "UTF-8") }
 fun read(b: ByteArray): List<Contact> {
  val sst = ArrayList<String>(); var sheet: ByteArray? = null; var sb: ByteArray? = null
  ZipInputStream(ByteArrayInputStream(b)).use { z ->
   var e = z.nextEntry
   while (e != null) { when (e.name) { "xl/sharedStrings.xml" -> sb = z.readBytes(); "xl/worksheets/sheet1.xml" -> sheet = z.readBytes() }; e = z.nextEntry }
  }
  sb?.let { p -> val q = parser(p); var cur = StringBuilder()
   while (q.next() != XmlPullParser.END_DOCUMENT) {
    if (q.eventType == XmlPullParser.START_TAG && q.name == "si") cur = StringBuilder()
    if (q.eventType == XmlPullParser.START_TAG && q.name == "t") cur.append(q.nextText())
    if (q.eventType == XmlPullParser.END_TAG && q.name == "si") sst.add(cur.toString())
   } }
  val rows = ArrayList<Map<Int, String>>()
  val q = parser(sheet ?: return emptyList()); var row = HashMap<Int, String>(); var col = 0; var type = ""
  while (q.next() != XmlPullParser.END_DOCUMENT) {
   if (q.eventType == XmlPullParser.START_TAG) when (q.name) {
    "row" -> row = HashMap()
    "c" -> { type = q.getAttributeValue(null, "t") ?: ""; col = (q.getAttributeValue(null, "r") ?: "A").takeWhile { it.isLetter() }.fold(0) { a, ch -> a * 26 + (ch.uppercaseChar() - 'A' + 1) } - 1 }
    "v" -> { val t = q.nextText(); row[col] = if (type == "s") sst.getOrElse(t.toIntOrNull() ?: -1) { "" } else t }
    "t" -> row[col] = q.nextText()
   } else if (q.eventType == XmlPullParser.END_TAG && q.name == "row") rows.add(row)
  }
  return rows.drop(1).filter { r -> r.values.any { it.isNotBlank() } }.map { r ->
   Contact(name = r[0] ?: "", phones = (r[1] ?: "").split(";", "\n").map { it.trim() }
    .map { if (Regex("9\\d{9}").matches(it)) "0$it" else it }.filter { it.isNotEmpty() }.joinToString("\n"),
    email = r[2] ?: "", org = r[3] ?: "", grp = r[4] ?: "", note = r[5] ?: "")
  }
 }
}

// ---- نوشتن در مخاطبین گوشی ----
fun writePhone(ctx: Context, list: List<Contact>): Int {
 val have = readPhone(ctx)
 val nums = have.flatMap { it.phoneList.map(::norm) }.toHashSet()
 val names = have.filter { it.phoneList.isEmpty() }.map { it.name }.toHashSet()
 val todo = list.filter { c -> if (c.phoneList.isEmpty()) c.name.isNotBlank() && c.name !in names else c.phoneList.none { norm(it) in nums } }
 var done = 0
 todo.chunked(40).forEach { chunk ->
  val ops = ArrayList<ContentProviderOperation>()
  chunk.forEach { c ->
   val idx = ops.size
   ops.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).withValue(RawContacts.ACCOUNT_TYPE, null)
    .withValue(RawContacts.ACCOUNT_NAME, null).withValue("starred", if (c.fav) 1 else 0).build())
   fun d(mime: String, vararg kv: Pair<String, Any?>) {
    val b = ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, idx).withValue(Data.MIMETYPE, mime)
    kv.forEach { b.withValue(it.first, it.second) }; ops.add(b.build())
   }
   d(CK.StructuredName.CONTENT_ITEM_TYPE, "data1" to c.name)
   c.phoneList.forEach { d(CK.Phone.CONTENT_ITEM_TYPE, "data1" to it, "data2" to CK.Phone.TYPE_MOBILE) }
   if (c.email.isNotBlank()) d(CK.Email.CONTENT_ITEM_TYPE, "data1" to c.email)
   if (c.org.isNotBlank()) d(CK.Organization.CONTENT_ITEM_TYPE, "data1" to c.org)
   if (c.note.isNotBlank()) d(CK.Note.CONTENT_ITEM_TYPE, "data1" to c.note)
   val f = File(c.photo); if (c.photo.isNotBlank() && f.exists()) d(CK.Photo.CONTENT_ITEM_TYPE, "data15" to f.readBytes())
  }
  try { ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops); done += chunk.size } catch (_: Exception) {}
 }
 return done
}

// ---- سطل زباله (نگهداری ۳۰ روزه) ----
data class TrashItem(val file: File, val contact: Contact, val deletedAt: Long)
object Trash {
 private const val DAYS = 30L
 private fun dir(ctx: Context) = File(ctx.filesDir, "trash").apply { mkdirs() }
 fun add(ctx: Context, list: List<Contact>) {
  val t = System.currentTimeMillis()
  list.forEach { c -> try { File(dir(ctx), "t-$t-${c.id}.vcf").writeText(VCard.export(listOf(c))) } catch (_: Exception) {} }
 }
 fun items(ctx: Context): List<TrashItem> {
  val limit = System.currentTimeMillis() - DAYS * 24L * 3600L * 1000L
  val out = ArrayList<TrashItem>()
  (dir(ctx).listFiles() ?: emptyArray<File>()).forEach { f ->
   val t = f.name.removePrefix("t-").substringBefore("-").toLongOrNull() ?: return@forEach
   if (t < limit) { f.delete(); return@forEach }
   val c = try { VCard.parse(f.readText()).firstOrNull()?.first } catch (_: Exception) { null } ?: return@forEach
   out.add(TrashItem(f, c, t))
  }
  return out.sortedByDescending { it.deletedAt }
 }
 fun restore(ctx: Context, item: TrashItem): Contact? = try {
  val (c, pic) = VCard.parse(item.file.readText()).first()
  val photo = if (pic != null) savePhoto(ctx, pic) else ""
  item.file.delete()
  c.copy(photo = photo, created = stamp(), updated = stamp())
 } catch (_: Exception) { null }
 fun discard(ctx: Context, list: List<Contact>) {
  (dir(ctx).listFiles() ?: emptyArray<File>()).filter { f -> list.any { c -> f.name.endsWith("-${c.id}.vcf") } }.forEach { it.delete() }
 }
}

// ---- پشتیبان‌گیری ----
fun backupFiles(ctx: Context): List<File> = File(ctx.filesDir, "backups").listFiles()
 ?.filter { it.name.endsWith(".vcf") }?.sortedByDescending { it.name } ?: emptyList()
fun runBackup(ctx: Context, l: List<Contact>) {
 if (l.isEmpty()) return
 val d = File(ctx.filesDir, "backups").apply { mkdirs() }
 File(d, "backup-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".vcf").writeText(VCard.export(l))
 backupFiles(ctx).drop(7).forEach { it.delete() }
}

// ---- برنامه‌های پیام ----
val MSG_APPS = listOf(
 "Google Messages (پیام‌نگار گوگل)" to "com.google.android.apps.messaging",
 "Samsung Messages (سامسونگ)" to "com.samsung.android.messaging",
 "Messaging شیائومی / هواوی" to "com.android.mms",
 "Messaging هواوی (نسخه جدید)" to "com.huawei.message")
fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }
