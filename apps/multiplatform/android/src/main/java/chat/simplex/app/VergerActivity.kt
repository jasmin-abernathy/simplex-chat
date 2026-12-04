package chat.simplex.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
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
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream

/** Business tools and SimpleX share one application, process and task. */
class VergerActivity : FragmentActivity() {
  private lateinit var webView: WebView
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
    val chatButton = Button(this).apply {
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
    layout.addView(chatButton, LinearLayout.LayoutParams(-1, -2))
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
        val logo = groupLogo(json.optJSONObject("organization")?.optString("logoDataUrl").orEmpty())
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
              accentColor.takeIf { Regex("^#[0-9a-fA-F]{6}$").matches(it) }, logo, token, device, link,
              canRecoverExisting = role == "administrator" && registry.optString("state") == "reserved" && link == null,
              registryState = registry.optString("state", "missing")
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


  private fun groupLogo(dataUrl: String): String? {
    val prefix = "data:image/webp;base64,"
    if (!dataUrl.startsWith(prefix) || dataUrl.length > 320_000) return null
    return runCatching {
      val bytes = Base64.decode(dataUrl.substring(prefix.length), Base64.NO_WRAP)
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      if (bounds.outWidth !in 1..512 || bounds.outHeight !in 1..512) return null
      val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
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

  private inner class NavigationBridge {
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
    if (::webView.isInitialized && VergerWebPolicy.isDocument(webView.url)) {
      preferences.edit().putString("document", webView.url).apply()
      webView.onPause()
    }
    super.onPause()
  }

  override fun onResume() {
    super.onResume()
    if (::webView.isInitialized) webView.onResume()
  }

  override fun onDestroy() {
    if (::webView.isInitialized) {
      webView.removeJavascriptInterface("VergerNative")
      webView.stopLoading()
      (webView.parent as? LinearLayout)?.removeView(webView)
      webView.destroy()
    }
    super.onDestroy()
  }
}
