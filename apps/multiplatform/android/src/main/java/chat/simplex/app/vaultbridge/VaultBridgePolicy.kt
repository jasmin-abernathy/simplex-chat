package chat.simplex.app.vaultbridge

/** Both false in every distribution until joint review, physical tests and signing decision. */
internal object VaultBridgeGates {
  const val EXPORT_READY = false
  const val ERASE_READY = false
}

/** Only a locally authenticated owner can arm. Process death/reboot clears the arm.
 * No remote command, clock-wall time or automatic re-arm. One attempt consumes it.
 */
internal class LocalEmergencyArm(private val elapsedMs: () -> Long) {
  private var armedAt: Long? = null
  private val intervalMs = 10 * 60 * 1000L
  @Synchronized fun arm() { armedAt = elapsedMs().takeIf { it >= 0 } }
  @Synchronized fun revoke() { armedAt = null }
  @Synchronized fun active(): Boolean {
    val start = armedAt ?: return false
    val now = elapsedMs()
    return now >= start && now - start < intervalMs
  }
  @Synchronized fun consume(): Boolean {
    val valid = active()
    armedAt = null
    return valid
  }
}

internal object FreshExportAdmission {
  fun allowed(optIn: Boolean, appBackground: Boolean, chatExplicitlyStopped: Boolean,
              engineStopped: Boolean, databaseUnchanged: Boolean, encryptedAndRecoverable: Boolean) =
    optIn && appBackground && chatExplicitlyStopped && engineStopped &&
      databaseUnchanged && encryptedAndRecoverable
}
