package com.notia.mobile.sys

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Small secrets (the Gemini API key), encrypted with an AES-256-GCM key that stays in the Android Keystore. Never written in clear text. */
object Secret {
    private const val ALIAS = "notia_secret_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }

    private fun file(ctx: Context, name: String) = File(ctx.filesDir, "secret_$name.bin")

    fun put(ctx: Context, name: String, value: String): Boolean = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv; val ct = c.doFinal(value.toByteArray(Charsets.UTF_8))
        file(ctx, name).writeBytes(byteArrayOf(iv.size.toByte()) + iv + ct); true
    } catch (e: Exception) { false }

    fun get(ctx: Context, name: String): String? = try {
        val b = file(ctx, name).takeIf { it.exists() }?.readBytes() ?: return null
        val n = b[0].toInt() and 255
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 1, n))
        String(c.doFinal(b, 1 + n, b.size - 1 - n), Charsets.UTF_8)
    } catch (e: Exception) { null }

    fun has(ctx: Context, name: String) = file(ctx, name).exists()
    fun clear(ctx: Context, name: String) { file(ctx, name).delete() }
}
