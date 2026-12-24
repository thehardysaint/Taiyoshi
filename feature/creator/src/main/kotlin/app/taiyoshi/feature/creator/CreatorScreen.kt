package app.taiyoshi.feature.creator

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.SectionHeader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Visual Extension Creator — guided wizard (M4 §9).
 *
 * Flow: projects → details → source → selectors → test → validate →
 * review → build. Every step shows what it needs and why; errors come
 * from the real validation engine, never from placeholder checks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreatorScreen(viewModel: CreatorViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.clearError()
        }
    }

    // SAF import: read the picked document as text and hand it over.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?.toString(Charsets.UTF_8)
        }.getOrNull()?.let { viewModel.importProject(it) }
    }

    if (state.step == WizardStep.LIST) {
        ProjectListStep(
            state = state,
            viewModel = viewModel,
            onImport = { importLauncher.launch(arrayOf("*/*")) },
        )
        ExportDialog(state = state, viewModel = viewModel)
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            state.project?.name?.ifBlank { "Untitled project" }
                                ?: "Visual Extension Creator",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (state.saving || state.dirty) {
                            Text(
                                if (state.saving) "Saving…" else "Unsaved changes",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { viewModel.backStep() }) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 16.dp)
                                .width(18.dp)
                                .height(18.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            WizardNavBar(state = state, viewModel = viewModel)
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StepChipRow(state = state, viewModel = viewModel)
            when (state.step) {
                WizardStep.DETAILS -> DetailsStep(state, viewModel)
                WizardStep.SOURCE -> SourceStep(state, viewModel)
                WizardStep.SELECTORS -> SelectorsStep(state, viewModel)
                WizardStep.TEST -> TestStep(state, viewModel)
                WizardStep.VALIDATE -> ValidateStep(state, viewModel)
                WizardStep.REVIEW -> ReviewStep(state, viewModel)
                WizardStep.BUILD -> BuildStep(state, viewModel)
                WizardStep.LIST -> Unit
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    ExportDialog(state = state, viewModel = viewModel)
}

@Composable
private fun StepChipRow(state: CreatorUiState, viewModel: CreatorViewModel) {
    val steps = WizardStep.entries.filter { it != WizardStep.LIST }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        steps.forEach { step ->
            val selected = step == state.step
            TextButton(
                onClick = { viewModel.selectStep(step) },
                modifier = Modifier.height(32.dp),
            ) {
                Text(
                    step.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                )
            }
        }
    }
}

@Composable
private fun WizardNavBar(state: CreatorUiState, viewModel: CreatorViewModel) {
    val hasNext = state.step != WizardStep.BUILD && state.step != WizardStep.LIST
    val isLast = state.step == WizardStep.BUILD
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = { viewModel.backStep() }, enabled = state.step != WizardStep.LIST) {
            Text("Back")
        }
        if (isLast) {
            Text(
                "End of flow",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline,
            )
        } else if (hasNext) {
            Button(onClick = { viewModel.nextStep() }) {
                Text("Next")
                Icon(Icons.Outlined.ArrowForward, contentDescription = null)
            }
        }
    }
}

// ------------------------------------------------------------ list step

@Composable
private fun ProjectListStep(
    state: CreatorUiState,
    viewModel: CreatorViewModel,
    onImport: () -> Unit,
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(title = "Visual Extension Creator")

        Text(
            "Build a tachiyomi-family extension by describing the site — no Kotlin " +
                "required. Projects autosave, validate honestly, and only build " +
                "through a configured remote build service.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.newProject() }) { Text("New project") }
            OutlinedButton(onClick = onImport) { Text("Import config") }
        }

        if (state.projects.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "No projects yet — create one to start the guided flow.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        state.projects.forEach { project ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(project.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        project.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        "rev ${project.revision} · updated ${dateFormat.format(Date(project.updatedAt))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.openProject(project.id) }) { Text("Open") }
                        OutlinedButton(onClick = {
                            renameId = project.id
                            renameDraft = project.name
                        }) { Text("Rename") }
                        OutlinedButton(onClick = { viewModel.duplicateProject(project.id) }) {
                            Text("Duplicate")
                        }
                        TextButton(onClick = { deleteId = project.id }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    renameId?.let { id ->
        AlertDialog(
            onDismissRequest = { renameId = null },
            title = { Text("Rename project") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text("Name") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameProject(id, renameDraft)
                    renameId = null
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameId = null }) { Text("Cancel") }
            },
        )
    }

    deleteId?.let { id ->
        val name = state.projects.firstOrNull { it.id == id }?.name ?: "this project"
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("Delete “$name”?") },
            text = {
                Text(
                    "The project, its history snapshots and settings are removed " +
                        "permanently. Export it first if you might need it later.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteProject(id)
                    deleteId = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = null }) { Text("Keep") }
            },
        )
    }
}

// --------------------------------------------------------- export sheet

@Composable
private fun ExportDialog(state: CreatorUiState, viewModel: CreatorViewModel) {
    val json = state.exportedJson ?: return
    @Suppress("DEPRECATION")
    val clipboard = LocalContext.current
        .getSystemService(android.content.Context.CLIPBOARD_SERVICE)
        as android.content.ClipboardManager
    AlertDialog(
        onDismissRequest = { viewModel.dismissExport() },
        title = { Text("Export project config") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Portable JSON document. It contains configuration only — " +
                        "never executable code.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    json.take(1_500) + if (json.length > 1_500) "\n…" else "",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .verticalScroll(rememberScrollState()),
                )
                OutlinedButton(onClick = {
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("taiyoshi-project", json),
                    )
                }) { Text("Copy to clipboard") }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.dismissExport() }) { Text("Close") }
        },
    )
}
