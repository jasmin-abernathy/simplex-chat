#!/usr/bin/env python3
"""Regression check: Verger messaging's static palette remains restrained and legible."""
import re
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[3]
palette_file = root / "apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/ui/theme/Theme.kt"
app_file = root / "apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/App.kt"
code = palette_file.read_text(encoding="utf-8")


def luminance(hex_value):
    rgb = [int(hex_value[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    linear = [x / 12.92 if x <= 0.04045 else ((x + .055) / 1.055) ** 2.4 for x in rgb]
    return sum(x * w for x, w in zip(linear, (.2126, .7152, .0722)))


def contrast(a, b):
    x, y = sorted((luminance(a), luminance(b)))
    return (y + .05) / (x + .05)


def value(body, name):
    match = re.search(r"\b" + re.escape(name) + r"\s*=\s*(Color\.White|Color\(0xFF([A-Fa-f0-9]{6})\))", body)
    if not match:
        raise AssertionError(f"Color {name} not explicitly defined")
    return "FFFFFF" if match.group(1) == "Color.White" else match.group(2)


for variant, method in (("Light", "lightColors"), ("Dark", "darkColors")):
    start = f"val Verger{variant}ColorPalette = {method}("
    section = code.split(start, 1)[1].split("\n)", 1)[0]
    for foreground, background in (
        ("onPrimary", "primary"), ("onSecondary", "secondary"),
        ("onBackground", "background"), ("onSurface", "surface"),
    ):
        ratio = contrast(value(section, foreground), value(section, background))
        if ratio < 4.5:
            raise AssertionError(f"{variant}: {foreground}/{background} contrast {ratio:.2f} < 4.5")
        print(f"{variant} {foreground}/{background}: {ratio:.2f}:1")
    if f"val Verger{variant}AppColors = AppColors(" not in code:
        raise AssertionError(f"Missing Verger {variant} message bubble palette")

app = app_file.read_text(encoding="utf-8")
if "SimpleXTheme(vergerTheme = vergerGroupOnly, vergerAccent = vergerAccent)" not in app:
    raise AssertionError("Verger palette not scoped to the association messaging")
if "LocalVergerVisuals provides vergerTheme" not in code:
    raise AssertionError("Verger palette may be overridden by nested chat themes")
print("Verger common restrained palettes: OK")

bridge_file = root / "apps/multiplatform/android/src/main/java/chat/simplex/app/VergerActivity.kt"
bridge_code = bridge_file.read_text(encoding="utf-8")
if '"text/plain"' not in bridge_code or 'window.VergerNative' in bridge_code:
    raise AssertionError("Missing secure Android text/plain export for verification proof")
if 'MediaStore.Downloads.EXTERNAL_CONTENT_URI' not in bridge_code or 'Environment.DIRECTORY_DOWNLOADS' not in bridge_code:
    raise AssertionError("Domain proof must use Android Downloads without a file picker on Android 10+")
if 'Build.VERSION.SDK_INT < Build.VERSION_CODES.Q' not in bridge_code:
    raise AssertionError("Older Android must retain a document picker fallback")
print("Verger domain verification file saves to Downloads directly on Android 10+: OK")

# Chat access is verified against the server; untrusted Intents cannot assign a president role.
main_activity = (root / "apps/multiplatform/android/src/main/java/chat/simplex/app/MainActivity.kt").read_text(encoding="utf-8")
bridge = bridge_code
chat_auth = (root / "apps/multiplatform/android/src/main/java/chat/simplex/app/VergerChatAuthorization.kt").read_text(encoding="utf-8")
group_view = (root / "apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/App.kt").read_text(encoding="utf-8")
assert 'vergerCanCreateGroup = grant.canCreateGroup && link.value == null' in main_activity
assert 'val canCreate = role == "administrator" && registry.optBoolean("canCreate") && link == null' in bridge
assert 'VergerMessagingApi.request(token, "POST", "/reserve"' in bridge
assert 'VergerMessagingApi.request(grant.token, "PUT"' in main_activity
assert 'selected !in otherGroups' in main_activity
assert 'VergerChatAuthorization.consume()' in main_activity
assert 'fun openChat(token: String, organizationId: String, accentColor: String)' in bridge
assert 'https://app.lepotager.org/verger-api/api/v1/session' in bridge
assert 'role == "administrator"' in bridge
assert 'finish()\n  }\n\n  private fun saveVerificationProof' not in bridge
assert 'AddGroupView(' in group_view and 'onGroupCreated = onGroupSelected' in group_view
assert 'VergerGroupPolicy.mayCreateNewGroup(canCreateGroup, previousGroupId, owned.size)' in group_view
assert 'LocalVergerPreviousGroupId provides previousGroup' in main_activity
assert 'getSharedPreferences("verger-group", MODE_PRIVATE)' in main_activity
assert 'groupPrefs.getLong(groupPreferenceKey(), -1)' in main_activity
assert 'previousGroup == null || previousGroup == selected' in main_activity
assert 'canRecoverExisting' in bridge
assert 'recoverExisting", grant.canRecoverExisting' in main_activity
assert 'LocalVergerGroupInvitation.current' in group_view
assert 'VergerGroupPolicy.mayBindGroup(info.groupId, previousGroupId, otherIds,' in group_view
assert 'apiPrepareGroup(null, plan.connLink' in group_view
assert 'apiConnectPreparedGroup(null, info.groupId, incognito, msg = null)' in group_view
assert 'VergerGroupPolicy.maySendPreparedJoin(prepared != null, prepared?.connLinkStartedConnection == true)' in group_view
assert 'val group = allGroups.firstOrNull' in group_view
assert 'group.groupInfo.membership.memberPending' in group_view
assert 'group.groupInfo.membership.memberCurrent && group.groupInfo.membership.memberActive' in group_view
# Both automatic and manual entry must load the stored conversation through
# the normal SimpleX path; a direct chatId assignment bypasses message loading.
closed_group_view = group_view.split('private fun VergerClosedGroupList(', 1)[1]
assert 'openGroupChat(null, groupId)' in closed_group_view
assert 'chatModel.chatId.value = group.id' not in closed_group_view
assert re.search(r'LaunchedEffect\(groupId, userId, canOpenHistory, chatModel\.chatRunning\.value, historyAttempt\)', closed_group_view)
assert 'historyAttempt++' in closed_group_view
assert 'if (chatModel.chatId.value == group.id)' in closed_group_view
assert 'enabled = !openingHistory && chatModel.chatRunning.value == true' in closed_group_view
# Check the actual upstream loader chain rather than assuming openGroupChat
# means loading messages.
nav = (root / "apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views/chatlist/ChatListNavLinkView.kt").read_text(encoding="utf-8")
loader = (root / "apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views/chat/ChatItemsLoader.kt").read_text(encoding="utf-8")
assert 'openGroupChat(rhId: Long?, groupId: Long) = openChat(secondaryChatsCtx = null, rhId, ChatType.Group, groupId)' in nav
assert 'ChatPagination.Initial(ChatPagination.INITIAL_COUNT)' in nav
assert 'controller.apiGetChat(' in loader
assert 'chatsCtx.chatItems.replaceAll(chat.chatItems)' in loader
print('Verger: authorized group opening loads the local message history through SimpleX: OK')
assert 'groupId.' in main_activity
print('Verger: chat navigation retains activity; server role authorizes president group creation: OK')

assert 'vergerPalette(theme.colors.isLight, vergerAccent)' in code
assert 'vergerPalette(theme.colors.isLight, LocalVergerAccent.current)' in code
assert 'vergerAccent = associationAccent' in main_activity
assert 'fun openChat(token: String, organizationId: String, accentColor: String)' in bridge
print('Verger: association accent reaches native chat, including nested conversation themes: OK')

# The unread indicator is read-only and scoped to the authorized group.
assert 'fun setUnreadContext(token: String, organizationId: String)' in bridge
assert 'VergerWebPolicy.isDocument(webView.url)' in bridge
assert 'VergerUnreadBadge.matches(expectedHash, storedHash)' in bridge
assert 'chat?.chatStats?.unreadCount' in bridge
assert 'unreadHandler.removeCallbacks(unreadTick)' in bridge
assert 'resetUnreadAuthorization()' in bridge
print('Verger: unread badge uses the canonical group and clears when the session changes: OK')

# Remembered sessions stay inside the packaged main frame and Android Keystore.
assert 'WebViewFeature.WEB_MESSAGE_LISTENER' in bridge
assert 'WebViewCompat.addWebMessageListener(this, "VergerSessionStore"' in bridge
assert '!isMainFrame || origin.scheme != "https"' in bridge
assert 'VergerWebPolicy.isDocument(view.url)' in bridge
remembered_session = (root / "apps/multiplatform/android/src/main/java/chat/simplex/app/VergerRememberedSession.kt").read_text(encoding="utf-8")
assert 'context.noBackupFilesDir' in remembered_session
assert 'AES/GCM/NoPadding' in remembered_session
assert 'AndroidKeyStore' in remembered_session
assert 'ks.deleteEntry(alias)' in remembered_session
print('Verger: opt-in session storage is encrypted and origin-restricted: OK')

# Verger's verified header image must remain independent of the compact group profile.
assert 'val sourceLogo = decodeAssociationLogo(logoDataUrl)' in bridge
assert 'val headerLogo = sourceLogo?.asImageBitmap()' in bridge
assert 'inScaled = false' in bridge and 'inSampleSize = 1' in bridge
assert 'inPreferredConfig = Bitmap.Config.ARGB_8888' in bridge
assert 'headerLogo: ImageBitmap? = null' in chat_auth
assert 'val logo = sourceLogo?.let(::groupLogo)' in bridge
assert 'LocalVergerHeaderLogo provides boundGroup.value?.let' in main_activity
views_dir = root / 'apps/multiplatform/common/src/commonMain/kotlin/chat/simplex/common/views'
image_helper = (views_dir / 'helpers/ChatInfoImage.kt').read_text(encoding='utf-8')
assert 'it.first == chatInfo.groupInfo.groupId' in image_helper
assert 'filterQuality = FilterQuality.High' in image_helper
for filename in ('chat/ChatView.kt', 'chat/group/GroupChatInfoView.kt'):
    assert 'useAssociationLogo = true' in (views_dir / filename).read_text(encoding='utf-8')
print('Verger: conversation and details render the verified association logo independently of the group thumbnail: OK')

# The bottom navigation is the only persistent messaging shortcut. Keep unread counts
# delivered to the verified WebView, rather than tied to the removed native banner.
assert 'layout.addView(chatHeader' not in bridge
assert 'private lateinit var chatButton' not in bridge
assert 'private lateinit var unreadBadge' not in bridge
assert 'window.VergerUnreadCount && window.VergerUnreadCount(' in bridge
assert 'if (count == lastUnreadCount) return' in bridge
assert 'fun openChat(token: String, organizationId: String, accentColor: String)' in bridge
print('Verger: no redundant native banner; verified WebView unread callback remains: OK')

# Direct return to the already authenticated tools, no reload or group re-creation.
assert 'androidx.activity.compose.BackHandler { finish() }' in main_activity
assert 'LocalVergerExitMessaging provides { finish() }' in main_activity
assert 'if (chatGrant != null) {\n      finish()\n      return' in main_activity
assert 'BackHandler(onBack = exitMessaging ?: onBackClicked)' in (views_dir / 'chat/ChatView.kt').read_text(encoding='utf-8')
assert 'returnHomeFromMessaging = true' in bridge
assert 'if (returnHomeFromMessaging)' in bridge
assert 'VergerWebPolicy.isDocument(webView.url)' in bridge
assert 'window.VergerReturnHome()' in bridge
assert 'VergerAssociationImage(it, size = 40.dp)' in main_activity
assert 'bitmap = logo' in image_helper
assert 'val LocalVergerHeaderLogo = compositionLocalOf<Pair<Long, ImageBitmap>?>' in group_view
print('Verger: return to the existing dashboard and full-resolution in-memory logo: OK')
