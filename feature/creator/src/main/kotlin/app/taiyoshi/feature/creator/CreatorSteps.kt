package app.taiyoshi.feature.creator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.extract.FullExtraction
import app.taiyoshi.domain.creator.project.Capability
import app.taiyoshi.domain.creator.project.Ecosystem
import app.taiyoshi.domain.creator.project.ExtractionConfig
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.PaginationType
import app.taiyoshi.domain.creator.validate.IssueSeverity
import app.taiyoshi.domain.creator.validate.ValidationReport
import app.taiyoshi.domain.creator.validate.ValidationIssue

// ============================================================ details

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailsStep(state: CreatorUiState, viewModel: CreatorViewModel) {
    val project = state.project ?: return
    val report = remember(project) { app.taiyoshi.domain.creator.validate.ProjectValidator.validate(project) }

    Section("Project details") {
        TextField("Name", project.name) { v -> viewModel.editProject { p -> p.copy(name = v) } }
        FieldIssues(report, "name")

        TextField("Package identifier", project.packageName) { v ->
            viewModel.editProject { p -> p.copy(packageName = v) }
        }
        FieldIssues(report, "packageName")
        Hint("e.g. eu.kanade.tachiyomi.extension.en.example_site — lowercase, dot-separated.")

        TextField("Language", project.language) { v ->
            viewModel.editProject { p -> p.copy(language = v.lowercase()) }
        }
        FieldIssues(report, "language")

        TextField("Base URL", project.baseUrl) { v ->
            viewModel.editProject { p -> p.copy(baseUrl = v.trim()) }
        }
        FieldIssues(report, "baseUrl")
        Hint("Only http(s) hosts you are authorized to access; SSRF-guarded tests enforce it.")

        TextField("Author", project.author) { v -> viewModel.editProject { p -> p.copy(author = v) } }
        TextField("Description", project.description) { v ->
            viewModel.editProject { p -> p.copy(description = v) }
        }
        TextField("Icon URL (optional)", project.iconUrl ?: "") { v ->
            viewModel.editProject { p -> p.copy(iconUrl = v.ifBlank { null }) }
        }
        FieldIssues(report, "iconUrl")
    }

    Section("Ecosystem") {
        ChoiceField(
            label = "Target ecosystem",
            options = Ecosystem.entries.map { it.id to it.displayName },
            selectedId = project.ecosystem.id,
        ) { id ->
            Ecosystem.fromId(id)?.let { eco -> viewModel.editProject { p -> p.copy(ecosystem = eco) } }
        }
        Hint(project.ecosystem.note)
        Hint("Generated projects target the classic HttpSource API — do not assume every " +
            "fork shares identical extension APIs.")
    }

    Section("Versioning") {
        TextField("Version code", project.extensionVersionCode.toString()) { v ->
            v.toIntOrNull()?.let { n -> viewModel.editProject { p -> p.copy(extensionVersionCode = n) } }
        }
        FieldIssues(report, "extensionVersionCode")
        TextField("Version name", project.extensionVersionName) { v ->
            viewModel.editProject { p -> p.copy(extensionVersionName = v) }
        }
        FieldIssues(report, "extensionVersionName")
        Hint("The generated manifest combines these with the lib version (1.6.N / 1.4.N).")
    }

    Section("Capabilities") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Capability.entries.forEach { cap ->
                val checked = cap in project.capabilities
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { on ->
                            viewModel.editProject { p ->
                                val next = p.capabilities.toMutableSet()
                                if (on) next += cap else next -= cap
                                p.copy(capabilities = next)
                            }
                        },
                    )
                    Text(cap.displayName, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        FieldIssues(report, "capabilities")
        Hint("Declare only what your selectors actually support — the validator " +
            "cross-checks capabilities against configuration.")
    }
}

// ============================================================= source

@Composable
fun SourceStep(state: CreatorUiState, viewModel: CreatorViewModel) {
    val project = state.project ?: return
    val report = remember(project) { app.taiyoshi.domain.creator.validate.ProjectValidator.validate(project) }

    Section("Listing endpoints") {
        TextField(
            "Search URL pattern",
            project.searchUrlPattern ?: "",
            placeholder = "/search?q={query}&page={page}",
        ) { v ->
            viewModel.editProject { p -> p.copy(searchUrlPattern = v.ifBlank { null }) }
        }
        FieldIssues(report, "searchUrlPattern")

        TextField(
            "Popular listing pattern",
            project.popular?.urlPattern ?: "",
            placeholder = "/popular?page={page}",
        ) { v ->
            viewModel.editProject { p -> p.copy(popular = v.trim().takeIf { s -> s.isNotBlank() }?.let { url ->
                app.taiyoshi.domain.creator.project.ListingConfig(url)
            }) }
        }
        FieldIssues(report, "popular")

        TextField(
            "Latest listing pattern",
            project.latest?.urlPattern ?: "",
            placeholder = "/latest?page={page}",
        ) { v ->
            viewModel.editProject { p -> p.copy(latest = v.trim().takeIf { s -> s.isNotBlank() }?.let { url ->
                app.taiyoshi.domain.creator.project.ListingConfig(url)
            }) }
        }
        FieldIssues(report, "latest")
        Hint("{query} and {page} are substituted at request time; patterns are relative " +
            "to the base URL.")
    }

    Section("Pagination") {
        ChoiceField(
            "Mode",
            PaginationType.entries.map { it.id to it.displayName },
            project.pagination.type.id,
        ) { id ->
            PaginationType.fromId(id)?.let { t ->
                viewModel.editProject { p -> p.copy(pagination = p.pagination.copy(type = t)) }
            }
        }
        TextField("Start page", project.pagination.startPage.toString()) { v ->
            v.toIntOrNull()?.let { n ->
                if (n in 0..10_000) {
                    viewModel.editProject { p -> p.copy(pagination = p.pagination.copy(startPage = n)) }
                }
            }
        }
        if (project.pagination.type == PaginationType.NEXT_LINK) {
            TextField(
                "Next-link selector",
                project.pagination.nextSelector ?: "",
                placeholder = "a.next",
            ) { v ->
                viewModel.editProject { p ->
                    p.copy(pagination = p.pagination.copy(nextSelector = v.ifBlank { null }))
                }
            }
        }
        Hint("PAGE_PARAM keeps {page} in the URL pattern; NEXT_LINK follows the " +
            "on-page “next” element.")
    }
}

// ========================================================== selectors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SelectorsStep(state: CreatorUiState, viewModel: CreatorViewModel) {
    val project = state.project ?: return
    val config = project.extraction ?: ExtractionConfig()
    val report = remember(project) { app.taiyoshi.domain.creator.validate.ProjectValidator.validate(project) }

    fun set(transform: (ExtractionConfig) -> ExtractionConfig) {
        viewModel.editProject { p -> p.copy(extraction = transform(p.extraction ?: ExtractionConfig())) }
    }

    Section("Manga list (listing pages)") {
        TextField("Entry selector", config.list?.entrySelector ?: "", placeholder = "div.manga") { v ->
            set { c ->
                c.copy(list = (c.list ?: defaultList()).copy(entrySelector = v))
            }
        }
        FieldIssues(report, "list.entrySelector")
        config.list?.let { list ->
            RuleEditor("Title rule", list.title) { r ->
                if (r != null) set { c -> c.copy(list = list.copy(title = r)) }
            }
            RuleEditor("URL rule", list.url) { r ->
                if (r != null) set { c -> c.copy(list = list.copy(url = r)) }
            }
            RuleEditor("Cover rule (optional)", list.cover, nullable = true) { r ->
                set { c -> c.copy(list = list.copy(cover = r)) }
            }
        }
    }

    Section("Manga details page") {
        TextField(
            "Scope selector (optional)",
            config.details?.scopeSelector ?: "",
            placeholder = "div#info",
        ) { v ->
            set { c -> c.copy(details = (c.details ?: DetailsDefaults()).copy(scopeSelector = v.ifBlank { null })) }
        }
        val details = config.details
        if (details != null) {
            val d = details
            RuleEditor("Title", d.title, nullable = true) { r -> set { c -> c.copy(details = d.copy(title = r)) } }
            RuleEditor("Cover", d.cover, nullable = true) { r -> set { c -> c.copy(details = d.copy(cover = r)) } }
            RuleEditor("Description", d.description, nullable = true) { r ->
                set { c -> c.copy(details = d.copy(description = r)) }
            }
            RuleEditor("Genres", d.genres, nullable = true) { r ->
                set { c -> c.copy(details = d.copy(genres = r)) }
            }
        } else {
            Button(onClick = { set { c -> c.copy(details = DetailsDefaults()) } }) {
                Text("Add details extraction")
            }
        }
        FieldIssues(report, "details")
    }

    Section("Chapter list") {
        TextField("Entry selector", config.chapters?.entrySelector ?: "", placeholder = "li.chapter") { v ->
            set { c -> c.copy(chapters = (c.chapters ?: ChapterDefaults()).copy(entrySelector = v)) }
        }
        FieldIssues(report, "chapters.entrySelector")
        config.chapters?.let { ch ->
            RuleEditor("Title", ch.title) { r ->
                if (r != null) set { c -> c.copy(chapters = ch.copy(title = r)) }
            }
            RuleEditor("URL", ch.url) { r ->
                if (r != null) set { c -> c.copy(chapters = ch.copy(url = r)) }
            }
        }
    }

    Section("Page images (reader)") {
        val pages = config.pages
        if (pages != null) {
            val pg = pages
            RuleEditor("Image rule", pg.image) { r ->
                if (r != null) set { c -> c.copy(pages = pg.copy(image = r)) }
            }
        } else {
            Button(onClick = { set { c -> c.copy(pages = PageDefaults()) } }) {
                Text("Add page-image extraction")
            }
        }
        FieldIssues(report, "pages")
    }

    Hint("Selectors are CSS only — XPath and JavaScript execution are NOT implemented, " +
        "and this UI never claims otherwise. Nested scoping: rules run inside their " +
        "entry/scope element.")
}

@Composable
private fun RuleEditor(
    label: String,
    rule: FieldRule?,
    nullable: Boolean = false,
    onChange: (FieldRule?) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                if (nullable) {
                    TextButton(onClick = { onChange(if (rule == null) FieldRule("") else null) }) {
                        Text(if (rule == null) "Enable" else "Disable")
                    }
                }
            }
            if (rule != null) {
                OutlinedTextField(
                    value = rule.selector,
                    onValueChange = { onChange(rule.copy(selector = it)) },
                    label = { Text("Selector") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceField(
                        "Extract",
                        ExtractionMode.entries.map { it.id to it.displayName },
                        rule.mode.id,
                    ) { id ->
                        ExtractionMode.fromId(id)?.let { m -> onChange(rule.copy(mode = m)) }
                    }
                }
                if (rule.mode == ExtractionMode.ATTR) {
                    OutlinedTextField(
                        value = rule.attribute ?: "",
                        onValueChange = { onChange(rule.copy(attribute = it.ifBlank { null })) },
                        label = { Text("Attribute (e.g. href, src)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rule.multiple, onCheckedChange = { onChange(rule.copy(multiple = it)) })
                    Text("All matches", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.width(12.dp))
                    Checkbox(checked = rule.optional, onCheckedChange = { onChange(rule.copy(optional = it)) })
                    Text("Optional", style = MaterialTheme.typography.bodySmall)
                }
                if (rule.multiple) {
                    OutlinedTextField(
                        value = rule.maxResults.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { n ->
                                if (n in 1..500) onChange(rule.copy(maxResults = n))
                            }
                        },
                        label = { Text("Max results (1–500)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

// =============================================================== test

@Composable
fun TestStep(state: CreatorUiState, viewModel: CreatorViewModel) {
    Section("Request test (authorized public URLs only)") {
        TextField(
            "URL to fetch",
            state.testUrl,
            placeholder = (state.project?.baseUrl ?: "https://") + "/…",
        ) { v -> viewModel.setTestUrl(v) }
        Button(onClick = { viewModel.runRequestTest() }, enabled = !state.busy) {
            Text(if (state.busy) "Fetching…" else "Run request test")
        }
        Hint("Guards: URL policy on every hop, private-network DNS refused, redirects " +
            "capped, body capped at 2 MB. Paywalls are never bypassed; Cloudflare bot " +
            "checks may be solved when a webview clearance is possible.")
    }

    state.testResponse?.let { resp ->
        Section("Response") {
            Text(
                "HTTP ${resp.status} · ${resp.elapsedMs} ms · ${resp.bodyBytes} bytes" +
                    (if (resp.truncated) " (truncated)" else ""),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(resp.url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            if (resp.redirects.isNotEmpty()) {
                Text(
                    "Redirects: ${resp.redirects.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                resp.redirects.forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            }
            resp.diagnostics.forEach { d ->
                Text(
                    "• ${d.message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = when (d.kind) {
                        app.taiyoshi.domain.creator.net.SourceTester.DiagnosticKind.CLOUDFLARE_CHALLENGE ->
                            MaterialTheme.colorScheme.tertiary
                        app.taiyoshi.domain.creator.net.SourceTester.DiagnosticKind.INFO ->
                            MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.error
                    },
                )
            }
            if (resp.headers.isNotEmpty()) {
                Text("Headers", style = MaterialTheme.typography.labelLarge)
                Column(Modifier.height(120.dp).verticalScroll(rememberScrollState())) {
                    resp.headers.forEach { (k, v) ->
                        Text(
                            "$k: $v",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            Text("Body preview", style = MaterialTheme.typography.labelLarge)
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    resp.bodyPreview.take(20_000),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }

    Section("Selector probe") {
        TextField("CSS selector", state.selectorProbe, placeholder = "div.manga a.title") { v ->
            viewModel.setSelectorProbe(v)
        }
        Button(onClick = { viewModel.runSelectorProbe() }, enabled = state.testResponse != null) {
            Text("Probe selector")
        }
        state.selectorResult?.let { result ->
            if (result.error != null) {
                Text("Selector error: ${result.error}", color = MaterialTheme.colorScheme.error)
            } else {
                Text("${result.matchCount} match(es)", style = MaterialTheme.typography.titleSmall)
                result.matches.take(5).forEach { m ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            m.text.ifBlank { m.html },
                            modifier = Modifier.padding(8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }

    Section("Extraction preview") {
        Button(onClick = { viewModel.runExtractionPreview() }, enabled = state.testResponse != null && !state.busy) {
            Text("Extract with current rules")
        }
        state.extractionPreview?.let { full ->
            ExtractionPreview(full)
        }
    }
}

@Composable
private fun ExtractionPreview(full: FullExtraction) {
    full.details?.let { d ->
        PreviewBlock("Details") {
            PreviewLine("Title", d.title)
            PreviewLine("Cover", d.cover)
            PreviewLine("Description", d.description?.take(300))
            PreviewLine("Genres", d.genres.joinToString(", ").ifBlank { null })
            Diagnostics(d.diagnostics)
        }
    }
    full.chapters?.let { c ->
        PreviewBlock("Chapters (${c.chapters.size})") {
            c.chapters.take(10).forEach { ch ->
                PreviewLine(if (ch.complete) "✓" else "✗", "${ch.title} — ${ch.url}")
            }
            Diagnostics(c.diagnostics)
        }
    }
    full.pages?.let { p ->
        PreviewBlock("Page images (${p.images.size})") {
            p.images.take(5).forEach { img -> PreviewLine("img", img) }
            Diagnostics(p.diagnostics)
        }
    }
    full.list?.let { l ->
        PreviewBlock("List rows (${l.entries.size})") {
            l.entries.take(10).forEach { e ->
                PreviewLine(if (e.complete) "✓" else "✗", "${e.title} — ${e.url}")
            }
            Diagnostics(l.diagnostics)
        }
    }
    if (full.details == null && full.chapters == null && full.pages == null && full.list == null) {
        Text("No sections extracted — check your rules.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun PreviewBlock(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.PreviewLine(label: String, value: String?) {
    if (value == null) {
        Text("✗ $label: MISSING", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    } else {
        Text("$label: $value", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Diagnostics(
    list: List<app.taiyoshi.domain.creator.extract.FieldDiagnostic>,
) {
    list.forEach { d ->
        Text(
            "• ${d.subject}: ${d.message}",
            style = MaterialTheme.typography.labelSmall,
            color = when (d.severity) {
                app.taiyoshi.domain.creator.extract.Severity.ERROR ->
                    MaterialTheme.colorScheme.error
                app.taiyoshi.domain.creator.extract.Severity.WARNING ->
                    MaterialTheme.colorScheme.tertiary
                app.taiyoshi.domain.creator.extract.Severity.INFO ->
                    MaterialTheme.colorScheme.outline
            },
        )
    }
}

// =========================================================== validate

@Composable
fun ValidateStep(state: CreatorUiState, viewModel: CreatorViewModel) {
    val report = state.validation
    Section("Validation") {
        Button(onClick = { viewModel.runValidation() }) { Text("Re-run validation") }
        when {
            report == null -> Text("Running…", color = MaterialTheme.colorScheme.outline)
            report.isBuildReady -> Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "BUILD READY — no errors, all mandatory fields present.",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            else -> Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "NOT build-ready — fix the errors below before review.",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        report?.let { r ->
            IssueGroup("Errors (${r.errors.size})", r.errors, MaterialTheme.colorScheme.error)
            IssueGroup("Warnings (${r.warnings.size})", r.warnings, MaterialTheme.colorScheme.tertiary)
            IssueGroup("Info (${r.infos.size})", r.infos, MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun IssueGroup(title: String, issues: List<ValidationIssue>, color: androidx.compose.ui.graphics.Color) {
    if (issues.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleSmall, color = color)
    issues.forEach { issue ->
        Text(
            "• [${issue.field}] ${issue.message}",
            style = MaterialTheme.typography.bodySmall,
            color = color,
        )
    }
}

// ============================================================= review

@Composable
fun ReviewStep(state: CreatorUiState, viewModel: CreatorViewModel) {
    val generated = state.generated
    Section("Generated project") {
        Button(onClick = { viewModel.generateProject() }, enabled = !state.busy) {
            Text(if (generated?.files?.isNotEmpty() == true) "Regenerate" else "Generate project")
        }
        generated?.let { gen ->
            if (gen.files.isEmpty()) {
                Text(
                    gen.report.errors.joinToString("\n") { "[${it.field}] ${it.message}" }
                        .ifBlank { "Generation blocked by validation." },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    "${gen.files.size} files · validation: " +
                        (if (gen.report.isBuildReady) "build-ready" else "has issues"),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { viewModel.exportProject() }) { Text("Export config") }
                }
            }
        }
    }

    generated?.takeIf { it.files.isNotEmpty() }?.let { gen ->
        Section("File tree") {
            Column {
                gen.files.keys.sorted().forEach { path ->
                    TextButton(onClick = { viewModel.selectGeneratedFile(path) }) {
                        Text(
                            path,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (path == state.selectedFile) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
            state.selectedFile?.let { path ->
                gen.files[path]?.let { content ->
                    Text("Contents of ${path.substringAfterLast('/')}", style = MaterialTheme.typography.labelLarge)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            content.take(30_000),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }

    Section("History") {
        if (state.history.isEmpty()) {
            Text("No saved revisions yet.", style = MaterialTheme.typography.bodySmall)
        }
        state.history.take(10).forEach { entry ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "rev ${entry.revision} · ${entry.sizeBytes} bytes",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { viewModel.restoreRevision(entry.revision) }) {
                    Text("Restore")
                }
            }
        }
    }
}

// ============================================================== build

@Composable
fun BuildStep(state: CreatorUiState, viewModel: CreatorViewModel) {
    Section("Remote build service") {
        TextField(
            "Service base URL",
            state.buildServiceUrlDraft,
            placeholder = "https://build.example.com",
        ) { v -> viewModel.setBuildServiceUrlDraft(v) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.saveBuildServiceUrl() }) { Text("Save") }
        }
        Hint("Remote-first by design: phones never run Gradle/Kotlin builds. Leave " +
            "empty for an honest “not configured” state.")
    }

    Section("Build") {
        val status = state.buildStatus
        when (status?.state) {
            app.taiyoshi.domain.creator.build.BuildState.NOT_CONFIGURED -> {
                Text(
                    status.message.ifBlank { "No build service configured." },
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            null -> Text("Not started.", color = MaterialTheme.colorScheme.outline)
            else -> {
                Text(
                    "State: ${status.state}" + (status.progress?.let { " · $it%" } ?: ""),
                    style = MaterialTheme.typography.titleSmall,
                )
                status.message.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                if (status.logs.isNotEmpty()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        status.logs.forEach {
                            Text(it, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                if (status.state == app.taiyoshi.domain.creator.build.BuildState.SUCCEEDED) {
                    Button(
                        onClick = { viewModel.downloadBuildArtifact() },
                        enabled = !state.busy,
                    ) { Text("Download & verify APK") }
                    Hint("Success never auto-publishes: the APK is size/hash-checked and " +
                        "exported for your inspection before any install step.")
                }
            }
        }
        Button(
            onClick = { viewModel.runBuild() },
            enabled = !state.busy && state.generated?.files?.isNotEmpty() == true,
        ) { Text("Request build") }
    }
}

// ============================================================ helpers

@Composable
private fun Section(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.material3.Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 8.dp),
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun TextField(
    label: String,
    value: String,
    placeholder: String? = null,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
    )
}

@Composable
private fun FieldIssues(report: ValidationReport?, field: String) {
    report?.errors?.filter { it.field == field }?.forEach { issue ->
        Text(issue.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ChoiceField(
    label: String,
    options: List<Pair<String, String>>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(120.dp))
        OutlinedButton(onClick = { open = true }) {
            Text(options.firstOrNull { it.first == selectedId }?.second ?: selectedId)
        }
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                Column {
                    options.forEach { (id, name) ->
                        TextButton(onClick = {
                            onSelect(id)
                            open = false
                        }) { Text(name) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) { Text("Close") }
            },
        )
    }
}

private fun defaultList() = app.taiyoshi.domain.creator.project.ListExtraction(
    entrySelector = "",
    title = FieldRule(""),
    url = FieldRule("", ExtractionMode.URL),
)

private fun DetailsDefaults() = app.taiyoshi.domain.creator.project.DetailsExtraction(
    title = FieldRule("h1"),
)

private fun ChapterDefaults() = app.taiyoshi.domain.creator.project.ChapterExtraction(
    entrySelector = "",
    title = FieldRule("a"),
    url = FieldRule("a", ExtractionMode.URL),
)

private fun PageDefaults() = app.taiyoshi.domain.creator.project.PageExtraction(
    image = FieldRule("img", ExtractionMode.ATTR, attribute = "src", multiple = true),
)
