package com.nasplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nasplayer.data.Protocol
import com.nasplayer.data.RemoteEntry
import com.nasplayer.ui.theme.NasColors
import com.nasplayer.util.MediaTypes

@Composable
fun NasCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(18.dp),
    containerColor: Color = NasColors.Surface,
    borderColor: Color = NasColors.Outline.copy(alpha = 0.75f),
    contentPadding: Int = 16,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(contentPadding.dp),
        content = content
    )
}

data class FileVisual(val icon: ImageVector, val tint: Color)

fun visualFor(entry: RemoteEntry): FileVisual = when {
    entry.isDirectory -> FileVisual(Icons.Rounded.Folder, NasColors.Folder)
    MediaTypes.isVideo(entry.name) -> FileVisual(Icons.Rounded.Movie, NasColors.Video)
    MediaTypes.isAudio(entry.name) -> FileVisual(Icons.Rounded.MusicNote, NasColors.Audio)
    MediaTypes.isImage(entry.name) -> FileVisual(Icons.Rounded.Image, NasColors.Image)
    MediaTypes.isSubtitle(entry.name) -> FileVisual(Icons.Rounded.Description, NasColors.TextSecondary)
    entry.extension in setOf("txt", "md", "log", "json", "xml", "pdf", "epub") ->
        FileVisual(Icons.Rounded.Description, NasColors.TextSecondary)
    entry.extension in setOf("zip", "rar", "7z", "tar", "gz") -> FileVisual(Icons.Rounded.InsertDriveFile, NasColors.Amber)
    else -> FileVisual(Icons.Rounded.InsertDriveFile, NasColors.TextSecondary)
}

@Composable
fun FileIcon(entry: RemoteEntry, size: Int = 44) {
    val visual = visualFor(entry)
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 2.8f).dp))
            .background(visual.tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = visual.icon,
            contentDescription = null,
            tint = visual.tint,
            modifier = Modifier.size((size * 0.5f).dp)
        )
    }
}

@Composable
fun ProtocolIcon(protocol: Protocol, size: Int = 44) {
    val (icon, tint) = when (protocol) {
        Protocol.SMB -> Icons.Rounded.FolderShared to NasColors.Primary
        Protocol.WEBDAV -> Icons.Rounded.Cloud to NasColors.Teal
        Protocol.FTP -> Icons.Rounded.Storage to NasColors.Amber
        Protocol.SFTP -> Icons.Rounded.Code to NasColors.Purple
    }
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 2.8f).dp))
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size * 0.5f).dp))
    }
}

@Composable
fun Tag(text: String, color: Color = NasColors.Primary) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.13f))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(NasColors.SurfaceHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = NasColors.TextSecondary, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = NasColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = NasColors.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(NasColors.Danger.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Text("!", style = MaterialTheme.typography.headlineSmall, color = NasColors.Danger)
        }
        Spacer(Modifier.height(16.dp))
        Text("加载失败", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = NasColors.TextSecondary,
            textAlign = TextAlign.Center
        )
        if (onRetry != null) {
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(NasColors.Primary.copy(alpha = 0.14f))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text("重试", style = MaterialTheme.typography.labelLarge, color = NasColors.Primary)
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = NasColors.TextSecondary,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 6.dp)
    )
}
