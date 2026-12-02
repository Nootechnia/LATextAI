package latextai.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    val vm = remember { AppViewModel() }
    Window(
        onCloseRequest = {
            vm.shutdown()
            exitApplication()
        },
        title = "LATextAI — Manuscritos a LaTeX y PDF",
        state = rememberWindowState(width = 1360.dp, height = 840.dp),
    ) {
        val scheme = if (vm.config.darkTheme) darkColorScheme() else lightColorScheme()
        MaterialTheme(colorScheme = scheme) {
            MainScreen(vm)
        }
    }
}
