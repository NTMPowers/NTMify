package com.example.smb

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and decrypts saved SMB passwords using an AES-256-GCM key stored in AndroidKeyStore.
 * Never logs credentials and never writes plaintext passwords to disk if Keystore is unavailable.
 */
object CredentialCipher {
  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val KEY_ALIAS = "ntmify_smb_cred_key_v1"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val IV_SIZE_BYTES = 12
  private const val TAG_LENGTH_BITS = 128
  private const val PREFIX = "enc:v1:"

  fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

  fun encrypt(plaintext: String): String {
    if (plaintext.isEmpty()) return ""
    if (isEncrypted(plaintext)) return plaintext
    return runCatching {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
      val iv = cipher.iv
      val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
      val combined = ByteArray(iv.size + ciphertext.size)
      System.arraycopy(iv, 0, combined, 0, iv.size)
      System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
      PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrDefault("")
  }

  fun decrypt(stored: String): String {
    if (stored.isEmpty()) return ""
    // Support transparent upgrade of any legacy plaintext values saved before encryption was added.
    if (!isEncrypted(stored)) return stored
    return runCatching {
      val combined = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
      if (combined.size <= IV_SIZE_BYTES) return ""
      val iv = combined.copyOfRange(0, IV_SIZE_BYTES)
      val ciphertext = combined.copyOfRange(IV_SIZE_BYTES, combined.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
      String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrDefault("")
  }

  private fun getOrCreateKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec =
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    keyGen.init(spec)
    return keyGen.generateKey()
  }
}
