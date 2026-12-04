package chat.simplex.common

import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Validates group invitation links, not member authorization.
 * Group membership and invitation rights remain enforced by SimpleX. */
object VergerGroupPolicy {
  // A stored binding or recoverable owner group is evidence of an existing discussion.
  fun mayCreateNewGroup(authorized: Boolean, previousGroupId: Long?, ownerGroupCount: Int): Boolean =
    authorized && previousGroupId == null && ownerGroupCount == 0

  // A prepared discussion is a real, persistent local group, even before its
  // membership is active. Only bind groups resolved from the canonical invitation.
  fun mayBindGroup(id: Long, previousId: Long?, otherIds: Set<Long>, currentOrPending: Boolean, prepared: Boolean): Boolean =
    id > 0 && id !in otherIds && (previousId == null || previousId == id) && (currentOrPending || prepared)

  // Once SimpleX has started the connection, poll for admission instead of
  // submitting duplicate join requests.
  fun maySendPreparedJoin(prepared: Boolean, started: Boolean): Boolean = prepared && !started

  fun isGroupInvitation(value: String?): Boolean = try {
    val raw = value ?: ""
    if (raw.isEmpty() || raw.length > 16384 || raw.any { it.isWhitespace() || it.code < 0x20 }) false
    else {
      val uri = URI(raw)
      val validScheme = when (uri.scheme?.lowercase()) {
        "https" -> {
          val host = uri.host?.lowercase() ?: ""
          val trusted = host == "simplex.chat" ||
            Regex("smp[0-9]+\\.simplex\\.im").matches(host) ||
            Regex("smp[0-9]+\\.simplexonflux\\.com").matches(host)
          trusted && uri.port == -1 && uri.userInfo == null
        }
        "simplex" -> uri.host.isNullOrEmpty() && uri.userInfo == null
        else -> false
      }
      validScheme && !uri.rawFragment.isNullOrBlank() && when (uri.path) {
        "/g", "/g/" -> true
        "/contact", "/contact/" -> {
          val fragment = uri.rawFragment.removePrefix("/?").removePrefix("?")
          val pairs = fragment.split("&").map { part ->
            val name = URLDecoder.decode(part.substringBefore("="), "UTF-8")
            val content = URLDecoder.decode(part.substringAfter("=", ""), "UTF-8")
            name to content
          }
          val data = pairs.filter { it.first == "data" }.singleOrNull()?.second
          if (data == null || pairs.none { it.first == "smp" && it.second.isNotBlank() } ||
              pairs.none { it.first == "v" && it.second.isNotBlank() }) false
          else {
            val id = Json.parseToJsonElement(data).jsonObject["groupLinkId"]?.jsonPrimitive?.contentOrNull
            id != null && Regex("[A-Za-z0-9_=-]{8,256}").matches(id)
          }
        }
        else -> false
      }
    }
  } catch (_: Exception) { false }
}
