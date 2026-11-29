package com.rayansystem.phonebook

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

data class PhoneEntry(
    val number: String = "",
    val normalizedNumber: String = "",
    val label: String = "موبایل"
)

data class ContactItem(
    val id: Long = 0L,
    val displayName: String = "",
    val phones: List<PhoneEntry> = emptyList(),
    val emails: List<String> = emptyList(),
    val photoUri: String? = null,
    val photoBytes: ByteArray? = null,
    val isStarred: Boolean = false,
    val groups: List<String> = emptyList(),
    val lastUpdated: Long = System.currentTimeMillis()
) {
    val primaryPhone: String get() = phones.firstOrNull()?.normalizedNumber ?: ""
    val hasPhone: Boolean get() = phones.any { it.normalizedNumber.isNotBlank() }
    val hasName: Boolean get() = displayName.isNotBlank() && displayName != primaryPhone
}

enum class SmartFilter(val title: String) {
    ALL("همه"),
    FAVORITES("علاقه‌مندی‌ها"),
    NO_NUMBER("بدون شماره"),
    NO_NAME("بدون نام"),
    DUPLICATES("تکراری‌ها"),
    NO_GROUP("بدون دسته"),
    TRASH("سطل زباله")
}

enum class SortOrder(val title: String) {
    NAME_ASC("نام (الف تا ی)"),
    RECENT_UPDATED("آخرین تغییر"),
    DATE_CREATED("تاریخ ایجاد")
}

object PhoneNumberFormatter {
    fun normalizeIranianNumber(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val english = convertDigitsToEnglish(raw)
        val cleaned = english.replace(Regex("[\\s\\-\\(\\)\\.]"), "")
        return when {
            cleaned.startsWith("+98") && cleaned.length >= 12 -> "0" + cleaned.substring(3)
            cleaned.startsWith("0098") && cleaned.length >= 13 -> "0" + cleaned.substring(4)
            cleaned.startsWith("98") && cleaned.length == 12 && cleaned[2] == '9' -> "0" + cleaned.substring(2)
            else -> cleaned
        }
    }

    fun convertDigitsToEnglish(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '۰'..'۹' -> sb.append((ch.code - '۰'.code + '0'.code).toChar())
                in '٠'..'٩' -> sb.append((ch.code - '٠'.code + '0'.code).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}

sealed class VcfParseResult {
    data class Success(val contacts: List<ContactItem>) : VcfParseResult()
    data class Error(val message: String) : VcfParseResult()
}

object VcfManager {
    fun parseVcfUri(context: Context, uri: Uri): VcfParseResult {
        return try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return VcfParseResult.Error("امکان باز کردن فایل VCF وجود ندارد.")
            if (rawBytes.isEmpty()) return VcfParseResult.Error("فایل VCF خالی است.")

            val text = decodeBytes(rawBytes)
            if (!text.contains("BEGIN:VCARD", ignoreCase = true)) {
                return VcfParseResult.Error("فایل انتخاب‌شده معتبر نیست (ساختار استاندارد VCF یافت نشد).")
            }

            val unfolded = text
                .replace("\r\n ", "")
                .replace("\r\n\t", "")
                .replace("\n ", "")
                .replace("\n\t", "")
                .replace("=\r\n", "")
                .replace("=\n", "")

            val list = unfolded.split(Regex("(?i)BEGIN:VCARD")).drop(1).mapNotNull { parseCard(it) }
            if (list.isEmpty()) VcfParseResult.Error("هیچ مخاطب معتبری در فایل یافت نشد.")
            else VcfParseResult.Success(list)
        } catch (e: Exception) {
            VcfParseResult.Error("خطا در خواندن فایل خراب یا نامعتبر: \${e.localizedMessage}")
        }
    }

    private fun decodeBytes(bytes: ByteArray): String {
        return when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
            else -> {
                val nulls = bytes.take(100).count { it == 0.toByte() }
                if (nulls > 20) String(bytes, StandardCharsets.UTF_16) else String(bytes, StandardCharsets.UTF_8)
            }
        }
    }

    private fun parseCard(block: String): ContactItem? {
        var fn = ""
        var nField = ""
        val phones = mutableListOf<PhoneEntry>()
        val emails = mutableListOf<String>()
        val groups = mutableListOf<String>()
        var photo: ByteArray? = null

        for (raw in block.lines()) {
            val line = raw.trim()
            if (line.equals("END:VCARD", ignoreCase = true) || line.isBlank()) continue
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val header = line.substring(0, idx).uppercase()
            val value = line.substring(idx + 1).trim()
            val isQp = header.contains("ENCODING=QUOTED-PRINTABLE")

            when {
                header.startsWith("FN") -> fn = if (isQp) decodeQp(value) else value
                header.startsWith("N;") || header == "N" -> {
                    val dec = if (isQp) decodeQp(value) else value
                    nField = dec.split(";").filter { it.isNotBlank() }.reversed().joinToString(" ")
                }
                header.startsWith("TEL") -> {
                    val norm = PhoneNumberFormatter.normalizeIranianNumber(value)
                    if (norm.isNotBlank() && phones.none { it.normalizedNumber == norm }) {
                        val lbl = when {
                            header.contains("WORK") -> "محل کار"
                            header.contains("HOME") -> "منزل"
                            else -> "موبایل"
                        }
                        phones.add(PhoneEntry(value, norm, lbl))
                    }
                }
                header.startsWith("EMAIL") -> if (value.isNotBlank()) emails.add(value)
                header.startsWith("CATEGORIES") -> {
                    val dec = if (isQp) decodeQp(value) else value
                    groups.addAll(dec.split(",").map { it.trim() }.filter { it.isNotBlank() })
                }
                header.startsWith("PHOTO") -> {
                    try {
                        photo = Base64.decode(value.substringAfter("base64,", value), Base64.DEFAULT)
                    } catch (_: Exception) { }
                }
            }
        }
        val finalName = fn.ifBlank { nField }.trim()
        if (finalName.isBlank() && phones.isEmpty()) return null
        return ContactItem(id = System.nanoTime(), displayName = finalName, phones = phones, emails = emails, photoBytes = photo, groups = groups)
    }

    private fun decodeQp(input: String): String {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < input.length) {
            if (input[i] == '=' && i + 2 < input.length) {
                val b = input.substring(i + 1, i + 3).toIntOrNull(16)
                if (b != null) { out.write(b); i += 3; continue }
            }
            out.write(input[i].code)
            i++
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    fun exportToVcf(context: Context, contacts: List<ContactItem>): File {
        val dir = File(context.cacheDir, "vcf").apply { mkdirs() }
        val file = File(dir, "RayanContacts_Export.vcf")
        val sb = StringBuilder()
        for (c in contacts) {
            sb.appendLine("BEGIN:VCARD")
            sb.appendLine("VERSION:3.0")
            sb.appendLine("FN;CHARSET=UTF-8:\${c.displayName}")
            sb.appendLine("N;CHARSET=UTF-8:;\${c.displayName};;;")
            c.phones.forEach { sb.appendLine("TEL;TYPE=CELL:\${it.normalizedNumber}") }
            c.emails.forEach { sb.appendLine("EMAIL;TYPE=INTERNET:\$it") }
            if (c.groups.isNotEmpty()) sb.appendLine("CATEGORIES;CHARSET=UTF-8:\${c.groups.joinToString(",")}")
            if (c.photoBytes != null) sb.appendLine("PHOTO;ENCODING=b;TYPE=JPEG:\${Base64.encodeToString(c.photoBytes, Base64.NO_WRAP)}")
            sb.appendLine("END:VCARD")
        }
        file.writeText(sb.toString(), Charset.forName("UTF-8"))
        return file
    }
}

class ContactsRepository(private val context: Context) {
    fun loadContactsSingleQuery(): Result<List<ContactItem>> {
        return try {
            val map = LinkedHashMap<Long, ContactBuilder>()
            val projection = arrayOf(
                ContactsContract.Data.CONTACT_ID,
                ContactsContract.Data.DISPLAY_NAME_PRIMARY,
                ContactsContract.Data.STARRED,
                ContactsContract.Data.PHOTO_URI,
                ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1,
                ContactsContract.Data.CONTACT_LAST_UPDATED_TIMESTAMP
            )
            val selection = "\${ContactsContract.Data.MIMETYPE} IN (?, ?, ?)"
            val args = arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
            )
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                selection,
                args,
                "\${ContactsContract.Data.DISPLAY_NAME_PRIMARY} ASC"
            )?.use { c ->
                val idxId = c.getColumnIndexOrThrow(ContactsContract.Data.CONTACT_ID)
                val idxName = c.getColumnIndexOrThrow(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
                val idxStar = c.getColumnIndexOrThrow(ContactsContract.Data.STARRED)
                val idxPhoto = c.getColumnIndexOrThrow(ContactsContract.Data.PHOTO_URI)
                val idxMime = c.getColumnIndexOrThrow(ContactsContract.Data.MIMETYPE)
                val idxData1 = c.getColumnIndexOrThrow(ContactsContract.Data.DATA1)
                val idxUpd = c.getColumnIndexOrThrow(ContactsContract.Data.CONTACT_LAST_UPDATED_TIMESTAMP)

                while (c.moveToNext()) {
                    val id = c.getLong(idxId)
                    val b = map.getOrPut(id) {
                        ContactBuilder(id, c.getString(idxName) ?: "", c.getInt(idxStar) == 1, c.getString(idxPhoto), c.getLong(idxUpd))
                    }
                    val mime = c.getString(idxMime) ?: ""
                    val data1 = c.getString(idxData1) ?: ""
                    if (mime == ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE) {
                        val norm = PhoneNumberFormatter.normalizeIranianNumber(data1)
                        if (norm.isNotBlank() && b.phones.none { it.normalizedNumber == norm }) {
                            b.phones.add(PhoneEntry(data1, norm, "موبایل"))
                        }
                    } else if (mime == ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE && data1.isNotBlank()) {
                        if (!b.emails.contains(data1)) b.emails.add(data1)
                    }
                }
            }
            Result.success(map.values.map { it.build() })
        } catch (e: SecurityException) {
            Result.failure(Exception("دسترسی به دفترچه تلفن داده نشده است."))
        } catch (e: Exception) {
            Result.failure(Exception("خطا در خواندن مخاطبین: \${e.localizedMessage}"))
        }
    }

    fun insertContact(contact: ContactItem): Boolean {
        return try {
            val ops = ArrayList<ContentProviderOperation>()
            ops.add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null).build())
            if (contact.displayName.isNotBlank()) {
                ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, contact.displayName).build())
            }
            for (p in contact.phones) {
                val clean = PhoneNumberFormatter.normalizeIranianNumber(p.normalizedNumber)
                if (clean.isNotBlank()) {
                    ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, clean)
                        .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE).build())
                }
            }
            if (contact.photoBytes != null) {
                ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Photo.PHOTO, contact.photoBytes).build())
            }
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        } catch (_: Exception) { false }
    }

    fun deleteContacts(ids: List<Long>): Boolean {
        return try {
            val ops = ArrayList<ContentProviderOperation>()
            ids.forEach { id ->
                ops.add(ContentProviderOperation.newDelete(ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)).build())
            }
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        } catch (_: Exception) { false }
    }

    private class ContactBuilder(val id: Long, val name: String, val star: Boolean, val photo: String?, val upd: Long) {
        val phones = mutableListOf<PhoneEntry>()
        val emails = mutableListOf<String>()
        fun build() = ContactItem(id = id, displayName = name, phones = phones, emails = emails, photoUri = photo, isStarred = star, lastUpdated = upd)
    }
}
