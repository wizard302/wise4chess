package io.github.wizard302.wise4chess.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.wizard302.wise4chess.R
import io.github.wizard302.wise4chess.core.ui.R as UiR
import io.github.wizard302.wise4chess.feature.analysis.LineCountChips
import io.github.wizard302.wise4chess.settings.AppSettings
import io.github.wizard302.wise4chess.settings.ReviewSpeed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.FilterChip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: AppSettings, onChange: (AppSettings) -> Unit, onClose: () -> Unit, onOpenDownloads: () -> Unit = {}) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.settings_board))
            SwitchSetting(
                title = stringResource(R.string.settings_drag_pieces),
                description = stringResource(R.string.settings_drag_pieces_description),
                checked = settings.dragPieces,
                onChange = { onChange(settings.copy(dragPieces = it)) },
            )
            SectionTitle(stringResource(R.string.settings_game))
            SwitchSetting(
                title = stringResource(R.string.settings_evaluation),
                description = stringResource(R.string.settings_evaluation_description),
                checked = settings.showEvaluation,
                onChange = { onChange(settings.copy(showEvaluation = it)) },
            )
            SectionTitle(stringResource(R.string.settings_engines))
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpenDownloads).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.downloads_title), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.downloads_entry_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(painterResource(UiR.drawable.ic_chevron_right), contentDescription = null)
            }
            SectionTitle(stringResource(R.string.settings_analysis))
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(stringResource(R.string.analysis_lines), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.analysis_lines_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LineCountChips(settings.analysisLines) { onChange(settings.copy(analysisLines = it)) }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(stringResource(R.string.review_speed), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.review_speed_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (speed in ReviewSpeed.entries) {
                        FilterChip(
                            selected = settings.reviewSpeed == speed,
                            onClick = { onChange(settings.copy(reviewSpeed = speed)) },
                            label = {
                                Text(
                                    stringResource(
                                        when (speed) {
                                            ReviewSpeed.FAST -> R.string.review_speed_fast
                                            ReviewSpeed.NORMAL -> R.string.review_speed_normal
                                            ReviewSpeed.DEEP -> R.string.review_speed_deep
                                        },
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** A setting that is on or off; the whole row toggles it. */
@Composable
internal fun SwitchSetting(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
