package app.taiyoshi.feature.repositories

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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.EmptyState
import app.taiyoshi.core.designsystem.component.StatusChip
import app.taiyoshi.domain.repositories.Repository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepositoriesScreen(
    viewModel: RepositoriesViewModel,
    onBack: () -> Unit,
) {
    val repos by viewModel.repositories.collectAsState()
    val state by viewModel.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Repositories") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.isBusy) {
                        TextButton(onClick = viewModel::cancelOperation) { Text("Cancel") }
                    }
                    TextButton(
                        onClick = viewModel::refreshAll,
                        enabled = !state.isBusy && repos.isNotEmpty(),
                    ) {
                        if (state.isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.width(18.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text("Refresh all")
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { viewModel.showAddDialog(true) }) {
                Icon(Icons.Outlined.Add, contentDescription = "Add repository")
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            state.message?.let { message ->
                Text(
                    text = message,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (repos.isEmpty()) {
                EmptyState(
                    icon = Icons.Outlined.Add,
                    title = "No repositories",
                    description = "Add an extension repository by URL. Taiyoshi validates " +
                        "the index before accepting it and keeps the last good copy on failure.",
                    actionLabel = "Add repository",
                    onAction = { viewModel.showAddDialog(true) },
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(repos, key = { it.id.value }) { repo ->
                        RepositoryCard(
                            repo = repo,
                            isBusy = state.isBusy,
                            onRefresh = { viewModel.refresh(repo.id) },
                            onEnabledChange = { viewModel.setEnabled(repo.id, it) },
                            onTrustChange = { viewModel.setTrusted(repo.id, it) },
                            onDelete = { viewModel.remove(repo.id) },
                        )
                    }
                }
            }
        }
    }

    if (state.showAddDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.showAddDialog(false) },
            title = { Text("Add repository") },
            text = {
                Column {
                    OutlinedTextField(
                        value = state.addUrl,
                        onValueChange = viewModel::setAddUrl,
                        label = { Text("Repository URL") },
                        placeholder = { Text("https://example.org/repo") },
                        singleLine = true,
                        isError = state.addError != null,
                        supportingText = state.addError?.let { { Text(it) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = state.addName,
                        onValueChange = viewModel::setAddName,
                        label = { Text("Display name (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.probe?.let { probe ->
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Detected ${probe.format.name} · ${probe.extensionCount} extension(s)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Name: ${probe.name}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        probe.signingKeyFingerprint?.let { fp ->
                            Text(
                                text = "Signing key: ${fp.take(16)}…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "Confirm to add — you can remove it at any time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.isBusy || state.isProbing) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (state.isBusy) "Fetching index…" else "Probing repository…",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                when {
                    state.probe != null -> TextButton(
                        onClick = viewModel::confirmAddRepository,
                        enabled = !state.isBusy,
                    ) { Text("Add") }
                    else -> TextButton(
                        onClick = viewModel::probeRepository,
                        enabled = !state.isProbing && state.addUrl.isNotBlank(),
                    ) { Text(if (state.isProbing) "Checking…" else "Check") }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.showAddDialog(false) }) { Text("Cancel") }
            },
        )
    }
}

private fun formatSyncTime(epochMillis: Long): String {
    val formatter = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
    formatter.timeZone = java.util.TimeZone.getDefault()
    return formatter.format(java.util.Date(epochMillis))
}

@Composable
private fun RepositoryCard(
    repo: Repository,
    isBusy: Boolean,
    onRefresh: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onTrustChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(repo.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(
                        text = repo.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onRefresh, enabled = !isBusy) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    repo.lastError != null -> StatusChip(
                        label = "Error",
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    repo.lastGoodSyncAt != null -> StatusChip(
                        label = "Synced",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    else -> StatusChip(
                        label = "Pending",
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Enabled", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(4.dp))
                    Switch(checked = repo.enabled, onCheckedChange = onEnabledChange)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = buildString {
                        repo.lastIndexFormat?.let { append(it) }
                        repo.lastGoodSyncAt?.let {
                            if (isNotEmpty()) append(" · ")
                            append("last sync ")
                            append(formatSyncTime(it))
                        } ?: run {
                            if (isNotEmpty()) append(" · ")
                            append("never synced")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                repo.signingKeyFingerprint?.let { fp ->
                    Text(
                        text = "key ${fp.take(8)}…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            repo.lastError?.let { error ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Trusted", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(4.dp))
                    Switch(checked = repo.userTrusted, onCheckedChange = onTrustChange)
                }
                TextButton(onClick = onDelete) {
                    Text(
                        text = "Remove",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
