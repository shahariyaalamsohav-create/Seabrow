package tech.xvanturing.freeproxy.vpn

import android.app.Activity
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Transparent helper activity launched by [FloatingButtonService] when the user taps
 * the floating button to connect before system VPN consent has been granted.
 */
class VpnPermissionActivity : ComponentActivity() {

    private var startTimerAfterGrant = false

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            if (startTimerAfterGrant) {
                ProxyTimerService.start(this)
            } else {
                FreeProxyVpnService.start(this)
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startTimerAfterGrant = intent?.getBooleanExtra(EXTRA_START_TIMER, false) == true
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent == null) {
            if (startTimerAfterGrant) {
                ProxyTimerService.start(this)
            } else {
                FreeProxyVpnService.start(this)
            }
            finish()
        } else {
            vpnPermissionLauncher.launch(prepareIntent)
        }
    }

    companion object {
        const val EXTRA_START_TIMER = "tech.xvanturing.freeproxy.extra.START_TIMER"
    }
}
