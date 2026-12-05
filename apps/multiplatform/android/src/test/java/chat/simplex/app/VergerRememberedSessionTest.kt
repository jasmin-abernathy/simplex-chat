package chat.simplex.app

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class VergerRememberedSessionTest {
  private val now = 1800000000000L
  private val valid = RememberedSession("A".repeat(43), now + 60_000L)
  private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

  @Test fun encryptedRecordRoundTripsButNotAfterExpiration() {
    val key = key()
    val first = VergerSessionCipher.encrypt(key, valid)
    val second = VergerSessionCipher.encrypt(key, valid)
    assertFalse(first.contentEquals(second))
    assertFalse(first.toString(Charsets.ISO_8859_1).contains(valid.token))
    assertEquals(valid, VergerSessionCipher.decrypt(key, first, now))
    assertNull(VergerSessionCipher.decrypt(key, first, valid.expiry))
    assertNull(VergerSessionCipher.decrypt(key(), first, now))
    first[first.lastIndex] = (first.last().toInt() xor 1).toByte()
    assertNull(VergerSessionCipher.decrypt(key, first, now))
  }

  @Test fun rejectsMalformedOrExcessiveLifetime() {
    assertTrue(valid.validAt(now))
    assertFalse(valid.copy(token = "password").validAt(now))
    assertFalse(valid.copy(expiry = now).validAt(now))
    assertFalse(valid.copy(expiry = now + 31L * 24 * 60 * 60 * 1000).validAt(now))
  }
}
