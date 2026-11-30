package hero.flipper.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import hero.flipper.app.ui.HeroDarkColorScheme

@Composable
fun HeroAppRoot(model: HeroModel) {
    MaterialTheme(colorScheme = HeroDarkColorScheme) {
        Surface(color = MaterialTheme.colorScheme.background) {
            HeroScaffold(model)
        }
    }
}
