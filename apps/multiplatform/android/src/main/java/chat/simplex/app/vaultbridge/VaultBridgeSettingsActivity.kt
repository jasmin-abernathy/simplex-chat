package chat.simplex.app.vaultbridge

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** Explicit local owner setup. The IPC service itself cannot arm or re-arm. */
class VaultBridgeSettingsActivity : Activity() {
  private enum class Action { EXPORT, ERASE }
  private var pending: Action? = null
  private val french get() = Locale.getDefault().language == "fr"
  private fun tr(fr: String, en: String) = if (french) fr else en

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (!VaultBridgeGates.EXPORT_READY || runCatching {
        VaultBridgeUserState.trustedPartnerUid(this)
      }.isFailure) { finish(); return }
    render()
  }

  private fun render() {
    val content = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      val p = (20 * resources.displayMetrics.density).toInt()
      setPadding(p, p, p, p)
    }
    fun label(s: String) = content.addView(TextView(this).apply { text = s; textSize = 16f })
    fun button(s: String, enabled: Boolean = true, action: () -> Unit) =
      content.addView(Button(this).apply { text = s; isEnabled = enabled; setOnClickListener { action() } })
    label(tr("Resilience Vault — autorisations locales", "Resilience Vault — local permissions"))
    label(tr("Les exports programmés demandent une nouvelle archive uniquement lorsque le chat est arrêté. Le fork ne communique pas sa phrase secrète.",
      "Scheduled exports request a new archive only while chat is stopped. The fork never shares its passphrase."))
    label(if (VaultBridgeUserState.exportAllowed(this)) tr("Exports autorisés", "Exports allowed") else tr("Exports non autorisés", "Exports not allowed"))
    button(tr("Autoriser les exports automatiques", "Allow automatic exports")) { authenticate(Action.EXPORT) }
    button(tr("Révoquer les exports", "Revoke export permission")) {
      VaultBridgeUserState.setExportAllowed(this, false); render()
    }
    label(tr("Mode d’urgence distinct : RÉINITIALISE TOUTES les données privées de cette installation SimpleX, y compris identité, messages, médias et paramètres. Les modifications non sauvegardées peuvent être définitivement perdues. Aucune récupération actuelle n’est attestée.",
      "Separate emergency mode: RESETS ALL private data of this SimpleX installation, including identity, messages, media and settings. Unsaved changes may be permanently lost. No current recovery is attested."))
    label(if (VaultBridgeUserState.emergencyActive(this)) tr("Armé pour dix minutes au maximum", "Armed for at most ten minutes")
      else tr("Non armé", "Not armed"))
    button(tr("Armer une réinitialisation d’urgence (10 min)", "Arm emergency reset (10 min)"), VaultBridgeGates.ERASE_READY) {
      AlertDialog.Builder(this).setTitle(tr("Perte de données possible", "Possible data loss"))
        .setMessage(tr("J’accepte explicitement la perte de données locales même en l’absence de sauvegarde récente ou vérifiée. L’autorisation est à usage unique et disparaît si le processus s’arrête.",
          "I explicitly accept losing local data even without a recent or verified backup. Authorization is single-use and disappears if the process stops."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(tr("J’accepte ce risque", "I accept this risk")) { _, _ -> authenticate(Action.ERASE) }
        .show()
    }
    button(tr("Désarmer", "Disarm")) { VaultBridgeUserState.revokeEmergency(); render() }
    button(tr("Fermer", "Close")) { finish() }
    setContentView(android.widget.ScrollView(this).apply { addView(content) })
  }

  @Suppress("DEPRECATION")
  private fun authenticate(action: Action) {
    val manager = getSystemService(KeyguardManager::class.java) ?: return
    if (!manager.isDeviceSecure) return
    val intent = manager.createConfirmDeviceCredentialIntent(
      tr("Autorisation locale", "Local authorization"), tr("Confirmer avec le verrouillage Android", "Confirm using Android screen lock")) ?: return
    pending = action
    startActivityForResult(intent, 71)
  }

  @Deprecated("Android credential result, min SDK 26")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    val action = pending
    pending = null
    if (requestCode != 71 || resultCode != RESULT_OK || action == null) return
    if (runCatching { VaultBridgeUserState.trustedPartnerUid(this) }.isFailure) { finish(); return }
    when (action) {
      Action.EXPORT -> VaultBridgeUserState.setExportAllowed(this, true)
      Action.ERASE -> VaultBridgeUserState.armEmergency(this)
    }
    render()
  }
}
