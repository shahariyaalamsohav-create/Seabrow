package tech.xvanturing.freeproxy.vpn.proxy

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import java.net.InetSocketAddress
import java.util.concurrent.Executor

/**
 * Coordinates WebView-only proxying using [LocalBrowserProxyServer] and
 * [androidx.webkit.ProxyController].
 *
 * When active, ONLY the embedded browser routes through the proxy. All other parts of the
 * SRA app (Firebase RTDB, Hot-Reader, Auto Clicker, OkHttp) and all other device apps stay
 * on the direct network connection.
 */
object BrowserOnlyProxyManager {

    private const val TAG = "BrowserOnlyProxyMgr"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { runnable -> mainHandler.post(runnable) }

    @Volatile
    private var server: LocalBrowserProxyServer? = null

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    val isSupported: Boolean
        get() = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        }.getOrDefault(false)

    @Throws(Exception::class)
    fun start(profile: ProxyProfile, upstreamAddress: InetSocketAddress): Int {
        stop()
        if (!isSupported) {
            error("WebView ProxyController is not supported on this device")
        }
        val localServer = LocalBrowserProxyServer(profile, upstreamAddress)
        val port = localServer.start()
        server = localServer

        val proxyConfig = ProxyConfig.Builder()
            .addProxyRule("http://127.0.0.1:$port")
            .build()

        mainHandler.post {
            runCatching {
                ProxyController.getInstance().setProxyOverride(
                    proxyConfig,
                    mainExecutor,
                ) {
                    Log.i(TAG, "WebView ProxyOverride applied -> 127.0.0.1:$port")
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed to apply WebView ProxyOverride: ${err.message}")
            }
        }
        _isActive.value = true
        return port
    }

    fun stop() {
        val current = server
        server = null
        current?.stop()
        if (_isActive.value || current != null) {
            _isActive.value = false
            mainHandler.post {
                if (isSupported) {
                    runCatching {
                        ProxyController.getInstance().clearProxyOverride(mainExecutor) {
                            Log.i(TAG, "WebView ProxyOverride cleared")
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "Failed to clear WebView ProxyOverride: ${err.message}")
                    }
                }
            }
        }
    }
}
