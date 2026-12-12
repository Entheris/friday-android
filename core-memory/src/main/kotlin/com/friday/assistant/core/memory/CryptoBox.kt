package com.friday.assistant.core.memory

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface CryptoEngine {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray

    fun encryptString(plaintext: String): String {
        val encrypted = encrypt(plaintext.toByteArray(StandardCharsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    fun decryptString(encoded: String): String {
        val raw = Base64.getDecoder().decode(encoded)
        return String(decrypt(raw), StandardCharsets.UTF_8)
    }
}

/**
 * Pure AES-256-GCM implementation usable in JVM unit tests and as a cryptographic reference.
 * Wire format: [1-byte version=1][12-byte random IV][ciphertext + 16-byte GCM auth tag]
 */
class SoftwareAesGcmCryptoBox(
    rawKeyBytes: ByteArray = generateRandomKeyBytes(),
) : CryptoEngine {
    private val secretKey: SecretKey
    private val secureRandom = SecureRandom()

    init {
        require(rawKeyBytes.size == 32) { "AES-256 requires a 32-byte key" }
        secretKey = SecretKeySpec(rawKeyBytes.copyOf(), "AES")
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val iv = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plaintext)
        return ByteArray(1 + GCM_IV_LENGTH + encrypted.size).apply {
            this[0] = FORMAT_VERSION
            System.arraycopy(iv, 0, this, 1, GCM_IV_LENGTH)
            System.arraycopy(encrypted, 0, this, 1 + GCM_IV_LENGTH, encrypted.size)
        }
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size > 1 + GCM_IV_LENGTH + 16) { "Ciphertext is truncated or malformed" }
        require(ciphertext[0] == FORMAT_VERSION) { "Unsupported ciphertext version: ${ciphertext[0]}" }
        val iv = ciphertext.copyOfRange(1, 1 + GCM_IV_LENGTH)
        val payload = ciphertext.copyOfRange(1 + GCM_IV_LENGTH, ciphertext.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(payload)
    }

    companion object {
        const val FORMAT_VERSION: Byte = 1
        const val GCM_IV_LENGTH = 12
        const val GCM_TAG_BITS = 128
        const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun generateRandomKeyBytes(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
    }
}

/**
 * Hardware/TEE-backed Android Keystore AES-256-GCM implementation (API 26+).
 * Keys never leave Android Keystore in plaintext.
 */
class AndroidKeyStoreCryptoBox(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : CryptoEngine {

    private val keyLock = Any()

    @Volatile
    private var cachedKey: SecretKey? = null

    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        synchronized(keyLock) {
            cachedKey?.let { return it }
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(keyAlias, null) as? SecretKey
            if (existing != null) {
                cachedKey = existing
                return existing
            }

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            generator.init(spec)
            val created = generator.generateKey()
            cachedKey = created
            return created
        }
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(SoftwareAesGcmCryptoBox.TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        require(iv.size == SoftwareAesGcmCryptoBox.GCM_IV_LENGTH) { "Unexpected Keystore IV size: ${iv.size}" }
        val encrypted = cipher.doFinal(plaintext)
        return ByteArray(1 + iv.size + encrypted.size).apply {
            this[0] = SoftwareAesGcmCryptoBox.FORMAT_VERSION
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(encrypted, 0, this, 1 + iv.size, encrypted.size)
        }
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size > 1 + SoftwareAesGcmCryptoBox.GCM_IV_LENGTH + 16) {
            "Ciphertext is truncated or malformed"
        }
        require(ciphertext[0] == SoftwareAesGcmCryptoBox.FORMAT_VERSION) {
            "Unsupported ciphertext version: ${ciphertext[0]}"
        }
        val iv = ciphertext.copyOfRange(1, 1 + SoftwareAesGcmCryptoBox.GCM_IV_LENGTH)
        val payload = ciphertext.copyOfRange(1 + SoftwareAesGcmCryptoBox.GCM_IV_LENGTH, ciphertext.size)
        val cipher = Cipher.getInstance(SoftwareAesGcmCryptoBox.TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(SoftwareAesGcmCryptoBox.GCM_TAG_BITS, iv),
        )
        return cipher.doFinal(payload)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "friday_master_aes_gcm_v1"
    }
}
