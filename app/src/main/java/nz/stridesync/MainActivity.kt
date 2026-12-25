package nz.stridesync

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import nz.stridesync.sync.GarminOAuthCoordinator
import nz.stridesync.sync.OAuthClaimResult
import nz.stridesync.sync.SyncWorker
import nz.stridesync.ui.AppChromeViewModel
import nz.stridesync.ui.StrideSyncApp

class MainActivity : ComponentActivity() {

    private var pendingDeepLinkIntent by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        val container = (application as StrideSyncApplication).container
        setContent {
            StrideSyncApp(
                container = container,
                pendingDeepLinkIntent = pendingDeepLinkIntent,
                onDeepLinkConsumed = { pendingDeepLinkIntent = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        val handoff = GarminOAuthCoordinator.extractHandoffCode(uri)
        if (handoff != null) {
            val container = (application as StrideSyncApplication).container
            lifecycleScope.launch {
                val res = container.oauthCoordinator.handleAuthDoneCallback(uri)
                if (res is OAuthClaimResult.Connected) {
                    enqueueSyncWork(container)
                }
                pendingDeepLinkIntent = intent
            }
            return
        }
        if (GarminOAuthCoordinator.isDirectOAuthSuccessUri(uri)) {
            val container = (application as StrideSyncApplication).container
            lifecycleScope.launch {
                val res = container.oauthCoordinator.handleOAuthSuccessCallback()
                if (res is OAuthClaimResult.Connected) {
                    enqueueSyncWork(container)
                }
                pendingDeepLinkIntent = intent
            }
            return
        }
        if (uri.scheme == "stridesync") {
            if (uri.host == "open") {
                return
            }
            pendingDeepLinkIntent = intent
        }
    }

    private fun enqueueSyncWork(container: AppContainer) {
        val syncReq = OneTimeWorkRequestBuilder<SyncWorker>()
            .addTag(AppChromeViewModel.TAG_SYNC_PULL)
            .build()
        container.workManager.enqueueUniqueWork(
            AppChromeViewModel.UNIQUE_SYNC_WORK,
            ExistingWorkPolicy.REPLACE,
            syncReq,
        )
    }
}
