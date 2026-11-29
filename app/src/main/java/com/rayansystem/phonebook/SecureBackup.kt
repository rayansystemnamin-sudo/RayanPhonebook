package com.rayansystem.phonebook

import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM backup container. Format: RPB1 | 16-byte salt | 12-byte IV | ciphertext+tag. */
object SecureBackup {
    private val magic = byteArrayOf('R'.code.toByte(), 'P'.code.toByte(), 'B'.code.toByte(), '1'.code.toByte())
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256

    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            SecretKeySpec(raw, "AES")
        } finally { spec.clearPassword() }
    }

    fun encrypt(plain: ByteArray, password: String): ByteArray {
        require(password.length >= 8) { "گذرواژه باید حداقل ۸ نویسه باشد" }
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password.toCharArray(), salt), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain)
        return ByteArrayOutputStream().apply {
            write(magic); write(salt); write(iv); write(encrypted)
        }.toByteArray()
    }

    fun decrypt(container: ByteArray, password: String): ByteArray {
        require(container.size > 48 && container.copyOfRange(0, 4).contentEquals(magic)) { "فایل پشتیبان معتبر نیست" }
        val salt = container.copyOfRange(4, 20)
        val iv = container.copyOfRange(20, 32)
        val encrypted = container.copyOfRange(32, container.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password.toCharArray(), salt), GCMParameterSpec(128, iv))
        return cipher.doFinal(encrypted)
    }
}
