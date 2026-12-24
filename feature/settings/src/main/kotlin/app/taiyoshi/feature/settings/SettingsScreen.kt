package app.taiyoshi.feature.settings

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.taiyoshi.core.designsystem.component.SectionHeader
import app.taiyoshi.core.designsystem.component.StatusChip
import app.taiyoshi.core.preferences.UserPreferences

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenRepositories: () -> Unit,
) {
    val state by viewModel.state.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SectionHeader(title = "Settings")

        // Appearance
        SettingsSubheader("Appearance")
        ThemeOption("Follow system", UserPreferences.THEME_SYSTEM, state.themeMode, viewModel)
        ThemeOption("Light", UserPreferences.THEME_LIGHT, state.themeMode, viewModel)
        ThemeOption("Dark", UserPreferences.THEME_DARK, state.themeMode, viewModel)
        ToggleRow(
            title = "Dynamic color",
            subtitle = "Use wallpaper-based colors (Android 12+)",
            checked = state.dynamicColor,
            onCheckedChange = viewModel::setDynamicColor,
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        // Updates
        SettingsSubheader("Updates")
        ToggleRow(
            title = "Check updates on start",
            subtitle = "Compare installed extensions with repository indexes",
            checked = state.checkUpdatesOnStart,
            onCheckedChange = viewModel::setCheckUpdatesOnStart,
        )
        ToggleRow(
            title = "Refresh repositories on start",
            subtitle = "Fetch the latest catalogs when Taiyoshi opens",
            checked = state.refreshReposOnStart,
            onCheckedChange = viewModel::setRefreshReposOnStart,
        )
        ToggleRow(
            title = "Background refresh",
            subtitle = "Periodic sync every 12 hours (network required)",
            checked = state.backgroundRefresh,
            onCheckedChange = viewModel::setBackgroundRefresh,
        )

        // Milestone 3: automatic update checks + download policy
        ToggleRow(
            title = "Automatic update checks",
            subtitle = "Check repositories in the background for new versions",
            checked = state.autoUpdateChecks,
            onCheckedChange = viewModel::setAutoUpdateChecks,
        )
        if (state.autoUpdateChecks) {
            RadioRow(
                title = "Check frequency",
                options = listOf(6L to "Every 6 hours", 12L to "Every 12 hours", 24L to "Daily"),
                selected = state.updateCheckIntervalHours,
                onSelect = viewModel::setUpdateCheckIntervalHours,
            )
        }
        UpdateNotificationsRow(viewModel, state.updateNotifications)
        ToggleRow(
            title = "Automatic download",
            subtitle = "Download eligible updates in the background — " +
                "installation still requires your confirmation",
            checked = state.autoDownloadUpdates,
            onCheckedChange = viewModel::setAutoDownloadUpdates,
        )
        ToggleRow(
            title = "Wi-Fi-only downloads",
            subtitle = "Background downloads wait for unmetered networks " +
                "(manual updates ignore this)",
            checked = state.wifiOnlyDownloads,
            onCheckedChange = viewModel::setWifiOnlyDownloads,
        )
        RadioRow(
            title = "Download concurrency",
            options = listOf(
                1 to "1 at a time",
                2 to "2 at a time (default)",
                3 to "3 at a time",
                4 to "4 at a time",
            ),
            selected = state.downloadConcurrency.toLong(),
            onSelect = { viewModel.setDownloadConcurrency(it.toInt()) },
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        // Repositories entry
        SettingsSubheader("Extension sources")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clickable(onClick = onOpenRepositories),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Repositories", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Add, trust, and refresh repositories",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp),
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        // About
        SettingsSubheader("About")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
        ) {
            Text("Native engine", style = MaterialTheme.typography.bodyLarge)
            StatusChip(
                label = if (state.nativeEngineAvailable) {
                    "Rust ${state.nativeEngineVersion}"
                } else {
                    "Kotlin fallback"
                },
                containerColor = if (state.nativeEngineAvailable) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (state.nativeEngineAvailable) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        Text(
            text = "The Rust engine accelerates hashing and archive inspection; " +
                "all validation rules run identically in either mode.",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "Taiyoshi is an independent ecosystem manager and is not " +
                "affiliated with Tachiyomi, Mihon, or any fork project.",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun UpdateNotificationsRow(
    viewModel: SettingsViewModel,
    enabled: Boolean,
) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // Regardless of the grant, persist the user's preference; the
        // worker skips notifying when permission is missing.
        viewModel.setUpdateNotifications(true)
    }
    ToggleRow(
        title = "Update notifications",
        subtitle = "Notify me when updates are found (never auto-installs)",
        checked = enabled,
        onCheckedChange = { want ->
            val needsPrompt = want &&
                Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            if (needsPrompt) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.setUpdateNotifications(want)
            }
        },
    )
}

@Composable
private fun <T> RadioRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        options.forEach { (value, label) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(value) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected == value, onClick = { onSelect(value) })
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SettingsSubheader(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun ThemeOption(
    label: String,
    value: String,
    selected: String,
    viewModel: SettingsViewModel,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == value, onClick = { viewModel.setThemeMode(value) })
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
