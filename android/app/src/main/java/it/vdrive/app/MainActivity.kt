package it.vdrive.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import it.vdrive.app.sync.SyncScheduler
import it.vdrive.app.ui.VDriveApp
import it.vdrive.app.ui.theme.VDriveTheme

class MainActivity : ComponentActivity() {
    /** Pagina da aprire, chiesta per esempio dalla notifica della registrazione. */
    private val requestedRoute = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SyncScheduler.schedulePeriodic(this)
        if (savedInstanceState == null) requestedRoute.value = intent.getStringExtra(EXTRA_OPEN)
        setContent {
            VDriveTheme {
                VDriveApp(
                    requestedRoute = requestedRoute.value,
                    onRouteOpened = { requestedRoute.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN)?.let { requestedRoute.value = it }
    }

    companion object {
        const val EXTRA_OPEN = "open"
        const val OPEN_LIVE = "live"
    }
}
