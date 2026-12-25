package com.su.downloader.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Versioned envelope. The provider generates a fresh IV for every write. */
internal class CookieCipher(private val key: () -> SecretKey) {
    fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == IV_SIZE)
        cipher.updateAAD(MAGIC)
        return MAGIC + cipher.iv + cipher.doFinal(plain)
    }

    fun decrypt(bytes: ByteArray): ByteArray {
        val offset = MAGIC.size + IV_SIZE
        require(hasHeader(bytes) && bytes.size >= offset + TAG_BITS / 8) { "凭证文件格式无效" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, MAGIC.size, IV_SIZE))
        cipher.updateAAD(MAGIC)
        return cipher.doFinal(bytes, offset, bytes.size - offset)
    }

    companion object {
        private const val STORE = "AndroidKeyStore"
        private const val ALIAS = "su_cookie_master_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
        private const val TAG_BITS = 128
        private val MAGIC = byteArrayOf(0x53, 0x55, 0x43, 0x4b, 1) // SUCK v1

        fun hasHeader(bytes: ByteArray) =
            bytes.size >= MAGIC.size && MAGIC.indices.all { bytes[it] == MAGIC[it] }

        val android = CookieCipher {
            val store = KeyStore.getInstance(STORE).apply { load(null) }
            store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator
                .getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                            ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        ).setKeySize(256)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build(),
                    )
                }.generateKey()
        }
    }
}
