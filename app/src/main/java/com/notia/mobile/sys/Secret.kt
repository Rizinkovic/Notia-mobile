package com.notia.mobile.sys

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Small secrets (the Groq API key), saved once and kept: AES-256-GCM encrypted, with the key in the Android Keystore. If a phone's
 * Keystore misbehaves, an app-private key file is used instead, so saving never fails silently. Files live in noBackupFilesDir:
 * a backup restored on another phone would bring the encrypted file but not its Keystore key, which used to look like "key lost".
 */
object Secret {
    private const val ALIAS = "notia_secret_key"
    private const val KEYSTORE = 1.toByte()
    private const val LOCAL = 2.toByte()

    private fun file(ctx: Context, name: String) = File(ctx.noBackupFilesDir, "secret_$name.bin")

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }

    private fun localKey(ctx: Context): SecretKey {
        val f = File(ctx.noBackupFilesDir, "secret_local.key")
        if (!f.exists() || f.length() != 32L) f.writeBytes(ByteArray(32).also { SecureRandom().nextBytes(it) })
        return SecretKeySpec(f.readBytes(), "AES")
    }

    private fun seal(key: SecretKey, mode: Byte, value: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key)
        val iv = c.iv
        return byteArrayOf(mode, iv.size.toByte()) + iv + c.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    fun put(ctx: Context, name: String, value: String): Boolean {
        val bytes = try { seal(keystoreKey(), KEYSTORE, value) } catch (e: Throwable) {
            try { seal(localKey(ctx), LOCAL, value) } catch (e2: Throwable) { return false }
        }
        return try { val f = file(ctx, name); val tmp = File(f.path + ".tmp"); tmp.writeBytes(bytes); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }; true } catch (e: Exception) { false }
    }

    fun get(ctx: Context, name: String): String? = try {
        val b = file(ctx, name).takeIf { it.exists() }?.readBytes() ?: return null
        val key = if (b[0] == KEYSTORE) keystoreKey() else localKey(ctx)
        val n = b[1].toInt() and 255
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, b, 2, n))
        String(c.doFinal(b, 2 + n, b.size - 2 - n), Charsets.UTF_8)
    } catch (e: Throwable) { null }

    fun has(ctx: Context, name: String) = file(ctx, name).exists()
    fun clear(ctx: Context, name: String) { file(ctx, name).delete() }
}
