package dev.liltorch.mobile.ui.screens.chat

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.liltorch.mobile.data.attachment.FileSignatureValidator
import dev.liltorch.mobile.domain.model.AttachmentCategory
import dev.liltorch.mobile.domain.model.AttachmentSettings
import dev.liltorch.mobile.domain.model.AttachmentStatus
import dev.liltorch.mobile.domain.model.ChatAttachment
import dev.liltorch.mobile.ui.components.GlassCard
import dev.liltorch.mobile.ui.components.StatusPill
import dev.liltorch.mobile.ui.theme.LilTorchColors
import dev.liltorch.mobile.ui.theme.LocalReducedMotion
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPickerSheet(
    settings: AttachmentSettings,
    onToggleKeepAttachments: (Boolean) -> Unit,
    onPickFiles: () -> Unit,
    onPickDocuments: () -> Unit,
    onPickPhotos: () -> Unit,
    onPickSpreadsheets: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Attach Local Files", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Private & offline • Never sent externally",
                        style = MaterialTheme.typography.labelSmall,
                        color = LilTorchColors.Emerald
                    )
                }
                StatusPill(
                    label = "Max ${settings.maxFilesPerMessage} • ${settings.maxSingleFileSizeMb} MB",
                    color = LilTorchColors.Periwinkle,
                    showDot = false
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AttachmentOptionCard(
                    title = "Files",
                    subtitle = "Allowed types",
                    icon = Icons.Outlined.InsertDriveFile,
                    accent = LilTorchColors.Periwinkle,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onDismiss()
                        onPickFiles()
                    }
                )
                AttachmentOptionCard(
                    title = "Documents",
                    subtitle = "PDF, DOCX, TXT, MD",
                    icon = Icons.Outlined.Description,
                    accent = LilTorchColors.IndigoSoft,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onDismiss()
                        onPickDocuments()
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AttachmentOptionCard(
                    title = "Photos",
                    subtitle = "Photo Picker",
                    icon = Icons.Outlined.Image,
                    accent = LilTorchColors.Violet,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onDismiss()
                        onPickPhotos()
                    }
                )
                AttachmentOptionCard(
                    title = "Spreadsheets",
                    subtitle = "CSV, TSV, XLSX, ODS",
                    icon = Icons.Outlined.TableChart,
                    accent = LilTorchColors.Emerald,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onDismiss()
                        onPickSpreadsheets()
                    }
                )
            }

            GlassCard(contentPadding = 12, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Keep attachments on device", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (settings.keepAttachmentsOnDevice) {
                                "Retained privately in app storage with scoped URI permission when supported."
                            } else {
                                "Stored in temporary cache and cleaned up automatically after use."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.keepAttachmentsOnDevice,
                        onCheckedChange = onToggleKeepAttachments
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun AttachmentOptionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    GlassCard(
        accentBorder = accent.copy(alpha = 0.35f),
        contentPadding = 14,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.16f))
                .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(20.dp))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun AttachmentTray(
    attachments: List<ChatAttachment>,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotion.current
    AnimatedVisibility(
        visible = attachments.isNotEmpty(),
        enter = if (reducedMotion) fadeIn() else fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
        exit = if (reducedMotion) fadeOut() else fadeOut(tween(150)) + slideOutVertically(tween(160)) { it / 2 },
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            attachments.forEach { att ->
                AttachmentDraftCard(
                    attachment = att,
                    onCancel = { onCancel(att.id) },
                    onRetry = { onRetry(att.id) },
                    onRemove = { onRemove(att.id) }
                )
            }
        }
    }
}

@Composable
private fun AttachmentDraftCard(
    attachment: ChatAttachment,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit
) {
    val statusColor = when (attachment.status) {
        AttachmentStatus.READY -> LilTorchColors.Emerald
        AttachmentStatus.FAILED -> LilTorchColors.Rose
        AttachmentStatus.CANCELLED -> LilTorchColors.Amber
        else -> LilTorchColors.Periwinkle
    }

    GlassCard(
        accentBorder = statusColor.copy(alpha = 0.4f),
        contentPadding = 10,
        modifier = Modifier
            .widthIn(min = 210.dp, max = 250.dp)
            .animateContentSize()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AttachmentThumbnail(attachment = attachment, sizeDp = 42)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${attachment.detectedFormat} • ${FileSignatureValidator.formatBytes(attachment.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = when {
                        attachment.status == AttachmentStatus.FAILED || attachment.status == AttachmentStatus.CANCELLED ->
                            attachment.errorMessage ?: attachment.status.label
                        !attachment.docStageLabel.isNullOrBlank() -> attachment.docStageLabel
                        else -> attachment.status.label
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (attachment.isOcrBased) {
                    Text(
                        text = "OCR-based (text only)",
                        style = MaterialTheme.typography.labelSmall,
                        color = LilTorchColors.Violet,
                        maxLines = 1
                    )
                }
                attachment.warningNote?.takeIf { !attachment.isOcrBased }?.let { warn ->
                    Text(
                        text = warn,
                        style = MaterialTheme.typography.labelSmall,
                        color = LilTorchColors.Amber,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = if (attachment.isActive) onCancel else onRemove,
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = if (attachment.isActive) "Cancel attachment" else "Remove attachment",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (attachment.status == AttachmentStatus.FAILED || attachment.status == AttachmentStatus.CANCELLED) {
                    IconButton(onClick = onRetry, modifier = Modifier.size(26.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Retry attachment",
                            modifier = Modifier.size(16.dp),
                            tint = LilTorchColors.Periwinkle
                        )
                    }
                }
            }
        }
        if (attachment.isActive) {
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { attachment.progress.coerceIn(0.05f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = LilTorchColors.Indigo,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
    }
}

@Composable
fun MessageAttachmentsRow(
    attachments: List<ChatAttachment>,
    modifier: Modifier = Modifier
) {
    if (attachments.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        attachments.forEach { att ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.22f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AttachmentThumbnail(attachment = att, sizeDp = 26)
                Column {
                    Text(
                        text = att.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 130.dp)
                    )
                    Text(
                        text = "${att.detectedFormat} • ${FileSignatureValidator.formatBytes(att.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentThumbnail(attachment: ChatAttachment, sizeDp: Int) {
    val thumbBitmap = remember(attachment.thumbnailPath) {
        val path = attachment.thumbnailPath ?: return@remember null
        val file = File(path)
        if (!file.exists()) return@remember null
        runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
    }

    if (thumbBitmap != null) {
        Image(
            bitmap = thumbBitmap,
            contentDescription = attachment.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
        )
    } else {
        val (icon, tint) = when (attachment.category) {
            AttachmentCategory.PHOTO -> Icons.Outlined.Image to LilTorchColors.Violet
            AttachmentCategory.DOCUMENT -> Icons.Outlined.Description to LilTorchColors.IndigoSoft
            AttachmentCategory.SPREADSHEET -> Icons.Outlined.TableChart to LilTorchColors.Emerald
            AttachmentCategory.FILE -> Icons.Outlined.AttachFile to LilTorchColors.Periwinkle
        }
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(tint.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = attachment.category.label, tint = tint, modifier = Modifier.size((sizeDp * 0.52f).dp))
        }
    }
}

@Composable
fun ComposerAttachButton(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, LilTorchColors.Periwinkle.copy(alpha = 0.25f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = "Add attachment",
            tint = if (enabled) LilTorchColors.Periwinkle else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(21.dp)
        )
    }
}
