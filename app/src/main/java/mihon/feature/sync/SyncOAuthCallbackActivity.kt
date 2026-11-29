package mihon.feature.sync

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.ui.main.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.sync.auth.GlcPairingResult
import mihon.sync.engine.SyncCoordinator
import mihon.i18n.fork.R as ForkR

class SyncOAuthCallbackActivity : ComponentActivity() {

    @Inject
    lateinit var syncCoordinator: SyncCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appGraph.inject(this)

        val uri = intent?.data
        if (uri == null) {
            returnToApp()
            return
        }

        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        val error = uri.getQueryParameter("error")

        lifecycleScope.launch {
            val result = syncCoordinator.completeGlcOidcCallback(
                code = code,
                state = state,
                error = error,
                appVersion = BuildConfig.VERSION_NAME,
            )
            withContext(Dispatchers.Main) {
                when (result) {
                    is GlcPairingResult.Connected -> {
                        Toast.makeText(
                            this@SyncOAuthCallbackActivity,
                            ForkR.string.sync_connected_toast,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    is GlcPairingResult.Error -> {
                        Toast.makeText(
                            this@SyncOAuthCallbackActivity,
                            getString(ForkR.string.sync_error_prefix, result.message),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    is GlcPairingResult.SelectMailbox -> {
                        // SettingsSyncScreen observes pendingMailboxSelection and displays the picker dialog.
                    }
                }
                returnToApp()
            }
        }
    }

    private fun returnToApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }
}
