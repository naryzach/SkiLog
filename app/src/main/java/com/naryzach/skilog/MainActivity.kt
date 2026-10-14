package com.naryzach.skilog

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.data.io.ImportMode
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.ui.AppNav
import com.naryzach.skilog.ui.theme.SkiLogTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** The day a tap on the "day saved" notification asked for, until the navigation has shown it. */
    private val openSession = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as SkiLogApp).container
        if (savedInstanceState == null) handle(intent)
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            SkiLogTheme(settings.theme) { AppNav(openSession, onOpenHandled = { openSession.value = null }) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_OPEN_SESSION)?.let { openSession.value = it }
        // a GPX file opened or shared from another app
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri != null) importIncoming(uri)
    }

    private fun importIncoming(uri: Uri) {
        val container = (application as SkiLogApp).container
        lifecycleScope.launch {
            val msg = try {
                val cfg = SegmenterConfig.forSensitivity(container.settings.current().sensitivity)
                val r = container.dataManager.importAny({ contentResolver.openInputStream(uri) ?: error("Couldn't open that file.") }, ImportMode.MERGE, cfg, uri.lastPathSegment.orEmpty())
                r.summary + (r.warnings.firstOrNull()?.let { " $it" } ?: "")
            } catch (e: Exception) {
                "Couldn't import: ${e.message ?: e.javaClass.simpleName}"
            }
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val EXTRA_OPEN_SESSION = "open_session_id"
    }
}
