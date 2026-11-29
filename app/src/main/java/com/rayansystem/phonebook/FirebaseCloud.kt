package com.rayansystem.phonebook

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

object FirebaseCloud {
    fun initialize(context: Context): Boolean {
        if (FirebaseApp.getApps(context).isNotEmpty()) return true
        val apiKey = BuildConfig.FIREBASE_API_KEY
        val appId = BuildConfig.FIREBASE_APP_ID
        val projectId = BuildConfig.FIREBASE_PROJECT_ID
        if (apiKey.isBlank() || appId.isBlank() || projectId.isBlank()) return false
        return try {
            val options = FirebaseOptions.Builder().setApiKey(apiKey).setApplicationId(appId)
                .setProjectId(projectId).build()
            FirebaseApp.initializeApp(context, options)
            true
        } catch (_: Exception) { false }
    }

    fun auth(): FirebaseAuth? = try { FirebaseAuth.getInstance() } catch (_: Exception) { null }


    suspend fun signIn(email: String, password: String) {
        (auth() ?: error("Firebase تنظیم نشده است")).signInWithEmailAndPassword(email.trim(), password).await()
    }
    suspend fun register(email: String, password: String) {
        (auth() ?: error("Firebase تنظیم نشده است")).createUserWithEmailAndPassword(email.trim(), password).await()
    }
    suspend fun resetPassword(email: String) {
        (auth() ?: error("Firebase تنظیم نشده است")).sendPasswordResetEmail(email.trim()).await()
    }
    fun signOut() { auth()?.signOut() }
    fun markDeleted(context: Context, contacts: List<Contact>) {
        val prefs = context.getSharedPreferences("cloud_sync_hashes", Context.MODE_PRIVATE)
        val keys = prefs.getStringSet("pending_deletes", emptySet())?.toMutableSet() ?: mutableSetOf()
        val restores = prefs.getStringSet("pending_restores", emptySet())?.toMutableSet() ?: mutableSetOf()
        contacts.map(::contactKey).filter { it.isNotBlank() }.forEach { keys.add(it); restores.remove(it) }
        prefs.edit().putStringSet("pending_deletes", keys).putStringSet("pending_restores", restores).apply()
    }
    fun clearDeleted(context: Context, contacts: List<Contact>) {
        val prefs = context.getSharedPreferences("cloud_sync_hashes", Context.MODE_PRIVATE)
        val keys = prefs.getStringSet("pending_deletes", emptySet())?.toMutableSet() ?: mutableSetOf()
        val restores = prefs.getStringSet("pending_restores", emptySet())?.toMutableSet() ?: mutableSetOf()
        contacts.map(::contactKey).filter { it.isNotBlank() }.forEach { keys.remove(it); restores.add(it) }
        prefs.edit().putStringSet("pending_deletes", keys).putStringSet("pending_restores", restores).apply()
    }

    suspend fun sync(context: Context, dao: PhoneDao): Pair<Int, Int> {
        val user = auth()?.currentUser ?: error("ابتدا وارد حساب کاربری شوید")
        val db = FirebaseFirestore.getInstance()
        val collection = db.collection("users").document(user.uid).collection("contacts")
        val prefs = context.getSharedPreferences("cloud_sync_hashes", Context.MODE_PRIVATE)
        val pendingDeletes = prefs.getStringSet("pending_deletes", emptySet())?.toSet() ?: emptySet()
        for (key in pendingDeletes) collection.document(key).set(mapOf("deleted" to true, "updatedAt" to System.currentTimeMillis())).await()
        if (pendingDeletes.isNotEmpty()) prefs.edit().putStringSet("pending_deletes", emptySet()).apply()
        val pendingRestores = prefs.getStringSet("pending_restores", emptySet())?.toMutableSet() ?: mutableSetOf()
        val local = dao.all()
        val remoteDocs = collection.get().await().documents.associateBy { it.id }
        val localKeys = local.map { contactKey(it) }.filter { it.isNotBlank() }.toSet()
        var uploaded = 0
        var downloaded = 0
        for (contact in local) {
            val key = contactKey(contact)
            if (key.isBlank()) continue
            val localCard = VCard.export(listOf(contact))
            val localHash = contentHash(localCard)
            val oldHash = prefs.getString("h_$key", null)
            val remoteDoc = remoteDocs[key]
            if (key in pendingRestores) {
                collection.document(key).set(mapOf("vcard" to localCard, "deleted" to false, "updatedAt" to System.currentTimeMillis())).await()
                prefs.edit().putString("h_$key", localHash).apply()
                pendingRestores.remove(key)
                uploaded++
                continue
            }
            if (remoteDoc?.getBoolean("deleted") == true) {
                dao.deleteAll(listOf(contact))
                prefs.edit().remove("h_$key").apply()
                downloaded++
                continue
            }
            val remoteCard = remoteDoc?.getString("vcard")
            if (remoteCard == null) {
                collection.document(key).set(mapOf("vcard" to localCard, "deleted" to false, "updatedAt" to System.currentTimeMillis())).await()
                prefs.edit().putString("h_$key", localHash).apply()
                uploaded++
            } else {
                val remoteHash = contentHash(remoteCard)
                when {
                    oldHash == null -> {
                        val remoteContact = VCard.parse(remoteCard).firstOrNull()
                        val parsed = remoteContact?.first
                        if (parsed != null) {
                            val photoPath = remoteContact?.second?.let { savePhoto(context, it) } ?: contact.photo.ifBlank { parsed.photo }
                            dao.update(parsed.copy(id = contact.id, photo = photoPath, created = contact.created, updated = stamp()))
                        }
                        prefs.edit().putString("h_$key", remoteHash).apply()
                        downloaded++
                    }
                    localHash != oldHash -> {
                        collection.document(key).set(mapOf("vcard" to localCard, "deleted" to false, "updatedAt" to System.currentTimeMillis())).await()
                        prefs.edit().putString("h_$key", localHash).apply()
                        uploaded++
                    }
                    remoteHash != oldHash -> {
                        val remoteContact = VCard.parse(remoteCard).firstOrNull()
                        val parsed = remoteContact?.first
                        if (parsed != null) {
                            val photoPath = remoteContact?.second?.let { savePhoto(context, it) } ?: contact.photo.ifBlank { parsed.photo }
                            dao.update(parsed.copy(id = contact.id, photo = photoPath, created = contact.created, updated = stamp()))
                        }
                        prefs.edit().putString("h_$key", remoteHash).apply()
                        downloaded++
                    }
                }
            }
        }
        for ((key, doc) in remoteDocs) {
            if (key in localKeys || doc.getBoolean("deleted") == true) continue
            val card = doc.getString("vcard") ?: continue
            val parsed = VCard.parse(card)
            val contacts = parsed.map { (c, photo) -> if (photo != null) c.copy(photo = savePhoto(context, photo)) else c }
            if (contacts.isNotEmpty()) {
                dao.insertAll(contacts.map { it.copy(created = stamp(), updated = stamp()) })
                prefs.edit().putString("h_$key", contentHash(card)).apply()
                downloaded += contacts.size
            }
        }
        prefs.edit().putStringSet("pending_restores", pendingRestores).apply()
        return uploaded to downloaded
    }

    private fun contentHash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun contactKey(c: Contact): String {
        val basis = c.phoneList.map(::norm).filter { it.isNotBlank() }.sorted().joinToString("|")
            .ifBlank { (c.name.trim().lowercase() + "|" + c.email.trim().lowercase()) }
        if (basis == "|") return ""
        return MessageDigest.getInstance("SHA-256").digest(basis.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
