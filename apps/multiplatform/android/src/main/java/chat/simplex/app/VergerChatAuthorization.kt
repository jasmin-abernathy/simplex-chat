package chat.simplex.app

import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap

/**
 * A short-lived authorization handoff from the trusted Verger WebView.
 * Issued only after the Verger server confirms the account role for the organization.
 * Never persisted, never accepts role flags from external Intents.
 */
object VergerChatAuthorization {
  data class Grant(val organizationId: String, val canCreateGroup: Boolean, val accentColor: String?, val logo: String?, val token: String, val device: String, val link: String?, val canRecoverExisting: Boolean = false, val registryState: String = "missing", val headerLogo: ImageBitmap? = null)
  private var pending: Pair<Grant, Long>? = null

  @Synchronized
  fun grant(organizationId: String, canCreateGroup: Boolean, accentColor: String?, logo: String?, token: String, device: String, link: String?, canRecoverExisting: Boolean = false, registryState: String = "missing", headerLogo: ImageBitmap? = null) {
    pending = Grant(organizationId, canCreateGroup, accentColor, logo, token, device, link, canRecoverExisting, registryState, headerLogo) to SystemClock.elapsedRealtime()
  }

  @Synchronized
  fun consume(): Grant? {
    val value = pending
    pending = null
    return if (value != null && SystemClock.elapsedRealtime() - value.second <= 30_000L) value.first else null
  }
}
