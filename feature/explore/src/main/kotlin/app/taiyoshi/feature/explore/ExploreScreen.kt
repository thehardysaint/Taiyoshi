package app.taiyoshi.feature.explore

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.EmptyState
import app.taiyoshi.core.designsystem.component.LoadingState
import app.taiyoshi.domain.extensions.AvailableExtension

@Composable
fun ExploreScreen(viewModel: ExploreViewModel) {
    val state by viewModel.state.collectAsState()

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::setQuery,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Search extensions, packages, sources…") },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search") },
            singleLine = true,
        )

        // Filters
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            state.languages.forEach { lang ->
                FilterChip(
                    selected = state.languageFilter == lang,
                    onClick = {
                        viewModel.setLanguageFilter(
                            if (state.languageFilter == lang) null else lang,
                        )
                    },
                    label = { Text(lang) },
                )
            }
            if (state.languages.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "NSFW",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                    )
                    Switch(
                        checked = state.includeNsfw,
                        onCheckedChange = viewModel::setIncludeNsfw,
                    )
                }
            }
        }

        when {
            state.isLoading -> LoadingState(message = "Loading catalog…")

            !state.hasRepositories -> EmptyState(
                icon = Icons.Outlined.Search,
                title = "Catalog is empty",
                description = "Add a repository and refresh it — discovered extensions " +
                    "will appear here for browsing and search.",
            )

            state.results.isEmpty() -> EmptyState(
                icon = Icons.Outlined.Search,
                title = "No matches",
                description = "Nothing in the cached catalog matches your filters.",
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.results, key = { it.packageName }) { ext ->
                    ExtensionCard(ext, state.repositoryNames[ext.repositoryId])
                }
            }
        }
    }
}

@Composable
private fun ExtensionCard(ext: AvailableExtension, repositoryName: String?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = ext.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = ext.language,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = ext.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "v${ext.versionName} · ${ext.sources.size} source(s)",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (repositoryName != null) {
                    Text(
                        text = repositoryName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (ext.nsfw) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "NSFW",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
