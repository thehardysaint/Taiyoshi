package app.taiyoshi.feature.explore

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.EmptyState
import app.taiyoshi.core.designsystem.component.LoadingState
import app.taiyoshi.core.designsystem.component.StatusChip
import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import app.taiyoshi.domain.repositories.CatalogQuery

@Composable
fun ExploreScreen(viewModel: ExploreViewModel) {
    val state by viewModel.state.collectAsState()
    var selected by remember { mutableStateOf<ExploreItem?>(null) }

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

        // Sort
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                CatalogQuery.Sort.NAME_ASC to "Name A→Z",
                CatalogQuery.Sort.NAME_DESC to "Name Z→A",
                CatalogQuery.Sort.VERSION_ASC to "Version ↑",
                CatalogQuery.Sort.VERSION_DESC to "Version ↓",
            ).forEach { (sort, label) ->
                FilterChip(
                    selected = state.sort == sort,
                    onClick = { viewModel.setSort(sort) },
                    label = { Text(label) },
                )
            }
        }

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
                items(state.items, key = { it.entry.extension.packageName }) { item ->
                    ExtensionCard(
                        item = item,
                        repositoryName = state.repositoryNames[item.entry.extension.repositoryId],
                        onClick = { selected = item },
                    )
                }
            }
        }
    }

    selected?.let { item ->
        DetailsDialog(
            item = item,
            repositoryName = state.repositoryNames[item.entry.extension.repositoryId],
            activeReaderLabel = state.activeReader?.label,
            onDismiss = { selected = null },
        )
    }
}

@Composable
private fun ExtensionCard(
    item: ExploreItem,
    repositoryName: String?,
    onClick: () -> Unit,
) {
    val ext = item.entry.extension
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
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
                if (item.entry.hasDuplicate) {
                    StatusChip(
                        label = "dup",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                VerdictChip(item.verdict)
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
                    text = "v${ext.versionName} · ${ext.sources.size} source(s)" +
                        (ext.extensionLib?.let { " · lib $it" } ?: ""),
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

@Composable
private fun VerdictChip(verdict: CompatibilityVerdict?) {
    val (label, container, content) = when (verdict) {
        CompatibilityVerdict.COMPATIBLE -> Triple(
            "Works",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        CompatibilityVerdict.INCOMPATIBLE -> Triple(
            "Won't work",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        CompatibilityVerdict.PARTIALLY_COMPATIBLE -> Triple(
            "Partial",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
        CompatibilityVerdict.UNSUPPORTED -> Triple(
            "Unsupported",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        CompatibilityVerdict.UNKNOWN, null -> Triple(
            "Unknown",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    StatusChip(label = label, containerColor = container, contentColor = content)
}

@Composable
private fun DetailsDialog(
    item: ExploreItem,
    repositoryName: String?,
    activeReaderLabel: String?,
    onDismiss: () -> Unit,
) {
    val ext = item.entry.extension
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ext.name) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                androidx.compose.foundation.rememberScrollState().let { scroll ->
                    androidx.compose.foundation.verticalScroll(scroll) {
                        DetailLine("Package", ext.packageName)
                        DetailLine("Version", "${ext.versionName} (${ext.versionCode})")
                        DetailLine("Language", ext.language)
                        DetailLine("Repository", repositoryName ?: ext.repositoryId)
                        ext.description?.let { DetailLine("Description", it) }
                        ext.extensionLib?.let { DetailLine("Extension lib", it) }
                        ext.contentWarning?.name?.takeIf { it != "UNSPECIFIED" }
                            ?.let { DetailLine("Content", it) }
                        ext.signingKeyFingerprint?.let {
                            DetailLine("Repo signing key", it.take(24) + "…")
                        }
                        DetailLine("Download", ext.apkUrl ?: ext.apkName)
                        DetailLine(
                            "Sources",
                            ext.sources.joinToString("\n") { src ->
                                "${src.name} (${src.language})" +
                                    (src.mirrors.size > 1 ? " +${src.mirrors.size - 1} mirrors" : "")
                            }.ifBlank { "—" },
                        )
                        DetailLine(
                            "Compatibility",
                            buildString {
                                append(activeReaderLabel?.let { "for $it: " } ?: "no reader selected: ")
                                append(
                                    when (item.verdict) {
                                        CompatibilityVerdict.COMPATIBLE -> "compatible"
                                        CompatibilityVerdict.INCOMPATIBLE -> "incompatible"
                                        CompatibilityVerdict.PARTIALLY_COMPATIBLE -> "partially compatible"
                                        CompatibilityVerdict.UNSUPPORTED -> "unsupported"
                                        CompatibilityVerdict.UNKNOWN, null -> "unknown"
                                    },
                                )
                                item.confidence?.let { append(" (${it.name.lowercase()})") }
                            },
                        )
                        if (item.entry.hasDuplicate) {
                            DetailLine(
                                "Duplicates",
                                "Also provided by: " +
                                    item.entry.duplicateRepositoryIds.joinToString(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
