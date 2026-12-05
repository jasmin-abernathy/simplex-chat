package chat.simplex.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The server remains the authority for the session's validity and permissions. */
internal data class RememberedSession(val token: String, val expiry: Long) {
  fun validAt(now: Long): Boolean =
    Regex("^[A-Za-z0-9_-]{30,180}$").matches(token) && expiry > now &&
      expiry - now <= 30L * 24 * 60 * 60 * 1000 + 5 * 60 * 1000
}

internal object VergerSessionCipher {
  private const val NONCE_SIZE = 12
  private val purpose = "Verger remembered session v1".toByteArray(Charsets.UTF_8)
  fun encrypt(key: SecretKey, session: RememberedSession): ByteArray {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    check(cipher.iv.size == NONCE_SIZE)
    cipher.updateAAD(purpose)
    return cipher.iv + cipher.doFinal((session.token + "\n" + session.expiry).toByteArray(Charsets.UTF_8))
  }
  fun decrypt(key: SecretKey, bytes: ByteArray, now: Long): RememberedSession? = runCatching {
    require(bytes.size in (NONCE_SIZE + 16 + 1)..1024)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, NONCE_SIZE)))
    cipher.updateAAD(purpose)
    val parts = cipher.doFinal(bytes.copyOfRange(NONCE_SIZE, bytes.size)).toString(Charsets.UTF_8).split('\n')
    require(parts.size == 2)
    RememberedSession(parts[0], parts[1].toLong()).takeIf { it.validAt(now) }
  }.getOrNull()
}

/** One opted-in session, encrypted with a non-exportable Android Keystore key.
 * No password, plaintext token, backup or migration to other devices.
 * Keep the file and key separate from SimpleX's database and Verger preferences.
 */
internal class VergerRememberedSession(context: Context) {
  private val file = AtomicFile(File(context.noBackupFilesDir, "verger-session-v1.enc"))
  private val alias = "verger-session-v1"
  private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
  private fun existingKey(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey
  private fun encryptionKey(): SecretKey = existingKey() ?: KeyGenerator.getInstance(
    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
    init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .setRandomizedEncryptionRequired(true)
      .build())
    generateKey()
  }

  @Synchronized
  fun read(): RememberedSession? {
    val session = runCatching {
      val key = existingKey() ?: return@runCatching null
      VergerSessionCipher.decrypt(key, file.readFully(), System.currentTimeMillis())
    }.getOrNull()
    if (session == null) clear()
    return session
  }

  @Synchronized
  fun save(session: RememberedSession): Boolean {
    if (!session.validAt(System.currentTimeMillis())) return false
    return try {
      val bytes = VergerSessionCipher.encrypt(encryptionKey(), session)
      val out = file.startWrite()
      try {
        out.write(bytes)
        file.finishWrite(out)
      } catch (error: Exception) {
        file.failWrite(out)
        throw error
      }
      if (read() == session) true else {
        clear()
        false
      }
    } catch (_: Exception) {
      clear()
      false
    }
  }

  @Synchronized
  fun clear(): Boolean {
    // Removing either the ciphertext or its key makes a saved session unusable.
    val removedFile = runCatching {
      file.delete()
      !file.baseFile.exists()
    }.getOrDefault(false)
    val removedKey = runCatching {
      val ks = keyStore()
      if (ks.containsAlias(alias)) ks.deleteEntry(alias)
      !ks.containsAlias(alias)
    }.getOrDefault(false)
    return removedFile || removedKey
  }
}
