package chat.simplex.app

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** All calls use the fixed trusted Verger API, with redirects disabled. */
internal object VergerMessagingApi {
  private const val base = "https://app.lepotager.org/verger-api/api/v1/messaging/group"
  fun request(token: String, method: String = "GET", suffix: String = "", body: JSONObject? = null): JSONObject {
    val connection = URL(base + suffix).openConnection() as HttpURLConnection
    try {
      connection.requestMethod = method
      connection.connectTimeout = 8000
      connection.readTimeout = 8000
      connection.instanceFollowRedirects = false
      connection.setRequestProperty("Authorization", "Bearer $token")
      connection.setRequestProperty("Accept", "application/json")
      if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
      }
      val status = connection.responseCode
      if (status !in 200..299) {
        if (status == 403) throw IllegalStateException("Votre accès à la messagerie est désactivé ou votre compte doit être activé.")
        if (status == 409) throw IllegalStateException("Un groupe est déjà réservé. Retrouvez le groupe existant.")
        if (status == 401) throw IllegalStateException("Reconnectez-vous à Verger.")
        throw IllegalStateException("Le service de messagerie est indisponible (HTTP $status).")
      }
      return connection.inputStream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
    } finally { connection.disconnect() }
  }
}
