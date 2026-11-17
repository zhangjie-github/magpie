package com.nasplayer

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.nasplayer.ui.player.PlayerScreen
import com.nasplayer.ui.player.PlayerViewModel
import com.nasplayer.ui.theme.NasTheme

class PlayerActivity : ComponentActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val serverId = intent.getStringExtra(EXTRA_SERVER_ID).orEmpty()
        val folder = intent.getStringExtra(EXTRA_FOLDER).orEmpty().ifBlank { "/" }
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()

        if (savedInstanceState == null) {
            viewModel.prepare(serverId, folder, path)
        }

        setContent {
            NasTheme {
                PlayerScreen(
                    vm = viewModel,
                    onBack = { finish() },
                    onBrightnessChange = { value ->
                        val attributes = window.attributes
                        attributes.screenBrightness = value.coerceIn(0.02f, 1f)
                        window.attributes = attributes
                    }
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        viewModel.saveProgress()
    }

    companion object {
        private const val EXTRA_SERVER_ID = "server_id"
        private const val EXTRA_FOLDER = "folder"
        private const val EXTRA_PATH = "path"

        fun createIntent(context: Context, serverId: String, folder: String, path: String): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_SERVER_ID, serverId)
                putExtra(EXTRA_FOLDER, folder)
                putExtra(EXTRA_PATH, path)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
