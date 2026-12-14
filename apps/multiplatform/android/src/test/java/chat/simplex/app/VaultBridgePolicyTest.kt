package chat.simplex.app

import chat.simplex.app.vaultbridge.FreshExportAdmission
import chat.simplex.app.vaultbridge.LocalEmergencyArm
import chat.simplex.app.vaultbridge.VaultBridgeGates
import org.junit.Assert.*
import org.junit.Test

class VaultBridgePolicyTest {
  @Test fun gatesStayClosed() {
    assertFalse(VaultBridgeGates.EXPORT_READY)
    assertFalse(VaultBridgeGates.ERASE_READY)
  }

  @Test fun everyExportPreconditionRequired() {
    for (mask in 0..63) {
      val flags = (0..5).map { mask and (1 shl it) != 0 }
      assertEquals(mask == 63, FreshExportAdmission.allowed(flags[0], flags[1], flags[2], flags[3], flags[4], flags[5]))
    }
  }

  @Test fun emergencyArmExpiresConsumesAndFailsClosedOnRollbackOrProcessRestart() {
    var now = 100L
    val arm = LocalEmergencyArm { now }
    assertFalse(arm.consume())
    arm.arm(); assertTrue(arm.consume()); assertFalse(arm.consume())
    arm.arm(); now += 600_000L; assertFalse(arm.consume())
    arm.arm(); now--; assertFalse(arm.consume())
    arm.arm(); arm.revoke(); assertFalse(arm.consume())
    arm.arm(); assertFalse(LocalEmergencyArm { now }.consume())
  }
}
