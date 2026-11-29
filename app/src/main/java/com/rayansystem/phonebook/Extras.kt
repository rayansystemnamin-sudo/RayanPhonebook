package com.rayansystem.phonebook

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.work.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

class CloudSyncManager(private val context: Context) {
    private val auth: FirebaseAuth? = try { FirebaseAuth.getInstance() } catch (_: Exception) { null }
    private val db: FirebaseFirestore? = try { FirebaseFirestore.getInstance() } catch (_: Exception) { null }

    fun currentUserEmail(): String? = auth?.currentUser?.email
    fun signOut() { auth?.signOut() }

    suspend fun uploadContacts(contacts: List<ContactItem>): Result<Int> {
        val uid = auth?.currentUser?.uid ?: return Result.failure(Exception("ابتدا وارد حساب گوگل شوید."))
        val firestore = db ?: return Result.failure(Exception("سرویس Firebase متصل نیست."))
        return try {
            val batch = firestore.batch()
            val col = firestore.collection("users").document(uid).collection("contacts")
            for (c in contacts) {
                val docId = (c.primaryPhone.ifBlank { c.displayName.ifBlank { c.id.toString() } }).replace("/", "_")
                val data = mapOf(
                    "displayName" to c.displayName,
                    "phones" to c.phones.map { mapOf("number" to it.normalizedNumber, "label" to it.label) },
                    "emails" to c.emails,
                    "groups" to c.groups,
                    "isStarred" to c.isStarred,
                    "lastUpdated" to System.currentTimeMillis()
                )
                batch.set(col.document(docId), data, SetOptions.merge())
            }
            batch.commit().await()
            Result.success(contacts.size)
        } catch (e: Exception) {
            Result.failure(Exception("خطای همگام‌سازی ابری: \${e.localizedMessage}"))
        }
    }

    fun observeCloudContacts(onUpdate: (List<ContactItem>) -> Unit): ListenerRegistration? {
        val uid = auth?.currentUser?.uid ?: return null
        val firestore = db ?: return null
        return firestore.collection("users").document(uid).collection("contacts")
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                val items = snap.documents.mapIndexed { idx, doc ->
                    val name = doc.getString("displayName") ?: ""
                    val rawPhones = doc.get("phones") as? List<Map<String, Any>> ?: emptyList()
                    val phones = rawPhones.map {
                        val n = it["number"]?.toString() ?: ""
                        PhoneEntry(n, n, it["label"]?.toString() ?: "موبایل")
                    }
                    val groups = (doc.get("groups") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                    ContactItem(
                        id = (doc.id.hashCode().toLong() and 0x7FFFFFFFL) + idx + 200000L,
                        displayName = name,
                        phones = phones,
                        groups = groups,
                        isStarred = doc.getBoolean("isStarred") ?: false
                    )
                }
                onUpdate(items)
            }
    }

    fun setScheduledBackup(enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) { wm.cancelUniqueWork("RayanCloudBackup"); return }
        val req = PeriodicWorkRequestBuilder<CloudBackupWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork("RayanCloudBackup", ExistingPeriodicWorkPolicy.UPDATE, req)
    }
}

class CloudBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val local = ContactsRepository(applicationContext).loadContactsSingleQuery().getOrNull() ?: return Result.retry()
        return if (CloudSyncManager(applicationContext).uploadContacts(local).isSuccess) Result.success() else Result.retry()
    }
}

object BiometricLockHelper {
    fun isEnabled(ctx: Context): Boolean = ctx.getSharedPreferences("rayan_prefs", Context.MODE_PRIVATE).getBoolean("lock", false)
    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences("rayan_prefs", Context.MODE_PRIVATE).edit().putBoolean("lock", enabled).apply()
    }

    fun authenticate(activity: FragmentActivity, onSuccess: () -> Unit, onError: (String) -> Unit) {
        val bm = BiometricManager.from(activity)
        val flags = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (bm.canAuthenticate(flags) != BiometricManager.BIOMETRIC_SUCCESS) {
            onError("اثر انگشت یا رمز قفل روی دستگاه تنظیم نشده است.")
            return
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
            override fun onAuthenticationError(code: Int, err: CharSequence) = onError(err.toString())
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("قفل امنیتی مخاطبین رایان")
            .setSubtitle("برای ورود، اثر انگشت یا رمز گوشی را وارد کنید")
            .setAllowedAuthenticators(flags)
            .build()
        prompt.authenticate(info)
    }
}

fun mergeDuplicates(list: List<ContactItem>): List<ContactItem> {
    val result = mutableListOf<ContactItem>()
    val used = BooleanArray(list.size)
    for (i in list.indices) {
        if (used[i]) continue
        var cur = list[i]
        used[i] = true
        val nums = cur.phones.map { it.normalizedNumber }.toMutableSet()
        for (j in i + 1 until list.size) {
            if (used[j]) continue
            val oth = list[j]
            if (oth.phones.any { it.normalizedNumber in nums }) {
                used[j] = true
                val name = when {
                    cur.displayName.isBlank() -> oth.displayName
                    oth.displayName.isBlank() || cur.displayName == oth.displayName -> cur.displayName
                    else -> "\${cur.displayName} / \${oth.displayName}"
                }
                val phones = (cur.phones + oth.phones).distinctBy { it.normalizedNumber }
                cur = cur.copy(
                    displayName = name,
                    phones = phones,
                    emails = (cur.emails + oth.emails).distinct(),
                    groups = (cur.groups + oth.groups).distinct(),
                    photoUri = cur.photoUri ?: oth.photoUri,
                    photoBytes = cur.photoBytes ?: oth.photoBytes,
                    isStarred = cur.isStarred || oth.isStarred
                )
                nums.addAll(phones.map { it.normalizedNumber })
            }
        }
        result.add(cur)
    }
    return result
}

fun openPhoneDialer(ctx: Context, num: String) {
    ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:\${PhoneNumberFormatter.normalizeIranianNumber(num)}")))
}

fun openPhoneSms(ctx: Context, num: String) {
    ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:\${PhoneNumberFormatter.normalizeIranianNumber(num)}")))
}

fun shareContactText(ctx: Context, c: ContactItem) {
    val body = buildString {
        appendLine("نام: \${c.displayName}")
        c.phones.forEach { appendLine("شماره: \${it.normalizedNumber}") }
    }
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, body)
    }, "اشتراک‌گذاری مخاطب"))
}

fun shareContactsVcf(ctx: Context, list: List<ContactItem>) {
    val file = VcfManager.exportToVcf(ctx, list)
    val uri = FileProvider.getUriForFile(ctx, "\${ctx.packageName}.fileprovider", file)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/x-vcard"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "اشتراک‌گذاری فایل VCF"))
}
