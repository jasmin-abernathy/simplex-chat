package chat.simplex.app.vaultbridge

import android.app.ActivityManager
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import chat.simplex.app.SimplexApp
import chat.simplex.common.model.RemoteHostSessionState
import chat.simplex.common.views.database.VaultExportGate
import chat.simplex.common.views.database.exportChatArchive
import chat.simplex.common.views.database.vaultExportStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

/** Signature permission on the service AND verify every Messenger sender UID.
 * Only the fork touches its database, and the peer receives an unlinked read-only descriptor.
 */
class VaultBridgeService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private var active: Job? = null
  private var activeRequest: String? = null
  private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
    val uid = runCatching { VaultBridgeUserState.trustedPartnerUid(this) }.getOrNull()
    if (uid == null || uid != message.sendingUid || !VaultBridgeGates.EXPORT_READY) return@Handler true
    val data = message.data
    if (data.getInt("version") != 1) return@Handler true
    val request = data.getString("request") ?: return@Handler true
    if (runCatching { UUID.fromString(request).toString() }.getOrNull() != request) return@Handler true
    val receiver = message.replyTo
    when (message.what) {
      2 -> if (receiver != null) {
        if (active != null || !VaultBridgeUserState.exportAllowed(this)) reply(receiver, 2, request, 2)
        else {
          activeRequest = request
          active = scope.launch {
            try {
              freshArchive().use { fd -> reply(receiver, 2, request, 1, fd) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { reply(receiver, 2, request, 2) }
            finally { active = null; activeRequest = null }
          }
        }
      }
      3 -> if (receiver != null) {
        // Intent durable before data clear. Refusal or process death is not proof of erasure.
        if (!VaultBridgeGates.ERASE_READY ||
            !VaultBridgeUserState.consumeEmergency(this)) {
          reply(receiver, 3, request, 2)
        } else {
          active?.cancel()
          // Official Android operation on this app's own private data only. It may kill this
          // process before returning. No other app, destination tree or external ZIP is touched.
          val requested = runCatching {
            checkNotNull(getSystemService(ActivityManager::class.java)).clearApplicationUserData()
          }.getOrDefault(false)
          if (!requested) reply(receiver, 3, request, 2)
          else reply(receiver, 3, request, 1) // request accepted, explicitly NOT completion
        }
      }
      4 -> if (request == activeRequest) active?.cancel()
    }
    true
  })

  override fun onBind(intent: Intent): IBinder? =
    if (VaultBridgeGates.EXPORT_READY) messenger.binder else null

  private suspend fun freshArchive(): ParcelFileDescriptor {
    val model = SimplexApp.context.chatModel
    suspend fun allowed(): Boolean {
      val explicitStop = model.chatRunning.value == false && model.controller.appPrefs.chatStopped.get()
      val admissible = VaultExportGate.check(model.localUserCreated.value == true,
        model.chatDbEncrypted.value, model.controller.appPrefs.initialRandomDBPassphrase.get(),
        model.remoteHosts.any { it.sessionState is RemoteHostSessionState.Connected }) == null
      // Never silently stop/restart an active chat, interrupt a call, or prompt in background.
      val background = !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
      val nativeStopped = explicitStop && model.controller.vaultEngineStopped()
      return FreshExportAdmission.allowed(VaultBridgeUserState.exportAllowed(this),
        background, explicitStop, nativeStopped, !model.chatDbChanged.value, admissible)
    }
    check(allowed())
    val path = mutableStateOf<String?>(null)
    var handedOff = false
    var descriptor: ParcelFileDescriptor? = null
    try {
      val (archive, errors) = exportChatArchive(model, null, path, temporary = true)
      check(errors.isEmpty())
      check(allowed()) // reject if owner resumed chat, changed state, or revoked permission
      val file = File(archive)
      check(file.isFile && file.length() in 5..(1024L * 1024L * 1024L))
      val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
      descriptor = fd
      check(vaultExportStore.removeArchive(file)) // unlink before handing over the descriptor
      path.value = null
      currentCoroutineContext().ensureActive()
      handedOff = true
      return fd
    } finally {
      if (!handedOff) descriptor?.close()
      path.value?.let { remaining ->
        withContext(NonCancellable + Dispatchers.IO) {
          check(vaultExportStore.removeArchive(File(remaining)))
        }
      }
    }
  }

  private fun reply(peer: Messenger, code: Int, request: String, status: Int, fd: ParcelFileDescriptor? = null) {
    runCatching {
      peer.send(Message.obtain(null, code, status, 0).apply {
        data = Bundle().apply {
          putInt("version", 1); putString("request", request)
          if (fd != null) putParcelable("archive", fd)
        }
      })
    } // never log paths, contents, peer metadata or raw engine errors
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }
}
