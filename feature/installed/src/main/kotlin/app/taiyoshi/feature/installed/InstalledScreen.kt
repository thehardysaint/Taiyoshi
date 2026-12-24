package app.taiyoshi.feature.installed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.EmptyState
import app.taiyoshi.core.designsystem.component.ErrorState
import app.taiyoshi.core.designsystem.component.StatusChip
import app.taiyoshi.domain.updates.DownloadState
import app.taiyoshi.domain.updates.UpdateStatus

@Composable
fun InstalledScreen(
    viewModel: InstalledViewModel,
    onOpenUpdateCenter: () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.installError) {
        state.installError?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissInstallError()
        }
    }

    LaunchedEffect(state.checkMessage) {
        state.checkMessage?.let { snackbar.showSnackbar(it) }
    }

    ScaffoldLike(
        snackbar = snackbar,
        hasUpdates = state.availableCount > 0 || state.hasQueuedUpdates,
        onOpenUpdateCenter = onOpenUpdateCenter,
    ) {
        when {
            state.isLoading && state.entries.isEmpty() && state.error == null ->
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }

            state.error != null && state.entries.isEmpty() ->
                ErrorState(
                    title = "Couldn't read installed extensions",
                    description = state.error ?: "Unknown error",
                    onRetry = viewModel::refresh,
                )

            state.entries.isEmpty() ->
                EmptyState(
                    icon = Icons.Outlined.Extension,
                    title = "No extensions installed",
                    description = if (state.discoveryLimited) {
                        "Android package visibility limits which extension packages Taiyoshi " +
                            "can see on this device. Extensions installed by your reader may " +
                            "not be listed — Taiyoshi does not request broad package access."
                    } else {
                        "Extensions installed by your reader app will appear here, " +
                            "along with their update status."
                    },
                )

            else -> InstalledList(state, viewModel)
        }
    }
}

@Composable
private fun ScaffoldLike(
    snackbar: SnackbarHostState,
    hasUpdates: Boolean,
    onOpenUpdateCenter: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Installed extensions", style = MaterialTheme.typography.titleLarge)
            if (hasUpdates) {
                TextButton(onClick = onOpenUpdateCenter) { Text("Update Center") }
            }
        }
        content()
        SnackbarHost(hostState = snackbar, modifier = Modifier.padding(8.dp))
    }
}

@Composable
private fun InstalledList(state: InstalledUiState, viewModel: InstalledViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = viewModel::checkForUpdates,
                    enabled = !state.isChecking,
                    modifier = Modifier.weight(1f),
                ) {
                    if (state.isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .width(16.dp)
                                .height(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Check for updates")
                    }
                }
            }
        }

        item {
            ReaderSelectionRow(state, viewModel)
        }

        if (state.discoveryLimited) {
            item {
                Text(
                    text = "Package visibility is limited: only readers declared in " +
                        "Taiyoshi's queries are visible. Broad package access is not requested.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(state.entries, key = { it.extension.packageName }) { entry ->
            InstalledRow(entry, viewModel)
        }
    }
}

@Composable
private fun ReaderSelectionRow(state: InstalledUiState, viewModel: InstalledViewModel) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = if (state.selectedReaderPackage != null) {
                "Selected reader: ${state.selectedReaderPackage}"
            } else if (state.readerApps.isNotEmpty()) {
                "Detected readers: " + state.readerApps.joinToString { it.label }
            } else {
                "No reader detected — select one manually"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.readerApps.isNotEmpty() || state.selectedReaderPackage != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.readerApps.forEach { reader ->
                    val selected = state.selectedReaderPackage == reader.packageName
                    TextButton(onClick = {
                        viewModel.selectReader(if (selected) null else reader.packageName)
                    }) {
                        Text(if (selected) "✓ ${reader.label}" else reader.label)
                    }
                }
                if (state.selectedReaderPackage != null &&
                    state.readerApps.none { it.packageName == state.selectedReaderPackage }
                ) {
                    Text(
                        text = state.selectedReaderPackage ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun InstalledRow(entry: InstalledEntry, viewModel: InstalledViewModel) {
    val ext = entry.extension
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = ext.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = ext.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                StatusChipFor(entry.status)
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Installed v${ext.versionName}" +
                        (entry.candidate?.available?.let { " → v${it.versionName}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                when {
                    entry.downloadState == DownloadState.DOWNLOADING ||
                        entry.downloadState == DownloadState.QUEUED ||
                        entry.downloadState == DownloadState.PAUSED -> Text(
                        text = when (entry.downloadState) {
                            DownloadState.PAUSED -> "Download paused — resume in Update Center"
                            else -> "Downloading… (Update Center)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    entry.downloadState == DownloadState.COMPLETED -> Text(
                        text = "Downloaded — install in Update Center",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    entry.status == UpdateStatus.UPDATE_AVAILABLE -> Button(
                        onClick = { viewModel.install(entry) },
                        enabled = viewModel.state.value.installingPackage == null,
                    ) {
                        Text("Update")
                    }
                    entry.status == UpdateStatus.UPDATE_BLOCKED -> Text(
                        text = entry.blockedReasons.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    entry.status == UpdateStatus.NOT_IN_INDEX -> Text(
                        text = "Not in any index",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun StatusChipFor(status: UpdateStatus) {
    val (label, container, content) = when (status) {
        UpdateStatus.UP_TO_DATE ->
            Triple("Up to date", MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.onSecondaryContainer)
        UpdateStatus.UPDATE_AVAILABLE ->
            Triple("Update", MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.onPrimaryContainer)
        UpdateStatus.UPDATE_BLOCKED ->
            Triple("Blocked", MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer)
        UpdateStatus.NOT_IN_INDEX, UpdateStatus.UNKNOWN ->
            Triple("Unknown", MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurfaceVariant)
    }
    StatusChip(label = label, containerColor = container, contentColor = content)
}
