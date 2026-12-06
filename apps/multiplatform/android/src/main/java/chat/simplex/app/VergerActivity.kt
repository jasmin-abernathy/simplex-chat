package chat.simplex.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import chat.simplex.app.model.NtfManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.Base64
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.graphics.asImageBitmap
import chat.simplex.common.platform.resizeImageToStrSize
import android.content.res.ColorStateList
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import java.util.UUID
import chat.simplex.common.VergerGroupPolicy
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import chat.simplex.common.model.ChatModel
import chat.simplex.common.model.ChatInfo

/** Business tools and SimpleX share one application, process and task. */
class VergerActivity : FragmentActivity() {
  private lateinit var webView: WebView
  private lateinit var chatButton: Button
  private lateinit var unreadBadge: TextView
  private data class UnreadContext(val token: String, val organizationId: String)
  private var unreadContext: UnreadContext? = null
  private var unreadAuthorizedHash: String? = null
  private var unreadEpoch = 0L
  private var unreadVerifying = false
  private var unreadNextCheck = 0L
  private var unreadResumed = false
  private var lastUnreadCount = -1
  private val unreadHandler = Handler(Looper.getMainLooper())
  private val unreadTick = object : Runnable {
    override fun run() {
      if (!unreadResumed || isFinishing || isDestroyed) return
      refreshUnreadIndicator()
      unreadHandler.postDelayed(this, 1000L)
    }
  }
  private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
  private val preferences by lazy { getSharedPreferences("verger-web", MODE_PRIVATE) }
  private var uploadCallback: ValueCallback<Array<Uri>>? = null
  private var pendingSave: ByteArray? = null

  private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    uploadCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
    uploadCallback = null
  }

  private val savePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val bytes = pendingSave
    pendingSave = null
    if (result.resultCode == Activity.RESULT_OK && bytes != null && result.data?.data != null) {
      try {
        val saved = contentResolver.openOutputStream(result.data!!.data!!, "w")
        if (saved == null) throw IllegalStateException("Le fichier n’a pas pu être créé")
        saved.use { it.write(bytes) }
        Toast.makeText(this, "Fichier enregistré", Toast.LENGTH_SHORT).show()
      } catch (error: Exception) {
        Toast.makeText(this, "Échec de la sauvegarde : " + (error.message ?: "erreur inconnue"), Toast.LENGTH_LONG).show()
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val layout = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setBackgroundColor(Color.rgb(247, 248, 246))
    }
    ViewCompat.setOnApplyWindowInsetsListener(layout) { view, insets ->
      val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
      view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
      insets
    }
    chatButton = Button(this).apply {
      text = "Messagerie de l’association"
      isAllCaps = false
      setTextColor(Color.WHITE)
      backgroundTintList = ColorStateList.valueOf(Color.rgb(49, 92, 73))
      minHeight = (48 * resources.displayMetrics.density).toInt()
      setOnClickListener {
        if (::webView.isInitialized) {
          webView.evaluateJavascript(
            "(function(){var b=document.querySelector('[data-action=\\\"open-embedded-chat\\\"]')||document.querySelector('[data-view=\\\"chat\\\"]');if(b)b.click();})();",
            null
          )
        }
      }
    }
    unreadBadge = TextView(this).apply {
      setTextColor(Color.WHITE)
      textSize = 12f
      gravity = Gravity.CENTER
      setTypeface(typeface, android.graphics.Typeface.BOLD)
      minWidth = dp(24)
      minHeight = dp(24)
      setPadding(dp(6), dp(2), dp(6), dp(2))
      background = GradientDrawable().apply {
        setColor(Color.rgb(173, 36, 54))
        cornerRadius = dp(20).toFloat()
      }
      visibility = View.GONE
      isClickable = false
      isFocusable = false
      importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val chatHeader = FrameLayout(this).apply {
      addView(chatButton, FrameLayout.LayoutParams(-1, -2))
      addView(unreadBadge, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
        marginEnd = dp(12)
      })
    }
    layout.addView(chatHeader, LinearLayout.LayoutParams(-1, -2))
    val loader = WebViewAssetLoader.Builder()
      .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
      .build()
    webView = WebView(this).apply {
      settings.javaScriptEnabled = true
      settings.domStorageEnabled = true
      settings.allowFileAccess = false
      // L’import est explicitement autorisé uniquement après sélection via le fournisseur Android.
      settings.allowContentAccess = true
      settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
      settings.javaScriptCanOpenWindowsAutomatically = false
      settings.setSupportMultipleWindows(false)
      addJavascriptInterface(NavigationBridge(), "VergerNative")
      // Unlike a global JavascriptInterface, this channel is restricted to the
      // bundled origin and explicitly rejects subframes. No old-WebView fallback
      // that exposes a saved credential to arbitrary documents.
      if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        val sessionStore = VergerRememberedSession(this@VergerActivity)
        WebViewCompat.addWebMessageListener(this, "VergerSessionStore",
          setOf("https://appassets.androidplatform.net")) { view, message, origin, isMainFrame, reply ->
          if (!isMainFrame || origin.scheme != "https" || origin.host != "appassets.androidplatform.net" ||
              origin.port !in setOf(-1, 443) || !VergerWebPolicy.isDocument(view.url)) return@addWebMessageListener
          val raw = message.data ?: return@addWebMessageListener
          if (raw.length > 1024) return@addWebMessageListener
          val request = runCatching { JSONObject(raw) }.getOrNull() ?: return@addWebMessageListener
          val id = request.optString("id")
          if (!Regex("^[0-9]{1,16}$").matches(id)) return@addWebMessageListener
          val result = JSONObject().put("id", id)
          try {
            when (request.optString("operation")) {
              "read" -> result.put("ok", true).put("token", sessionStore.read()?.token.orEmpty())
              "save" -> result.put("ok", sessionStore.save(
                RememberedSession(request.optString("token"), request.optLong("expiry", 0L))))
              "clear" -> result.put("ok", sessionStore.clear())
              else -> result.put("ok", false)
            }
          } catch (_: Exception) {
            result.put("ok", false)
          }
          reply.postMessage(result.toString())
        }
      }
      webChromeClient = object : WebChromeClient() {
        override fun onShowFileChooser(webView: WebView?, filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: FileChooserParams?): Boolean {
          if (!VergerWebPolicy.isDocument(this@VergerActivity.webView.url)) {
            filePathCallback?.onReceiveValue(null)
            return true
          }
          uploadCallback?.onReceiveValue(null)
          uploadCallback = filePathCallback
          try {
            val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
              addCategory(Intent.CATEGORY_OPENABLE)
              type = "application/json"
            }
            filePicker.launch(intent)
          } catch (error: ActivityNotFoundException) {
            uploadCallback?.onReceiveValue(null)
            uploadCallback = null
            Toast.makeText(this@VergerActivity, "Aucun sélecteur de fichiers disponible", Toast.LENGTH_LONG).show()
          }
          return true
        }
      }
      webViewClient = object : WebViewClientCompat() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
          if (VergerWebPolicy.isDocument(request.url.toString())) return false
          if (request.isForMainFrame && request.url.scheme in listOf("https", "http")) {
            try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
            catch (_: ActivityNotFoundException) { Toast.makeText(this@VergerActivity, "Navigateur indisponible", Toast.LENGTH_LONG).show() }
          }
          return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
          val response = loader.shouldInterceptRequest(request.url)
          if (response != null) {
            response.responseHeaders = mapOf(
              "Content-Security-Policy" to "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self' https: wss:; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'",
              "Referrer-Policy" to "no-referrer",
              "X-Content-Type-Options" to "nosniff"
            )
            return response
          }
          // Never fall back to the network for an absent packaged asset.
          if (request.url.host == "appassets.androidplatform.net") {
            return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(byteArrayOf()))
          }
          return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
          // A new document must establish its own active session.
          setUnreadContextInternal("", "")
        }

        override fun onPageFinished(view: WebView, url: String) {
          if (VergerWebPolicy.isDocument(url)) preferences.edit().putString("document", url).apply()
        }
      }
    }
    layout.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(layout)
    onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
      override fun handleOnBackPressed() {
        if (!VergerWebPolicy.isDocument(webView.url)) {
          moveTaskToBack(true)
          return
        }
        webView.evaluateJavascript("typeof window.VergerBack === 'function' && window.VergerBack()") { handled ->
          if (handled != "true" && !isFinishing && !isDestroyed) moveTaskToBack(true)
        }
      }
    })
    val saved = preferences.getString("document", null)
    webView.loadUrl(if (VergerWebPolicy.isDocument(saved)) saved!! else VergerWebPolicy.HOME)
    VergerUpdates.check(this)
  }

  private fun setUnreadContextInternal(token: String, organizationId: String) {
    val context = if (Regex("^[A-Za-z0-9_-]{30,180}$").matches(token) &&
      Regex("^[0-9a-fA-F-]{36}$").matches(organizationId)) UnreadContext(token, organizationId) else null
    if (context == unreadContext) return
    unreadContext = context
    resetUnreadAuthorization()
    if (unreadResumed) refreshUnreadIndicator()
  }

  private fun resetUnreadAuthorization() {
    unreadEpoch++
    unreadAuthorizedHash = null
    unreadVerifying = false
    unreadNextCheck = 0
    lastUnreadCount = -1
    showUnreadCount(0)
  }

  private fun showUnreadCount(count: Int) {
    if (!::unreadBadge.isInitialized || !::chatButton.isInitialized || count == lastUnreadCount) return
    lastUnreadCount = count
    unreadBadge.text = VergerUnreadBadge.label(count)
    unreadBadge.visibility = if (count > 0) View.VISIBLE else View.GONE
    chatButton.contentDescription = if (count > 0)
      "Messagerie de l’association, " + (if (count == 1) "1 message non lu" else "$count messages non lus")
    else "Messagerie de l’association"
    val inset = dp(if (count > 0) 48 else 12)
    chatButton.setPaddingRelative(inset, chatButton.paddingTop, inset, chatButton.paddingBottom)
    val context = unreadContext
    if (context != null && ::webView.isInitialized && VergerWebPolicy.isDocument(webView.url)) {
      webView.evaluateJavascript("window.VergerUnreadCount && window.VergerUnreadCount(" +
        JSONObject.quote(context.organizationId) + "," + count + ");", null)
    }
  }

  private fun refreshUnreadIndicator() {
    val context = unreadContext
    if (!unreadResumed || context == null || !::webView.isInitialized || !VergerWebPolicy.isDocument(webView.url)) {
      showUnreadCount(0)
      return
    }
    if (!unreadVerifying && SystemClock.elapsedRealtime() >= unreadNextCheck) {
      unreadVerifying = true
      val epoch = unreadEpoch
      Thread {
        // Read-only authorization: never reserve a group just to show a badge.
        val hash = runCatching { authorizedUnreadHash(context) }.getOrNull()
        runOnUiThread {
          if (isFinishing || isDestroyed || !unreadResumed || epoch != unreadEpoch || context != unreadContext) return@runOnUiThread
          unreadAuthorizedHash = hash
          unreadVerifying = false
          unreadNextCheck = SystemClock.elapsedRealtime() + if (hash == null) 15000L else 60000L
          refreshUnreadIndicator()
        }
      }.start()
    }
    // Read the engine's actual per-chat unread count, on the main thread.
    // The verified canonical link hash prevents another association's count leaking.
    val groupPrefs = getSharedPreferences("verger-group", MODE_PRIVATE)
    val key = "groupId." + context.organizationId
    val id = groupPrefs.getLong(key, -1L)
    val expectedHash = unreadAuthorizedHash
    val storedHash = groupPrefs.getString(key + ".linkHash", null)
    if (id <= 0 || !VergerUnreadBadge.matches(expectedHash, storedHash) || ChatModel.currentUser.value == null) {
      showUnreadCount(0)
      return
    }
    val chat = ChatModel.getGroupChat(id)
    val info = (chat?.chatInfo as? ChatInfo.Group)?.groupInfo
    val active = info != null && info.membership.memberCurrent && info.membership.memberActive
    showUnreadCount(VergerUnreadBadge.count(expectedHash, storedHash, active, chat?.chatStats?.unreadCount ?: 0))
  }

  private fun authorizedUnreadHash(context: UnreadContext): String? {
    val request = URL("https://app.lepotager.org/verger-api/api/v1/session").openConnection() as HttpURLConnection
    try {
      request.requestMethod = "GET"
      request.connectTimeout = 8000
      request.readTimeout = 8000
      request.instanceFollowRedirects = false
      request.setRequestProperty("Authorization", "Bearer " + context.token)
      request.setRequestProperty("Accept", "application/json")
      if (request.responseCode != 200) return null
      val json = JSONObject(request.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
      val account = json.optJSONObject("account") ?: return null
      if (!account.optBoolean("active") || account.optBoolean("needsPassword") ||
        account.optString("organizationId") != context.organizationId) return null
      val registry = VergerMessagingApi.request(context.token)
      if (registry.optString("state") != "ready" || registry.isNull("link")) return null
      val link = registry.optString("link")
      if (!VergerGroupPolicy.isGroupInvitation(link)) return null
      return VergerUnreadBadge.linkHash(link)
    } finally { request.disconnect() }
  }

  private fun openChat(token: String, organizationId: String, accentColor: String) {
    if (isFinishing || isDestroyed) return
    if (!Regex("^[A-Za-z0-9_-]{30,180}$").matches(token) ||
        !Regex("^[0-9a-fA-F-]{36}$").matches(organizationId)) {
      Toast.makeText(this, "Authentification Verger nécessaire", Toast.LENGTH_LONG).show()
      return
    }
    // No untrusted role flag: the server verifies the account and its organization.
    Thread {
      var request: HttpURLConnection? = null
      try {
        request = (URL("https://app.lepotager.org/verger-api/api/v1/session").openConnection() as HttpURLConnection).apply {
          requestMethod = "GET"
          connectTimeout = 8000
          readTimeout = 8000
          instanceFollowRedirects = false
          setRequestProperty("Authorization", "Bearer $token")
          setRequestProperty("Accept", "application/json")
        }
        if (request.responseCode != 200) throw IllegalStateException("Session expirée : reconnectez-vous à Verger")
        val json = JSONObject(request.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        val account = json.optJSONObject("account") ?: throw IllegalStateException("Compte non reconnu")
        val role = account.optString("role")
        if (account.optString("organizationId") != organizationId ||
            !account.optBoolean("active") ||
            role !in setOf("administrator", "facilitator", "member", "reader")) {
          throw IllegalStateException("Ce compte n'est pas autorisé pour cette association")
        }
        val organization = json.optJSONObject("organization")
        val logoDataUrl = organization?.optString("logoDataUrl").orEmpty()
        val sourceLogo = decodeAssociationLogo(logoDataUrl)
        val headerLogo = sourceLogo?.let { logoDataUrl.removePrefix("data:image/webp;base64,") }
        val logo = sourceLogo?.let(::groupLogo)
        val serverColor = organization?.optString("themeColor")?.takeIf { Regex("^#[0-9a-fA-F]{6}$").matches(it) }
        val device = preferences.getString("messaging-device-id", null) ?: synchronized(preferences) {
          preferences.getString("messaging-device-id", null) ?: UUID.randomUUID().toString().also {
            check(preferences.edit().putString("messaging-device-id", it).commit())
          }
        }
        var registry = VergerMessagingApi.request(token)
        if (role == "administrator" && registry.optString("state") != "ready") {
          registry = VergerMessagingApi.request(token, "POST", "/reserve", JSONObject().put("device", device))
        }
        val link = if (registry.isNull("link")) null else registry.optString("link").takeIf { it.isNotBlank() }
        if (link != null && !VergerGroupPolicy.isGroupInvitation(link)) throw IllegalStateException("Invitation de groupe invalide.")
        val canCreate = role == "administrator" && registry.optBoolean("canCreate") && link == null
        runOnUiThread {
          if (!isFinishing && !isDestroyed) {
            VergerChatAuthorization.grant(
              organizationId, canCreate,
              serverColor ?: accentColor.takeIf { Regex("^#[0-9a-fA-F]{6}$").matches(it) }, logo, token, device, link,
              canRecoverExisting = role == "administrator" && registry.optString("state") == "reserved" && link == null,
              registryState = registry.optString("state", "missing"),
              headerLogo = headerLogo
            )
            // Keep VergerActivity and its WebView (including its in-memory session) on the back stack.
            startActivity(Intent(this, MainActivity::class.java))
          }
        }
      } catch (error: Exception) {
        runOnUiThread {
          if (!isFinishing && !isDestroyed) {
            Toast.makeText(this, "Messagerie : " + (error.message ?: "vérification impossible"), Toast.LENGTH_LONG).show()
          }
        }
      } finally {
        request?.disconnect()
      }
    }.start()
  }


  private fun decodeAssociationLogo(dataUrl: String): Bitmap? {
    val prefix = "data:image/webp;base64,"
    if (!dataUrl.startsWith(prefix) || dataUrl.length > 320_000) return null
    return runCatching {
      val bytes = Base64.decode(dataUrl.substring(prefix.length), Base64.NO_WRAP)
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      if (bounds.outWidth !in 1..512 || bounds.outHeight !in 1..512) return null
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
  }

  private fun groupLogo(decoded: Bitmap): String? {
    return runCatching {
      val side = maxOf(decoded.width, decoded.height)
      val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
      Canvas(square).apply {
        drawColor(Color.WHITE)
        drawBitmap(decoded, (side - decoded.width) / 2f, (side - decoded.height) / 2f, null)
      }
      resizeImageToStrSize(square.asImageBitmap(), maxDataSize = 12_500)
    }.getOrNull()
  }

  /** Save domain proof into the standard Downloads collection, no document picker (Android 10+).
   * Other exports preserve the explicit SAF picker and legacy Android uses it as fallback.
   */
  private fun saveVerificationProof(name: String, bytes: ByteArray): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    var uri: Uri? = null
    try {
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw IllegalStateException("Dossier Téléchargements indisponible")
      contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
        ?: throw IllegalStateException("Impossible d'écrire le fichier")
      val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
      if (contentResolver.update(uri, ready, null, null) != 1) {
        throw IllegalStateException("Impossible de finaliser le téléchargement")
      }
      Toast.makeText(this, "Fichier enregistré dans Téléchargements", Toast.LENGTH_LONG).show()
    } catch (error: Exception) {
      uri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) {} }
      Toast.makeText(this, "Téléchargement impossible : " + (error.message ?: "erreur inconnue"), Toast.LENGTH_LONG).show()
    }
    return true
  }

  private fun openNotificationSettings(category: String) {
    val manager = getSystemService(NotificationManager::class.java)
    val existingMessageChannel = category == "messages" && manager != null && manager.areNotificationsEnabled() &&
      manager.getNotificationChannel(NtfManager.MessageChannel) != null
    val intent = if (existingMessageChannel) {
      Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_CHANNEL_ID, NtfManager.MessageChannel)
    } else {
      Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    }.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    runCatching { startActivity(intent) }
      .onFailure { Toast.makeText(this, "Ouvrez les notifications de Verger dans les réglages Android.", Toast.LENGTH_SHORT).show() }
  }

  private fun postActivityNotification(kind: String, count: Int) {
    if (count < 1) return
    val manager = getSystemService(NotificationManager::class.java) ?: return
    if (!manager.areNotificationsEnabled()) return
    val channel: String
    val name: String
    val title: String
    when (kind) {
      "consultations" -> {
        channel = "verger-consultations"
        name = "Consultations"
        title = if (count == 1) "Nouvelle consultation" else "Nouvelles consultations"
      }
      "accessRequests" -> {
        channel = "verger-access-requests"
        name = "Demandes d’accès"
        title = if (count == 1) "Nouvelle demande d’accès" else "Nouvelles demandes d’accès"
      }
      else -> return
    }
    manager.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_DEFAULT))
    val target = Intent(this, VergerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val open = PendingIntent.getActivity(this, 0, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val notification = NotificationCompat.Builder(this, channel)
      .setSmallIcon(R.drawable.ic_verger_launcher)
      .setContentTitle(title)
      .setContentText("Ouvrez Verger Associations pour voir les nouveautés.")
      .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
      .setAutoCancel(true)
      .setContentIntent(open)
      .build()
    runCatching { manager.notify(channel, 1, notification) }
  }

  private inner class NavigationBridge {
    @JavascriptInterface
    fun openNotificationSettings(category: String) = runOnUiThread {
      if (VergerWebPolicy.isDocument(webView.url)) this@VergerActivity.openNotificationSettings(category)
    }

    @JavascriptInterface
    fun postActivityNotification(kind: String, count: Int) = runOnUiThread {
      if (VergerWebPolicy.isDocument(webView.url)) this@VergerActivity.postActivityNotification(kind, count)
    }

    @JavascriptInterface
    fun setAssociationTheme(buttonColor: String, textColor: String) = runOnUiThread {
      if (!VergerWebPolicy.isDocument(webView.url)) return@runOnUiThread
      val hex = Regex("^#[0-9a-fA-F]{6}$")
      if (!hex.matches(buttonColor) || !hex.matches(textColor)) return@runOnUiThread
      chatButton.backgroundTintList = ColorStateList.valueOf(Color.parseColor(buttonColor))
      chatButton.setTextColor(Color.parseColor(textColor))
    }

    @JavascriptInterface
    fun setUnreadContext(token: String, organizationId: String) = runOnUiThread {
      if (::webView.isInitialized && VergerWebPolicy.isDocument(webView.url)) {
        setUnreadContextInternal(token, organizationId)
      }
    }

    @JavascriptInterface
    fun openChat(token: String, organizationId: String, accentColor: String) = runOnUiThread {
      if (VergerWebPolicy.isDocument(webView.url)) this@VergerActivity.openChat(token, organizationId, accentColor)
    }

    @JavascriptInterface
    fun saveText(filename: String, mime: String, contents: String) = runOnUiThread {
      if (!VergerWebPolicy.isDocument(webView.url)) return@runOnUiThread
      if (mime !in setOf("application/json", "text/markdown", "text/calendar", "text/plain")) return@runOnUiThread
      val bytes = contents.toByteArray(Charsets.UTF_8)
      if (bytes.size > 12_000_000) {
        Toast.makeText(this@VergerActivity, "Export trop volumineux (limite 12 Mo)", Toast.LENGTH_LONG).show()
        return@runOnUiThread
      }
      if (pendingSave != null) {
        Toast.makeText(this@VergerActivity, "Terminez d’abord la sauvegarde en cours", Toast.LENGTH_LONG).show()
        return@runOnUiThread
      }
      val safeName = filename.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").take(140).ifBlank { "verger-export" }
      if (mime == "text/plain" && safeName == "verger-verification.txt") {
        if (!Regex("^verger-domain-verification=[A-Za-z0-9_-]{16,128}\\n?$").matches(contents)) {
          Toast.makeText(this@VergerActivity, "Code de vérification invalide", Toast.LENGTH_LONG).show()
          return@runOnUiThread
        }
        if (saveVerificationProof(safeName, bytes)) return@runOnUiThread
      }
      pendingSave = bytes
      try {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
          type = mime
          putExtra(Intent.EXTRA_TITLE, safeName)
        }
        savePicker.launch(intent)
      } catch (error: ActivityNotFoundException) {
        pendingSave = null
        Toast.makeText(this@VergerActivity, "Enregistrement indisponible", Toast.LENGTH_LONG).show()
      }
    }

    @JavascriptInterface
    fun openExternal(raw: String) = runOnUiThread {
      if (!VergerWebPolicy.isDocument(webView.url)) return@runOnUiThread
      val uri = Uri.parse(raw)
      if (uri.scheme in setOf("https", "http") && uri.host != null) {
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        catch (_: ActivityNotFoundException) { Toast.makeText(this@VergerActivity, "Navigateur indisponible", Toast.LENGTH_LONG).show() }
      }
    }
  }

  override fun onPause() {
    unreadResumed = false
    unreadHandler.removeCallbacks(unreadTick)
    resetUnreadAuthorization()
    if (::webView.isInitialized && VergerWebPolicy.isDocument(webView.url)) {
      preferences.edit().putString("document", webView.url).apply()
      webView.onPause()
    }
    super.onPause()
  }

  override fun onResume() {
    super.onResume()
    if (::webView.isInitialized) webView.onResume()
    // The discussion is not visible while the association tools are in front.
    ChatModel.chatId.value = null
    unreadResumed = true
    unreadHandler.removeCallbacks(unreadTick)
    unreadHandler.post(unreadTick)
  }

  override fun onDestroy() {
    unreadResumed = false
    unreadHandler.removeCallbacks(unreadTick)
    unreadEpoch++
    unreadContext = null
    unreadAuthorizedHash = null
    if (::webView.isInitialized) {
      webView.removeJavascriptInterface("VergerNative")
      webView.stopLoading()
      (webView.parent as? LinearLayout)?.removeView(webView)
      webView.destroy()
    }
    super.onDestroy()
  }
}

/** No unread data may be exposed without a current canonical group binding. */
internal object VergerUnreadBadge {
  fun linkHash(link: String): String = MessageDigest.getInstance("SHA-256").digest(link.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
  fun matches(authorizedHash: String?, storedHash: String?): Boolean = !authorizedHash.isNullOrBlank() && authorizedHash == storedHash
  fun count(authorizedHash: String?, storedHash: String?, active: Boolean, unread: Int): Int =
    if (active && matches(authorizedHash, storedHash)) unread.coerceAtLeast(0) else 0
  fun label(count: Int): String = when { count <= 0 -> ""; count > 99 -> "99+"; else -> count.toString() }
}
