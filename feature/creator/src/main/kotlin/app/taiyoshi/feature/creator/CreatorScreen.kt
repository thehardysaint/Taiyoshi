package app.taiyoshi.feature.creator

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DesignServices
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.SectionHeader

@Composable
fun CreatorScreen(viewModel: CreatorViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.createdMessage) {
        state.createdMessage?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SectionHeader(title = "Extension Creator")

        when (state.stage) {
            CreatorStage.MODE_SELECT -> ModeSelect(
                onVisual = { viewModel.selectStage(CreatorStage.VISUAL_BUILDER) },
                onDeveloper = { viewModel.selectStage(CreatorStage.DEVELOPER_STUDIO) },
            )

            CreatorStage.VISUAL_BUILDER -> VisualBuilderForm(state, viewModel)
            CreatorStage.DEVELOPER_STUDIO -> DeveloperStudio(state, viewModel)
        }

        SnackbarHost(hostState = snackbar, modifier = Modifier.padding(8.dp))
    }
}

@Composable
private fun ModeSelect(onVisual: () -> Unit, onDeveloper: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = "Choose how you want to build your extension. Both paths " +
                "produce a real, buildable project on disk.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onVisual),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.DesignServices,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        "Visual Builder",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        "No-code form: name it, pick a language, describe your source.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onDeveloper),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
            ),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        "Developer Studio",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        "Manage existing projects and inspect their generated files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun VisualBuilderForm(state: CreatorUiState, viewModel: CreatorViewModel) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        TextButton(onClick = { viewModel.selectStage(CreatorStage.MODE_SELECT) }) {
            Text("← Back")
        }

        OutlinedTextField(
            value = state.displayName,
            onValueChange = viewModel::setDisplayName,
            label = { Text("Extension name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.slug,
            onValueChange = viewModel::setSlug,
            label = { Text("Package slug (lowercase_snake)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.language,
            onValueChange = viewModel::setLanguage,
            label = { Text("Language (en, pt_br, all…)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.sourceName,
            onValueChange = viewModel::setSourceName,
            label = { Text("Source display name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.sourceUrl,
            onValueChange = viewModel::setSourceUrl,
            label = { Text("Source base URL (https://…)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        state.formError?.let { error ->
            Spacer(Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(16.dp))
        Button(
            onClick = viewModel::createProject,
            enabled = !state.isCreating,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.isCreating) {
                CircularProgressIndicator(
                    modifier = Modifier.width(18.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Text("Generate project")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DeveloperStudio(state: CreatorUiState, viewModel: CreatorViewModel) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        TextButton(onClick = { viewModel.selectStage(CreatorStage.MODE_SELECT) }) {
            Text("← Back")
        }

        if (state.projects.isEmpty()) {
            Text(
                text = "No projects yet. Create one with the Visual Builder — " +
                    "generated projects appear here with their full file tree.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        state.projects.forEach { project ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { viewModel.openProject(project.slug) },
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(project.slug, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${project.fileCount} files · ${project.rootPath}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { viewModel.deleteProject(project.slug) }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        state.selectedProject?.let { project ->
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(project.slug, style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = viewModel::closeProject) { Text("Close") }
            }
            state.projectTree.forEach { (path, size) ->
                Text(
                    text = "$path  (${size} B)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 1.dp),
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}
