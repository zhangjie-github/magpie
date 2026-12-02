package com.nasplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nasplayer.NasApp
import com.nasplayer.PlayerActivity
import com.nasplayer.data.ServerConfig
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.ui.browse.BrowseScreen
import com.nasplayer.ui.home.HomeScreen
import com.nasplayer.ui.image.ImageViewerScreen
import com.nasplayer.ui.scan.ScanScreen
import com.nasplayer.ui.server.ServerEditScreen

sealed interface Destination {
    data object Home : Destination
    data class EditServer(val serverId: String?, val prefill: ServerConfig? = null) : Destination
    data object Scan : Destination
    data class Browse(val serverId: String, val path: String) : Destination
    data class Image(val serverId: String, val path: String) : Destination
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val store = remember(context) { (context.applicationContext as NasApp).store }
    val data by store.data.collectAsStateWithLifecycle()
    val stack = remember { mutableStateListOf<Destination>(Destination.Home) }

    fun push(destination: Destination) {
        stack.add(destination)
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun openPlayer(serverId: String, folder: String, path: String) {
        context.startActivity(PlayerActivity.createIntent(context, serverId, folder, path))
    }

    BackHandler(enabled = stack.size > 1) { pop() }

    when (val current = stack.last()) {
        is Destination.Home -> HomeScreen(
            data = data,
            onOpenServer = { server: ServerConfig -> push(Destination.Browse(server.id, "/")) },
            onAddServer = { push(Destination.EditServer(null)) },
            onEditServer = { server: ServerConfig -> push(Destination.EditServer(server.id)) },
            onScanLan = { push(Destination.Scan) }
        )

        is Destination.Scan -> ScanScreen(
            onBack = { pop() },
            onPick = { found ->
                // 用扫描结果替换扫描页，保存后直接回到首页
                stack.removeAt(stack.lastIndex)
                stack.add(
                    Destination.EditServer(
                        serverId = null,
                        prefill = ServerConfig(
                            name = found.name.takeIf { it != found.host }.orEmpty(),
                            protocol = found.protocol,
                            host = found.host,
                            port = found.port,
                            secure = found.secure
                        )
                    )
                )
            }
        )

        is Destination.EditServer -> ServerEditScreen(
            existing = data.servers.firstOrNull { it.id == current.serverId },
            prefill = current.prefill,
            onBack = { pop() },
            onSave = { server ->
                store.upsertServer(server)
                RemoteRegistry.invalidate(server.id)
                pop()
            }
        )

        is Destination.Browse -> BrowseScreen(
            serverId = current.serverId,
            path = current.path,
            data = data,
            store = store,
            onBack = { pop() },
            onOpenFolder = { path -> push(Destination.Browse(current.serverId, path)) },
            onOpenImage = { path -> push(Destination.Image(current.serverId, path)) },
            onPlayVideo = { folder, path -> openPlayer(current.serverId, folder, path) }
        )

        is Destination.Image -> ImageViewerScreen(
            serverId = current.serverId,
            path = current.path,
            onBack = { pop() }
        )
    }
}
