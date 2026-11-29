package io.github.wizard302.wise4chess.feature.analysis

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wizard302.wise4chess.R
import io.github.wizard302.wise4chess.core.ui.R as UiR
import io.github.wizard302.wise4chess.data.SavedAnalysis
import io.github.wizard302.wise4chess.ui.ModeCard

/** The Analysis section: ways onto the analysis board. */
@Composable
fun AnalysisHomeScreen(
    viewModel: AnalysisHomeViewModel,
    onOpenBoard: () -> Unit,
    onOpenEditor: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var pasteOpen by rememberSaveable { mutableStateOf(false) }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.openDocument(uri.toString())
    }
    LaunchedEffect(state.openBoard) {
        if (state.openBoard) {
            viewModel.onBoardOpened()
            onOpenBoard()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.nav_analysis),
                modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
                style = MaterialTheme.typography.headlineMedium,
            )
            val saved = state.saved
            if (saved != null && saved.worthContinuing) {
                ModeCard(
                    iconRes = UiR.drawable.ic_restart_alt,
                    title = stringResource(R.string.analysis_continue),
                    description = continueDescription(saved),
                    onClick = onOpenBoard,
                    highlighted = true,
                )
            }
            ModeCard(
                iconRes = UiR.drawable.ic_analytics,
                title = stringResource(R.string.analysis_new_board),
                description = stringResource(R.string.analysis_new_board_description),
                onClick = viewModel::newBoard,
            )
            ModeCard(
                iconRes = UiR.drawable.ic_folder_open,
                title = stringResource(R.string.analysis_open_file),
                description = stringResource(R.string.analysis_open_file_description),
                // Few file managers know a type for .pgn, so any file can be picked and is checked here.
                onClick = { openLauncher.launch(arrayOf("*/*")) },
            )
            ModeCard(
                iconRes = UiR.drawable.ic_content_paste,
                title = stringResource(R.string.analysis_paste),
                description = stringResource(R.string.analysis_paste_description),
                onClick = { pasteOpen = true },
            )
            ModeCard(
                iconRes = UiR.drawable.ic_edit_square,
                title = stringResource(R.string.play_editor),
                description = stringResource(R.string.analysis_editor_description),
                onClick = onOpenEditor,
            )
        }
        if (state.busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
    }

    if (pasteOpen) {
        PasteDialog(
            onOpen = {
                pasteOpen = false
                viewModel.openText(it)
            },
            onDismiss = { pasteOpen = false },
        )
    }
    state.choices?.let { choices ->
        GameChoiceSheet(choices, state.truncated, onChoose = viewModel::choose, onDismiss = viewModel::dismiss)
    }
    if (state.damagedGame) {
        AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.analysis_damaged_title)) },
            text = { Text(stringResource(R.string.analysis_damaged_text)) },
            confirmButton = { TextButton(onClick = viewModel::openDamaged) { Text(stringResource(R.string.action_open)) } },
            dismissButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.cancel)) } },
        )
    }
    state.problem?.let { problem ->
        AlertDialog(
            onDismissRequest = viewModel::dismiss,
            text = {
                Text(
                    stringResource(
                        when (problem) {
                            ImportProblem.NOT_RECOGNISED -> R.string.analysis_problem_not_recognised
                            ImportProblem.UNREADABLE -> R.string.analysis_problem_unreadable
                            ImportProblem.TOO_LARGE -> R.string.analysis_problem_too_large
                        },
                    ),
                )
            },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.action_close)) } },
        )
    }
}

@Composable
private fun continueDescription(saved: SavedAnalysis): String {
    val players = saved.players
    if (players != null) return players
    return if (saved.mainLinePlies > 0) {
        val moves = (saved.mainLinePlies + 1) / 2
        pluralStringResource(R.plurals.analysis_continue_moves, moves, moves)
    } else {
        stringResource(R.string.analysis_continue_position)
    }
}

@Composable
private fun PasteDialog(onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.analysis_paste)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
                    placeholder = { Text(stringResource(R.string.analysis_paste_hint)) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 4,
                )
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let { text = it }
                }) {
                    Text(stringResource(R.string.analysis_paste_from_clipboard))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onOpen(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_open)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GameChoiceSheet(choices: List<GameChoice>, truncated: Boolean, onChoose: (Int) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.analysis_choose_game),
            modifier = Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        if (truncated) {
            Text(
                stringResource(R.string.analysis_truncated, MAX_IMPORTED_GAMES),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val damaged = stringResource(R.string.analysis_game_damaged)
        LazyColumn(Modifier.padding(bottom = 16.dp)) {
            items(choices, key = { it.index }) { choice ->
                ListItem(
                    headlineContent = { Text("${choice.white} – ${choice.black}") },
                    supportingContent = {
                        val details = listOfNotNull(choice.details.ifEmpty { null }, damaged.takeIf { choice.damaged })
                        if (details.isNotEmpty()) Text(details.joinToString(" · "))
                    },
                    trailingContent = { Text(choice.result, style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier.clickable { onChoose(choice.index) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}
