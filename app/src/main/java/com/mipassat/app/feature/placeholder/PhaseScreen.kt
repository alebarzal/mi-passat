package com.mipassat.app.feature.placeholder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel

/** Pantalla provisional para las secciones que llegan en fases siguientes. */
@Composable
fun PhaseScreen(title: String, phase: Int, description: String) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.displaySmall, color = Hud.Text)
        GlassCard {
            HudLabel("Fase $phase", color = Hud.Cyan)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = Hud.Text)
            Text("Esta pantalla se completa en la fase $phase del desarrollo.", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
        }
    }
}
