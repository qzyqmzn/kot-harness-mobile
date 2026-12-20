package agent.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import agent.android.ui.AgentTheme
import agent.android.ui.ChatScreen

/**
 * Content handed to the app from another app's Share sheet / "Process text"
 * selection action: shared text and/or content URIs of shared files/images.
 */
data class SharedPayload(
    val text: String?,
    val uris: List<Uri>,
    val id: Long = System.nanoTime(),
)

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf<SharedPayload?>(null)
    private val requestedSession = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        if (savedInstanceState == null) handleIntent(intent)
        enableEdgeToEdge()
        agent.android.ui.UiConfig.init(this)
        setContent {
            AgentTheme {
                ChatScreen(
                    shared = shared.value,
                    onSharedConsumed = { shared.value = null },
                    openSessionId = requestedSession.value,
                    onOpenSessionConsumed = { requestedSession.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        intent.getStringExtra(EXTRA_OPEN_SESSION)?.takeIf { it.isNotBlank() }?.let {
            requestedSession.value = it
            return
        }
        if (intent.action == ACTION_NEW_CHAT) {
            requestedSession.value = "__new__"
            return
        }
        parseShare(intent)?.let {
            shared.value = it
        }
    }

    /** Extracts ACTION_SEND / SEND_MULTIPLE / PROCESS_TEXT payloads from [intent]. */
    private fun parseShare(intent: Intent): SharedPayload? {
        var text: String? = null
        var subject: String? = null
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris += it }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris += it }
            }
            Intent.ACTION_PROCESS_TEXT -> {
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            }
            else -> return null
        }
        intent.clipData?.let { cd ->
            for (i in 0 until cd.itemCount) {
                val item = cd.getItemAt(i)
                item.uri?.let { if (it !in uris) uris += it }
                if (text.isNullOrBlank()) {
                    item.text?.toString()?.takeIf { it.isNotBlank() }?.let { text = it }
                }
            }
        }
        val body = text?.trim()?.takeIf { it.isNotEmpty() }
        val combined = when {
            body == null -> subject?.trim()?.takeIf { it.isNotEmpty() }
            !subject.isNullOrBlank() && !body.contains(subject.trim()) -> "${subject.trim()}\n\n$body"
            else -> body
        }
        if (combined.isNullOrBlank() && uris.isEmpty()) return null
        return SharedPayload(combined, uris.distinct(), System.nanoTime())
    }

    companion object {
        const val EXTRA_OPEN_SESSION = "agent.open_session"
        const val ACTION_NEW_CHAT = "agent.android.NEW_CHAT"
    }
}

/** Quick Settings tile: "新对话" opens the app straight into a fresh chat. */
class AgentTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "KotHarness"
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_NEW_CHAT
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                android.app.PendingIntent.getActivity(
                    this, 0, intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
