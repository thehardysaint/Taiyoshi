package app.taiyoshi

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.taiyoshi.core.designsystem.theme.TaiyoshiTheme
import app.taiyoshi.core.designsystem.theme.ThemeMode
import app.taiyoshi.core.preferences.UserPreferences
import app.taiyoshi.navigation.TaiyoshiRoot

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val container = (application as TaiyoshiApp).container
        setContent {
            val themeModeRaw by container.preferences.themeMode
                .collectAsState(initial = UserPreferences.THEME_SYSTEM)
            val dynamicColor by container.preferences.dynamicColor.collectAsState(initial = false)

            TaiyoshiTheme(
                themeMode = themeModeRaw.toThemeMode(),
                dynamicColor = dynamicColor,
            ) {
                TaiyoshiRoot(container = container)
            }
        }
    }

    private fun String.toThemeMode(): ThemeMode = when (this) {
        UserPreferences.THEME_LIGHT -> ThemeMode.LIGHT
        UserPreferences.THEME_DARK -> ThemeMode.DARK
        else -> ThemeMode.SYSTEM
    }
}
