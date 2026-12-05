package chat.simplex.app

import chat.simplex.common.VergerGroupPolicy
import org.junit.Assert.*
import org.junit.Test

class VergerGroupPolicyTest {
  @Test fun unreadBadgeIsScopedToVerifiedGroupAndClearsWhenRead() {
    val association = VergerUnreadBadge.linkHash("https://simplex.chat/g#association")
    val other = VergerUnreadBadge.linkHash("https://simplex.chat/g#other")
    assertEquals(7, VergerUnreadBadge.count(association, association, true, 7))
    assertEquals(0, VergerUnreadBadge.count(association, association, true, 0))
    assertEquals(0, VergerUnreadBadge.count(association, association, true, -1))
    assertEquals(0, VergerUnreadBadge.count(association, other, true, 7))
    assertEquals(0, VergerUnreadBadge.count(null, association, true, 7))
    assertEquals(0, VergerUnreadBadge.count(null, null, true, 7))
    assertEquals(0, VergerUnreadBadge.count(association, association, false, 7))
    assertEquals("", VergerUnreadBadge.label(0))
    assertEquals("1", VergerUnreadBadge.label(1))
    assertEquals("99", VergerUnreadBadge.label(99))
    assertEquals("99+", VergerUnreadBadge.label(100))
  }

  @Test fun updateKeepsOriginalGroupInsteadOfCreatingAnother() {
    assertFalse(VergerGroupPolicy.mayCreateNewGroup(true, 42L, 0))
    assertFalse(VergerGroupPolicy.mayCreateNewGroup(true, null, 1))
    assertFalse(VergerGroupPolicy.mayCreateNewGroup(false, null, 0))
    assertTrue(VergerGroupPolicy.mayCreateNewGroup(true, null, 0))
  }

  @Test fun preparedGroupCanBeRecoveredBeforeAdmission() {
    assertTrue(VergerGroupPolicy.mayBindGroup(42L, null, emptySet(), false, true))
    assertTrue(VergerGroupPolicy.mayBindGroup(42L, 42L, emptySet(), false, true))
    assertTrue(VergerGroupPolicy.mayBindGroup(42L, null, emptySet(), true, false))
    assertFalse(VergerGroupPolicy.mayBindGroup(42L, null, setOf(42L), true, true))
    assertFalse(VergerGroupPolicy.mayBindGroup(42L, 43L, emptySet(), true, true))
    assertFalse(VergerGroupPolicy.mayBindGroup(42L, null, emptySet(), false, false))
    assertTrue(VergerGroupPolicy.maySendPreparedJoin(true, false))
    assertFalse(VergerGroupPolicy.maySendPreparedJoin(true, true))
    assertFalse(VergerGroupPolicy.maySendPreparedJoin(false, false))
  }

  @Test fun acceptsHistoricalGroupLinksButNotPersonalContacts() {
    val base = "https://simplex.chat/contact#/?v=2-7&smp=smp%3A%2F%2Fexample.test%2Fqueue"
    val group = base + "&data=%7B%22groupLinkId%22%3A%22existing-group-id%22%7D"
    assertTrue(VergerGroupPolicy.isGroupInvitation(group))
    assertFalse(VergerGroupPolicy.isGroupInvitation(base))
    assertFalse(VergerGroupPolicy.isGroupInvitation(group.replace("groupLinkId", "otherId")))
    assertFalse(VergerGroupPolicy.isGroupInvitation(group.replace("simplex.chat", "evil.test")))
    assertFalse(VergerGroupPolicy.isGroupInvitation(group + "&data=%7B%7D"))
  }

  @Test fun acceptsPrivateGroupInvitationsOnly() {
    assertTrue(VergerGroupPolicy.isGroupInvitation("https://simplex.chat/g#private-test"))
    assertTrue(VergerGroupPolicy.isGroupInvitation("https://smp4.simplex.im/g#private-test"))
    assertTrue(VergerGroupPolicy.isGroupInvitation("https://smp1.simplexonflux.com/g#private-test"))
    assertTrue(VergerGroupPolicy.isGroupInvitation("simplex:/g#private-test"))
    for (value in listOf(null, "", "https://simplex.chat/contact#x", "https://simplex.chat/a#x",
      "https://simplex.chat/g", "http://simplex.chat/g#x", "https://evil.test/g#x",
      "https://smpabc.simplex.im/g#x", "https://smp4.simplex.im/contact#x",
      "https://simplex.chat.evil.test/g#x", "https://user@simplex.chat/g#x",
      "javascript:alert(1)", "https://simplex.chat/g#x\n")) {
      assertFalse(value, VergerGroupPolicy.isGroupInvitation(value))
    }
  }
}
