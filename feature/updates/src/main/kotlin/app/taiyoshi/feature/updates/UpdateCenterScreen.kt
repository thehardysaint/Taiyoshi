package app.taiyoshi.feature.updates

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.EmptyState
import app.taiyoshi.core.designsystem.component.StatusChip
import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import app.taiyoshi.domain.updates.DownloadState
import app.taiyoshi.domain.updates.GateDecision
import app.taiyoshi.domain.updates.UpdateEventKind
import app.taiyoshi.domain.updates.UpdateHistoryEntry
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Update Center — available updates, download queue, and auditable
 * history. Install always requires an explicit tap; confirmation
 * dialogs appear only when the gate demands one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateCenterScreen(
    viewModel: UpdateCenterViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var tab by remember { mutableIntStateOf(0) }

    // System confirmation sheet for PackageInstaller (pending user action).
    LaunchedEffect(state.pendingUserAction) {
        val intent: Intent? = state.pendingUserAction
        if (intent != null) {
            try {
                context.startActivity(
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Exception) {
                snackbar.showSnackbar("Cannot open system install prompt")
            }
            viewModel.consumePendingUserAction()
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Update Center") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.available.isNotEmpty()) {
                        TextButton(onClick = viewModel::enqueueAll) {
                            Text("Update all (${state.available.size})")
                        }
                    }
                    IconButton(onClick = viewModel::refresh) {
                        Text("Refresh", style = MaterialTheme.typography.labelMedium)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text("Available (${state.available.size + state.blocked.size})") },
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text("Queue (${state.queue.size})") },
                )
                Tab(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    text = { Text("History") },
                )
            }

            when (tab) {
                0 -> AvailableTab(state, viewModel)
                1 -> QueueTab(state, viewModel)
                else -> HistoryTab(state.history)
            }
        }
    }

    if (state.needsInstallPermission) {
        AlertDialog(
            onDismissRequest = viewModel::dismissInstallPermission,
            title = { Text("Install permission required") },
            text = {
                Text(
                    "Android requires your approval before Taiyoshi may hand APKs " +
                        "to the system installer. You will be taken to the system " +
                        "settings screen — grant permission for Taiyoshi, then retry.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        context.startActivity(viewModel.openInstallPermissionSettings())
                    } catch (_: Exception) {
                        // settings unavailable — user can grant manually
                    }
                    viewModel.dismissInstallPermission()
                }) { Text("Open settings") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissInstallPermission) { Text("Not now") }
            },
        )
    }
}

// --- Available -------------------------------------------------------------

@Composable
private fun AvailableTab(state: UpdateCenterUiState, viewModel: UpdateCenterViewModel) {
    if (state.isLoading) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) { CircularProgressIndicator() }
        return
    }
    if (state.available.isEmpty() && state.blocked.isEmpty()) {
        EmptyState(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            title = "No updates",
            description = "All installed extensions match the latest trusted catalog " +
                "entries (or are not present in any index).",
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.available, key = { it.candidate.available.packageName }) { ui ->
            UpdateCard(ui, state, viewModel, blocked = false)
        }
        if (state.blocked.isNotEmpty()) {
            item {
                Text(
                    "Blocked",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(state.blocked, key = { "b:${it.candidate.available.packageName}" }) { ui ->
                UpdateCard(ui, state, viewModel, blocked = true)
            }
        }
    }
}

@Composable
private fun UpdateCard(
    ui: AvailableUpdateUi,
    state: UpdateCenterUiState,
    viewModel: UpdateCenterViewModel,
    blocked: Boolean,
) {
    val candidate = ui.candidate
    val ext = candidate.available
    val installedVersion = candidate.installed.versionName.ifBlank {
        "v${candidate.installed.versionCode}"
    }
    val availableVersion = ext.versionName.ifBlank {
        ext.versionCode.toString()
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = ext.iconUrl,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ext.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(
                        text = candidate.provenance(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                VerdictChip(ui.compatibility, ui.compatibilitySubject)
            }

            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Installed $installedVersion → $availableVersion",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    ext.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            when {
                blocked -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        candidate.blockedReasons.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                ui.validated != null -> {
                    Spacer(Modifier.height(8.dp))
                    when (val decision = ui.validated.decision) {
                        GateDecision.Allowed -> Button(
                            onClick = {
                                viewModel.install(ext.packageName)
                            },
                            enabled = state.busyPackage == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Install update")
                        }
                        is GateDecision.RequiresConfirmation -> OutlinedButton(
                            onClick = { viewModel.confirmAndInstall(ext.packageName) },
                            enabled = state.busyPackage == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Review & install (${decision.reasons.size} note(s))")
                        }
                        is GateDecision.Blocked -> Text(
                            decision.reasons.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                else -> {
                    val inQueue = state.queue.any {
                        it.task.packageName == ext.packageName
                    }
                    Spacer(Modifier.height(8.dp))
                    if (inQueue) {
                        Text(
                            "In download queue",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Button(
                            onClick = { viewModel.enqueueUpdate(ui) },
                            enabled = state.busyPackage == null,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Update") }
                    }
                }
            }

            // Validation progress for completed downloads.
            val queueItem = state.queue.firstOrNull { it.task.packageName == ext.packageName }
            if (queueItem?.task?.state == DownloadState.COMPLETED && ui.validated == null) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { viewModel.validateCompleted(ext.packageName) },
                    enabled = state.busyPackage == null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Validate download") }
            }
        }
    }
}

@Composable
private fun VerdictChip(verdict: CompatibilityVerdict, subject: String?) {
    val (label, container, content) = when (verdict) {
        CompatibilityVerdict.COMPATIBLE -> Triple(
            "Compatible",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        CompatibilityVerdict.INCOMPATIBLE, CompatibilityVerdict.UNSUPPORTED -> Triple(
            "Incompatible",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        CompatibilityVerdict.PARTIAL -> Triple(
            "Partial",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        CompatibilityVerdict.UNKNOWN -> Triple(
            "Unknown",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    StatusChip(label = label, containerColor = container, contentColor = content)
}

// --- Queue -----------------------------------------------------------------

@Composable
private fun QueueTab(state: UpdateCenterUiState, viewModel: UpdateCenterViewModel) {
    if (state.queue.isEmpty()) {
        EmptyState(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            title = "Queue is empty",
            description = "Downloads you start will appear here with progress, " +
                "pause/resume, retry and cancellation controls.",
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.queue, key = { it.task.packageName }) { item ->
            val task = item.task
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            task.packageName.substringAfterLast('.'),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        StateChip(task.state)
                    }

                    if (task.state == DownloadState.DOWNLOADING ||
                        task.state == DownloadState.PAUSED ||
                        (task.state == DownloadState.QUEUED && task.bytesDownloaded > 0)
                    ) {
                        Spacer(Modifier.height(8.dp))
                        val progress = if (task.totalBytes > 0) {
                            (task.bytesDownloaded.toFloat() / task.totalBytes)
                                .coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = buildString {
                                append(formatBytes(task.bytesDownloaded))
                                if (task.totalBytes > 0) {
                                    append(" / ").append(formatBytes(task.totalBytes))
                                    append(" · ").append((progress * 100).toInt()).append('%')
                                }
                                item.speedBytesPerSecond?.let {
                                    append(" · ").append(formatBytes(it)).append("/s")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    task.lastError?.let { err ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (task.state) {
                            DownloadState.DOWNLOADING -> {
                                TextButton(onClick = { viewModel.pause(task.packageName) }) {
                                    Text("Pause")
                                }
                                TextButton(onClick = { viewModel.cancel(task.packageName) }) {
                                    Text("Cancel")
                                }
                            }
                            DownloadState.QUEUED -> {
                                TextButton(onClick = { viewModel.pause(task.packageName) }) {
                                    Text("Pause")
                                }
                                TextButton(onClick = { viewModel.cancel(task.packageName) }) {
                                    Text("Cancel")
                                }
                            }
                            DownloadState.PAUSED -> {
                                TextButton(onClick = { viewModel.resume(task.packageName) }) {
                                    Text("Resume")
                                }
                                TextButton(onClick = { viewModel.cancel(task.packageName) }) {
                                    Text("Cancel")
                                }
                            }
                            DownloadState.FAILED -> {
                                TextButton(onClick = { viewModel.retry(task.packageName) }) {
                                    Text("Retry")
                                }
                                TextButton(onClick = { viewModel.clear(task.packageName) }) {
                                    Text("Dismiss")
                                }
                            }
                            DownloadState.CANCELLED -> {
                                TextButton(onClick = { viewModel.retry(task.packageName) }) {
                                    Text("Restart")
                                }
                                TextButton(onClick = { viewModel.clear(task.packageName) }) {
                                    Text("Dismiss")
                                }
                            }
                            DownloadState.COMPLETED -> {
                                Text(
                                    "Validated artifact ready — install from Available",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                TextButton(onClick = { viewModel.clear(task.packageName) }) {
                                    Text("Dismiss")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StateChip(state: DownloadState) {
    val (label, container, content) = when (state) {
        DownloadState.QUEUED -> Triple(
            "Queued",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DownloadState.DOWNLOADING -> Triple(
            "Downloading",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        DownloadState.PAUSED -> Triple(
            "Paused",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DownloadState.FAILED -> Triple(
            "Failed",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        DownloadState.CANCELLED -> Triple(
            "Cancelled",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DownloadState.COMPLETED -> Triple(
            "Downloaded",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
    StatusChip(label = label, containerColor = container, contentColor = content)
}

// --- History ---------------------------------------------------------------

@Composable
private fun HistoryTab(entries: List<UpdateHistoryEntry>) {
    if (entries.isEmpty()) {
        EmptyState(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            title = "No history yet",
            description = "Every download, validation, installation request and " +
                "result is recorded here — downloads and installs are never mixed up.",
        )
        return
    }
    val timeFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(entries, key = { it.id }) { entry ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                HistoryKindChip(entry.kind)
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.packageName.substringAfterLast('.'),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        entry.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    timeFormat.format(Date(entry.at)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HistoryKindChip(kind: UpdateEventKind) {
    val (label, container, content) = when (kind) {
        UpdateEventKind.QUEUED -> Triple(
            "Queued",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        UpdateEventKind.DOWNLOADED -> Triple(
            "Downloaded",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
        UpdateEventKind.VALIDATED -> Triple(
            "Validated",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        UpdateEventKind.VALIDATION_FAILED -> Triple(
            "Validation failed",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        UpdateEventKind.INSTALL_REQUESTED -> Triple(
            "Install requested",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        UpdateEventKind.INSTALLED -> Triple(
            "Installed",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        UpdateEventKind.INSTALL_FAILED -> Triple(
            "Install failed",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        UpdateEventKind.CANCELLED -> Triple(
            "Cancelled",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        UpdateEventKind.DOWNLOAD_FAILED -> Triple(
            "Download failed",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
    }
    StatusChip(label = label, containerColor = container, contentColor = content)
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
