package chat.simplex.common.views.database

import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

enum class VaultExportCopyStatus { SAVED, CANCELLED, FAILED }

data class VaultExportCopyResult(val status: VaultExportCopyStatus, val temporaryRemoved: Boolean)

fun removeVaultExportArchive(archive: File): Boolean = try {
  !archive.exists() || (archive.isFile && archive.delete())
} catch (_: SecurityException) {
  false
}

/** Read back the exact selected destination; this is not proof of cloud durability or restoration. */
fun finishVaultExportCopy(
  archive: File,
  cleanup: (File) -> Boolean = ::removeVaultExportArchive,
  openReadBack: (() -> InputStream)? = null,
  openDestination: (() -> OutputStream)?
): VaultExportCopyResult {
  var removed = false
  val status = try {
    if (openDestination == null) {
      VaultExportCopyStatus.CANCELLED
    } else {
      val digest = MessageDigest.getInstance("SHA-256")
      val expectedSize = archive.length()
      val count = archive.inputStream().use { input ->
        DigestInputStream(input, digest).use { hashed ->
          BufferedOutputStream(openDestination()).use { output -> hashed.copyTo(output) }
        }
      }
      check(count == expectedSize && count > 0)
      val expectedHash = digest.digest()
      val actualHash = MessageDigest.getInstance("SHA-256")
      val buffer = ByteArray(64 * 1024)
      var total = 0L
      try {
        checkNotNull(openReadBack).invoke().use { input ->
          while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            check(n > 0 && n.toLong() <= count - total)
            actualHash.update(buffer, 0, n)
            total += n
          }
        }
        check(total == count && MessageDigest.isEqual(expectedHash, actualHash.digest()))
      } finally {
        buffer.fill(0)
      }
      VaultExportCopyStatus.SAVED
    }
  } catch (e: Exception) {
    if (e is CancellationException) throw e
    VaultExportCopyStatus.FAILED
  } finally {
    removed = cleanup(archive)
  }
  return VaultExportCopyResult(status, removed)
}
