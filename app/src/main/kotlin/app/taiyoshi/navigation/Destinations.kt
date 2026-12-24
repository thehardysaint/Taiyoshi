package app.taiyoshi.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.ui.graphics.vector.ImageVector

/** The five primary bottom-bar destinations. */
enum class Destination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    HOME("home", "Home", Icons.Outlined.Home),
    EXPLORE("explore", "Explore", Icons.Outlined.Explore),
    INSTALLED("installed", "Installed", Icons.Outlined.SystemUpdate),
    CREATOR("creator", "Creator", Icons.Outlined.Build),
    SETTINGS("settings", "Settings", Icons.Outlined.Settings),
}

/** Secondary routes reachable from the primary destinations. */
object Routes {
    const val REPOSITORIES = "repositories"
    const val UPDATE_CENTER = "update_center"
}
