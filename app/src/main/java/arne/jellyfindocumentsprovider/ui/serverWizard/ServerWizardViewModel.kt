package arne.jellyfindocumentsprovider.ui.serverWizard

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import arne.jellyfindocumentsprovider.vfs.AuthenticatedServer
import arne.jellyfindocumentsprovider.vfs.JellyfinLogin
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import logcat.logcat
import org.jellyfin.sdk.api.client.exception.InvalidContentException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.exception.SecureConnectionException
import org.jellyfin.sdk.api.client.exception.TimeoutException

class ServerWizardViewModel(application: Application) : AndroidViewModel(application) {
    private val _url = MutableStateFlow("")
    val url: StateFlow<String> get() = _url

    private val _username = MutableStateFlow("")
    val username: StateFlow<String> get() = _username

    private val _password = MutableStateFlow("")
    val password: StateFlow<String> get() = _password

    private val _quickConnectCode = MutableStateFlow("")
    val quickConnectCode: StateFlow<String> get() = _quickConnectCode

    private val _statusMessage = MutableStateFlow("")
    val statusMessage: StateFlow<String> get() = _statusMessage

    private var authJob: Job? = null

    private val _state = MutableStateFlow(State.INVALID_SERVER)
    val state: StateFlow<State>
        get() = _state

    internal var selectedAccount by mutableStateOf<AuthenticatedServer?>(null)
        private set

    private var authenticated: AuthenticatedServer? = null

    fun onUrlChange(value: String) {
        _url.value = value
        markServerInvalid()
    }

    fun onUsernameChange(value: String) {
        _username.value = value
        markServerInvalid()
    }

    fun onPasswordChange(value: String) {
        _password.value = value
        markServerInvalid()
    }

    fun selectLibraries() {
        selectedAccount = checkNotNull(authenticated)
    }

    fun backToLogin() {
        selectedAccount = null
        markServerInvalid()
    }

    fun markServerInvalid() {
        authenticated = null
        cancelAuth()
    }

    fun initiateQuickConnect() {
        cancelAuth()
        val targetUrl = _url.value.trim()
        _state.value = State.VALIDATING_SERVER
        authJob = viewModelScope.launch {
            try {
                val (login, result) = withContext(Dispatchers.IO) {
                    val client = JellyfinLogin(getApplication(), targetUrl)
                    client to client.startQuickConnect()
                }
                _quickConnectCode.value = result.code
                _state.value = State.WAITING_QUICK_CONNECT
                while (true) {
                    delay(2000)
                    val account = withContext(Dispatchers.IO) { login.checkQuickConnect(result.secret) } ?: continue
                    authenticated = account
                    _state.value = State.QUICK_CONNECT_DONE
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN) { "Quick Connect failed: ${e.javaClass.simpleName}: ${e.message}" }
                _statusMessage.value = "Quick Connect failed: ${e.toUserMessage()}"
                _state.value = State.INVALID_SERVER
            }
        }
    }

    fun cancelQuickConnect() = cancelAuth()

    private fun cancelAuth() {
        authJob?.cancel()
        authJob = null
        _quickConnectCode.value = ""
        _statusMessage.value = ""
        _state.value = State.INVALID_SERVER
    }

    fun testServer() {
        val targetUrl = _url.value.trim()
        val targetUser = _username.value.trim()
        val targetPassword = _password.value
        if (targetUser.isBlank()) {
            _statusMessage.value = "Username required"
            return
        }
        cancelAuth()
        _state.value = State.VALIDATING_SERVER
        authJob = viewModelScope.launch {
            try {
                authenticated = withContext(Dispatchers.IO) {
                    JellyfinLogin(getApplication(), targetUrl).signIn(targetUser, targetPassword)
                }
                _state.value = State.VALID_SERVER
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN) { "Server connection failed: ${e.javaClass.simpleName}: ${e.message}" }
                _statusMessage.value = "Connection failed: ${e.toUserMessage()}"
                _state.value = State.INVALID_SERVER
            }
        }
    }

    enum class State {
        INVALID_SERVER,
        VALIDATING_SERVER,
        WAITING_QUICK_CONNECT,
        QUICK_CONNECT_DONE,
        VALID_SERVER,
    }

    companion object {
        private fun knownError(e: Throwable): String? = when (e) {
            is InvalidStatusException -> when (e.status) {
                401 -> "Invalid username or password"
                in 400..499 -> "Server error (HTTP ${e.status})"
                in 500..599 -> "Server internal error (HTTP ${e.status})"
                else -> "Unexpected response (HTTP ${e.status})"
            }
            is TimeoutException -> "Server not reachable (timeout)"
            is SecureConnectionException -> "SSL/TLS connection failed"
            is InvalidContentException -> "Invalid server response"
            is UnknownHostException -> "Cannot resolve server address"
            is ConnectException -> "Connection refused by server"
            is SocketTimeoutException -> "Connection timed out"
            else -> null
        }

        private fun Exception.toUserMessage(): String {
            knownError(this)?.let { return it }
            var c = cause
            while (c != null) {
                knownError(c)?.let { return it }
                c = c.cause
            }
            return message?.takeIf { it.isNotBlank() } ?: "Unknown error"
        }
    }
}
