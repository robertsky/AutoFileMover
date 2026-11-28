package com.personal.autofilemover.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Abstraction for encoding/decoding app-private storage files.
 * Production Android builds use [KeyStoreAeadStorageCodec]; JVM unit tests default to [PlaintextStorageCodec].
 */
interface StorageCodec {
    fun encode(plaintext: String): ByteArray
    fun decode(bytes: ByteArray): String
    fun needsReencode(bytes: ByteArray): Boolean = false
}

object PlaintextStorageCodec : StorageCodec {
    override fun encode(plaintext: String): ByteArray = plaintext.toByteArray(Charsets.UTF_8)
    override fun decode(bytes: ByteArray): String = bytes.toString(Charsets.UTF_8)
}

/**
 * Computes and verifies cryptographic integrity tags for files that must remain
 * plaintext-backed-up across devices (such as config.json) while still detecting
 * unauthorized local modification on the device.
 */
interface IntegrityMac {
    fun computeTag(data: ByteArray): ByteArray
    fun verifyTag(data: ByteArray, expectedTag: ByteArray): Boolean {
        return MessageDigest.isEqual(computeTag(data), expectedTag)
    }
}

/**
 * AES-256-GCM authenticated encryption backed by the Android KeyStore.
 *
 * File wire format:
 *   [4-byte magic "AFM1"][1-byte IV length][IV bytes][AES-GCM ciphertext + 128-bit auth tag]
 *
 * Legacy plaintext JSON files (starting with '{' or '[') are transparently migrated on first read
 * if [allowLegacyPlaintextMigration] is true, and re-encrypted on the next write.
 */
class KeyStoreAeadStorageCodec(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    allowLegacyPlaintextMigration: Boolean = true,
    keyExistsProvider: () -> Boolean = { hasExistingKeyInKeyStore(keyAlias) }
) : StorageCodec {
    @Volatile
    private var legacyMigrationAllowed: Boolean =
        allowLegacyPlaintextMigration && !runCatching { keyExistsProvider() }.getOrDefault(true)

    fun sealLegacyMigration() {
        legacyMigrationAllowed = false
    }

    override fun needsReencode(bytes: ByteArray): Boolean {
        return bytes.isNotEmpty() && !hasMagicHeader(bytes)
    }

    override fun encode(plaintext: String): ByteArray {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val output = ByteArray(MAGIC.size + 1 + iv.size + ciphertext.size)
        System.arraycopy(MAGIC, 0, output, 0, MAGIC.size)
        output[MAGIC.size] = iv.size.toByte()
        System.arraycopy(iv, 0, output, MAGIC.size + 1, iv.size)
        System.arraycopy(ciphertext, 0, output, MAGIC.size + 1 + iv.size, ciphertext.size)
        return output
    }

    override fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (hasMagicHeader(bytes)) {
            if (bytes.size <= MAGIC.size + 1) {
                throw IOException("Truncated encrypted storage file")
            }
            val ivLength = bytes[MAGIC.size].toInt() and 0xFF
            val headerLen = MAGIC.size + 1 + ivLength
            if (ivLength < 12 || bytes.size <= headerLen + GCM_TAG_LENGTH_BYTES) {
                throw IOException("Invalid encrypted storage header")
            }
            val iv = bytes.copyOfRange(MAGIC.size + 1, headerLen)
            val ciphertext = bytes.copyOfRange(headerLen, bytes.size)
            val secretKey = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            return cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        }

        if (legacyMigrationAllowed && looksLikeLegacyJson(bytes)) {
            return bytes.toString(Charsets.UTF_8)
        }
        throw IOException("Unrecognized or tampered storage format")
    }

    private fun hasMagicHeader(bytes: ByteArray): Boolean {
        if (bytes.size < MAGIC.size) return false
        for (i in MAGIC.indices) {
            if (bytes[i] != MAGIC[i]) return false
        }
        return true
    }

    private fun looksLikeLegacyJson(bytes: ByteArray): Boolean {
        for (b in bytes) {
            val ch = b.toInt().toChar()
            if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') continue
            return ch == '{' || ch == '['
        }
        return false
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "autofilemover_local_aead_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val GCM_TAG_LENGTH_BYTES = 16
        private val MAGIC = byteArrayOf('A'.code.toByte(), 'F'.code.toByte(), 'M'.code.toByte(), '1'.code.toByte())

        private fun hasExistingKeyInKeyStore(alias: String): Boolean {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            return keyStore.containsAlias(alias)
        }
    }
}

/**
 * HMAC-SHA256 integrity verifier backed by the Android KeyStore for local config integrity.
 */
class KeyStoreHmacIntegrity(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : IntegrityMac {

    fun hasExistingKey(): Boolean {
        return runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            keyStore.containsAlias(keyAlias)
        }.getOrDefault(true)
    }

    override fun computeTag(data: ByteArray): ByteArray {
        val key = getOrCreateKey()
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(key)
        return mac.doFinal(data)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        ).build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "autofilemover_config_hmac_v1"
        private const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
