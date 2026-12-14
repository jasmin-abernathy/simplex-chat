package chat.simplex.app.vaultbridge

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import chat.simplex.app.BuildConfig

internal object VaultBridgeUserState {
  private val arm = LocalEmergencyArm(SystemClock::elapsedRealtime)
  private const val PREFS = "vault_cooperation_v1"
  private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun exportAllowed(context: Context) = VaultBridgeGates.EXPORT_READY &&
      prefs(context).getBoolean("export_opt_in", false) &&
      !prefs(context).getBoolean("erase_intent", false)

  fun setExportAllowed(context: Context, enabled: Boolean) {
    check(!enabled || VaultBridgeGates.EXPORT_READY && !prefs(context).getBoolean("erase_intent", false))
    check(prefs(context).edit().putBoolean("export_opt_in", enabled).commit())
  }

  fun armEmergency(context: Context) {
    check(VaultBridgeGates.EXPORT_READY && VaultBridgeGates.ERASE_READY)
    // A new, explicitly authenticated arm can reset a refused/interrupted local intention.
    check(prefs(context).edit().remove("erase_intent").commit())
    arm.arm()
  }

  fun revokeEmergency() = arm.revoke()
  fun emergencyActive(context: Context) = VaultBridgeGates.ERASE_READY &&
      !prefs(context).getBoolean("erase_intent", false) && arm.active()

  /** Fail closed on write failure; the one-shot authorization has already been consumed. */
  fun consumeEmergency(context: Context): Boolean {
    if (!emergencyActive(context) || !arm.consume()) return false
    return prefs(context).edit().putBoolean("erase_intent", true)
      .putBoolean("export_opt_in", false).commit()
  }

  fun trustedPartnerUid(context: Context): Int {
    val partner = if (BuildConfig.DEBUG) "org.lepotager.resiliencevault.debug" else "org.lepotager.resiliencevault"
    val pm = context.packageManager
    check(pm.checkSignatures(context.packageName, partner) == PackageManager.SIGNATURE_MATCH)
    val uid = pm.getApplicationInfo(partner, 0).uid
    check(uid != android.os.Process.myUid() && pm.getPackagesForUid(uid)?.toSet() == setOf(partner))
    return uid
  }
}
