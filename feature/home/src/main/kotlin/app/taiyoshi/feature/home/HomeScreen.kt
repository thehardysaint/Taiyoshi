package app.taiyoshi.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.EmptyState
import app.taiyoshi.core.designsystem.component.ErrorState
import app.taiyoshi.core.designsystem.component.SectionHeader
import app.taiyoshi.core.designsystem.component.StatusChip

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenRepositories: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenInstalled: () -> Unit,
    onOpenUpdateCenter: () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()

    when {
        state.isLoading && state.repositories.isEmpty() && state.error == null -> {
            LoadingHome()
        }
        state.error != null && state.repositories.isEmpty() -> {
            ErrorState(
                title = "Couldn't load your extensions",
                description = state.error ?: "Unknown error",
                onRetry = viewModel::refresh,
            )
        }
        else -> HomeContent(
            state = state,
            onRefresh = viewModel::refreshRepositories,
            onOpenRepositories = onOpenRepositories,
            onOpenExplore = onOpenExplore,
            onOpenInstalled = onOpenInstalled,
            onOpenUpdateCenter = onOpenUpdateCenter,
        )
    }
}

@Composable
private fun LoadingHome() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Reading installed extensions…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HomeContent(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onOpenRepositories: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenInstalled: () -> Unit,
    onOpenUpdateCenter: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        // Introduction
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = "Taiyoshi",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Independent extension ecosystem manager for " +
                        "Tachiyomi and its forks — discover, validate, " +
                        "update, and build extensions.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        // Stats
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatCard(
                modifier = Modifier.weight(1f),
                value = state.installedCount.toString(),
                label = "Installed",
            )
            StatCard(
                modifier = Modifier.weight(1f),
                value = state.updateCount.toString(),
                label = "Updates",
                highlight = state.updateCount > 0,
            )
            StatCard(
                modifier = Modifier.weight(1f),
                value = state.repositories.size.toString(),
                label = "Repositories",
            )
        }

        // Quick actions
        SectionHeader(title = "Quick actions")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickAction(
                modifier = Modifier.weight(1f),
                icon = { Icon(Icons.Outlined.CloudSync, contentDescription = null) },
                label = if (state.isRefreshing) "Refreshing…" else "Refresh repos",
                enabled = !state.isRefreshing,
                onClick = onRefresh,
            )
            QuickAction(
                modifier = Modifier.weight(1f),
                icon = { Icon(Icons.Outlined.Explore, contentDescription = null) },
                label = "Explore",
                onClick = onOpenExplore,
            )
            QuickAction(
                modifier = Modifier.weight(1f),
                icon = { Icon(Icons.Outlined.SystemUpdateAlt, contentDescription = null) },
                label = "Updates",
                onClick = onOpenUpdateCenter,
            )
        }

        state.lastRefreshMessage?.let { message ->
            Text(
                text = message,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        if (state.blockedCount > 0) {
            Text(
                text = "$state.blockedCount update(s) blocked by trust or compatibility checks — " +
                    "review them under Installed.",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        // Readers
        SectionHeader(title = "Reader apps detected")
        if (state.readerApps.isEmpty()) {
            Text(
                text = "No compatible reader found. Install Mihon, Tachiyomi, or a fork " +
                    "to use installed extensions.",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.readerApps.forEach { reader ->
                    StatusChip(
                        label = "${reader.label} ${reader.versionName}",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        // Repository health
        SectionHeader(
            title = "Repository health",
            actionLabel = "Manage",
            onAction = onOpenRepositories,
        )
        if (state.repositories.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Add,
                title = "No repositories yet",
                description = "Add an extension repository to start discovering extensions.",
                actionLabel = "Add repository",
                onAction = onOpenRepositories,
                modifier = Modifier.height(260.dp),
            )
        } else {
            state.repositories.forEach { repo ->
                RepositoryHealthRow(repo)
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StatCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = if (highlight) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = if (highlight) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuickAction(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Card(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            icon()
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun RepositoryHealthRow(repo: RepositoryHealthUi) {
    val (container, content) = when (repo.status) {
        RepositoryHealthUi.Status.OK ->
            MaterialTheme.colorScheme.secondaryContainer to
            MaterialTheme.colorScheme.onSecondaryContainer
        RepositoryHealthUi.Status.ERROR ->
            MaterialTheme.colorScheme.errorContainer to
            MaterialTheme.colorScheme.onErrorContainer
        RepositoryHealthUi.Status.NEVER_SYNCED, RepositoryHealthUi.Status.DISABLED ->
            MaterialTheme.colorScheme.surfaceContainerHigh to
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(repo.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = repo.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(8.dp))
        StatusChip(
            label = when (repo.status) {
                RepositoryHealthUi.Status.OK -> "OK"
                RepositoryHealthUi.Status.ERROR -> "Error"
                RepositoryHealthUi.Status.NEVER_SYNCED -> "Pending"
                RepositoryHealthUi.Status.DISABLED -> "Off"
            },
            containerColor = container,
            contentColor = content,
        )
    }
}
