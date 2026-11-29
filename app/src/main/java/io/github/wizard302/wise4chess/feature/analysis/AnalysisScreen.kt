package io.github.wizard302.wise4chess.feature.analysis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wizard302.wise4chess.R
import io.github.wizard302.wise4chess.audio.SoundPlayer
import io.github.wizard302.wise4chess.core.chess.Termination
import io.github.wizard302.wise4chess.core.engine.Score
import io.github.wizard302.wise4chess.core.ui.R as UiR
import io.github.wizard302.wise4chess.core.ui.board.ChessBoard
import io.github.wizard302.wise4chess.core.ui.board.EvalBar
import io.github.wizard302.wise4chess.core.ui.board.whiteShare
import io.github.wizard302.wise4chess.data.writeDocument
import io.github.wizard302.wise4chess.feature.play.BotGameSetupSheet
import io.github.wizard302.wise4chess.feature.play.ControlButton
import io.github.wizard302.wise4chess.feature.play.GameSetup
import io.github.wizard302.wise4chess.feature.play.LocalGameSetupSheet
import io.github.wizard302.wise4chess.feature.play.formatScore
import io.github.wizard302.wise4chess.settings.AppSettings
import io.github.wizard302.wise4chess.settings.LocalAppSettings
import io.github.wizard302.wise4chess.ui.engineArrows
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Sheet { MOVE, LINES, PLAY_COMPUTER, PLAY_FRIEND }

/** The order the assessment glyphs are offered in, by NAG. */
private val GLYPH_ORDER = listOf(3, 1, 5, 6, 2, 4)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalysisScreen(
    viewModel: AnalysisViewModel,
    onSettingsChange: (AppSettings) -> Unit,
    onClose: () -> Unit,
    onEditPosition: (fen: String) -> Unit,
    onPlay: (GameSetup) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = LocalAppSettings.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val soundPlayer = remember { SoundPlayer(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { soundPlayer.release() } }
    LaunchedEffect(Unit) {
        viewModel.sounds.collect {
            soundPlayer.play(it)
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.resume() }
    LaunchedEffect(settings.analysisEngine) { viewModel.setEngineEnabled(settings.analysisEngine) }
    LaunchedEffect(settings.analysisLines) { viewModel.setLineCount(settings.analysisLines) }

    var menuOpen by remember { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var editingComment by rememberSaveable { mutableStateOf<String?>(null) }

    val pgnCopied = stringResource(R.string.analysis_pgn_copied)
    val fenCopied = stringResource(R.string.editor_fen_copied)
    val saved = stringResource(R.string.analysis_saved)
    val saveFailed = stringResource(R.string.analysis_save_failed)
    val deleted = stringResource(R.string.analysis_deleted)
    val undo = stringResource(R.string.action_undo)
    val shareTitle = stringResource(R.string.analysis_share_pgn)

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PGN_MIME)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = viewModel.pgn
        scope.launch {
            val ok = try {
                withContext(Dispatchers.IO) { writeDocument(context, uri, text) }
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            snackbar.showSnackbar(if (ok) saved else saveFailed)
        }
    }

    fun copy(label: String, text: String, message: String) {
        clipboard(context).setPrimaryClip(ClipData.newPlainText(label, text))
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun delete(action: () -> Unit) {
        sheet = null
        action()
        scope.launch {
            val result = snackbar.showSnackbar(deleted, actionLabel = undo, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) viewModel.undoDeletion()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_analysis)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::flip) {
                        Icon(painterResource(UiR.drawable.ic_swap_vert), stringResource(R.string.action_flip))
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(painterResource(UiR.drawable.ic_more_vert), stringResource(R.string.action_more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.analysis_play_computer)) },
                            onClick = {
                                menuOpen = false
                                sheet = Sheet.PLAY_COMPUTER
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.analysis_play_friend)) },
                            onClick = {
                                menuOpen = false
                                sheet = Sheet.PLAY_FRIEND
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.analysis_edit_position)) },
                            onClick = {
                                menuOpen = false
                                onEditPosition(state.position.toFen())
                            },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.editor_copy_fen)) },
                            onClick = {
                                menuOpen = false
                                copy("FEN", state.position.toFen(), fenCopied)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.analysis_copy_pgn)) },
                            onClick = {
                                menuOpen = false
                                copy("PGN", viewModel.pgn, pgnCopied)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.analysis_share_pgn)) },
                            onClick = {
                                menuOpen = false
                                val send = Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, viewModel.pgn)
                                context.startActivity(Intent.createChooser(send, shareTitle))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.analysis_save_file)) },
                            onClick = {
                                menuOpen = false
                                saveLauncher.launch("analysis-${LocalDate.now()}.pgn")
                            },
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            EnginePanel(
                state = state,
                onToggle = { onSettingsChange(settings.copy(analysisEngine = !settings.analysisEngine)) },
                onLineCount = { sheet = Sheet.LINES },
                onGoDeeper = viewModel::continueAnalysis,
                onPlayLine = viewModel::playLine,
            )
            val arrows = remember(state.lines) { engineArrows(state.lines.map { it.move }) }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val barWidth = if (state.engineOn) 12.dp else 0.dp
                val boardSize = maxWidth - barWidth
                Row {
                    if (state.engineOn) {
                        val evaluation = state.evaluation
                        EvalBar(
                            whiteShare = evaluation?.let {
                                whiteShare((it as? Score.Centipawns)?.value, (it as? Score.Mate)?.moves)
                            },
                            orientation = state.orientation,
                            modifier = Modifier.width(barWidth).height(boardSize),
                        )
                    }
                    ChessBoard(
                        position = state.position,
                        onMove = viewModel::onMove,
                        modifier = Modifier.size(boardSize),
                        orientation = state.orientation,
                        lastMove = state.lastMove,
                        dragEnabled = settings.dragPieces,
                        arrows = if (state.engineOn) arrows else emptyList(),
                    )
                }
            }
            state.opening?.let { opening ->
                Text(
                    "${opening.eco} · ${opening.name}",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MoveList(state, viewModel::select, Modifier.weight(1f).fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                ControlButton(
                    UiR.drawable.ic_more_horiz, stringResource(R.string.analysis_move_actions), { sheet = Sheet.MOVE },
                    Modifier.weight(1f),
                )
                ControlButton(
                    UiR.drawable.ic_first_page, stringResource(R.string.action_to_start), viewModel::toStart,
                    Modifier.weight(1f), enabled = state.canGoBack,
                )
                ControlButton(
                    UiR.drawable.ic_chevron_left, stringResource(R.string.action_previous), viewModel::back,
                    Modifier.weight(1f), enabled = state.canGoBack,
                )
                ControlButton(
                    UiR.drawable.ic_chevron_right, stringResource(R.string.action_next), viewModel::forward,
                    Modifier.weight(1f), enabled = state.canGoForward,
                )
                ControlButton(
                    UiR.drawable.ic_last_page, stringResource(R.string.action_to_end), viewModel::toEnd,
                    Modifier.weight(1f), enabled = state.canGoForward,
                )
            }
        }
    }

    when (sheet) {
        Sheet.MOVE -> MoveActionsSheet(
            state = state,
            onDismiss = { sheet = null },
            onGlyph = viewModel::setMoveGlyph,
            onComment = {
                sheet = null
                editingComment = state.current.comment
            },
            onMakeMainLine = {
                sheet = null
                viewModel.makeMainLine()
            },
            onPromote = {
                sheet = null
                viewModel.promoteVariation()
            },
            onDeleteFromHere = { delete(viewModel::deleteFromHere) },
            onDeleteContinuation = { delete(viewModel::deleteContinuation) },
        )
        Sheet.LINES -> LineCountSheet(
            count = settings.analysisLines,
            onChange = { onSettingsChange(settings.copy(analysisLines = it)) },
            onDismiss = { sheet = null },
        )
        Sheet.PLAY_COMPUTER -> BotGameSetupSheet(
            onDismiss = { sheet = null },
            onStart = {
                sheet = null
                onPlay(it)
            },
            startFen = state.position.toFen(),
        )
        Sheet.PLAY_FRIEND -> LocalGameSetupSheet(
            onDismiss = { sheet = null },
            onStart = {
                sheet = null
                onPlay(it)
            },
            startFen = state.position.toFen(),
        )
        null -> {}
    }

    editingComment?.let { text ->
        CommentDialog(
            initial = text,
            title = stringResource(if (state.current.isRoot) R.string.analysis_game_comment else R.string.analysis_comment),
            onSave = {
                editingComment = null
                viewModel.setComment(it)
            },
            onDismiss = { editingComment = null },
        )
    }
}

private const val PGN_MIME = "application/x-chess-pgn"

private fun clipboard(context: Context): ClipboardManager =
    context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

/** The engine's switch, its evaluation and its best lines, above the board. */
@Composable
private fun EnginePanel(
    state: AnalysisUiState,
    onToggle: () -> Unit,
    onLineCount: () -> Unit,
    onGoDeeper: () -> Unit,
    onPlayLine: (Int) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val outcome = state.outcome
            val evaluation = state.evaluation
            if (state.engineOn && outcome == null && evaluation != null) {
                Text(
                    formatScore(evaluation),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(10.dp))
            }
            val status = when {
                outcome != null -> stringResource(
                    when (outcome.termination) {
                        Termination.CHECKMATE -> R.string.analysis_outcome_checkmate
                        Termination.STALEMATE -> R.string.analysis_outcome_stalemate
                        else -> R.string.analysis_outcome_draw
                    },
                )
                state.engineStatus == EngineStatus.OFF -> stringResource(R.string.analysis_engine_off)
                state.engineStatus == EngineStatus.FAILED -> stringResource(R.string.analysis_engine_failed)
                state.depth == null -> stringResource(R.string.analysis_engine_starting)
                else -> listOfNotNull(
                    state.engineName.ifEmpty { null },
                    stringResource(R.string.analysis_depth, state.depth),
                    state.nodesPerSecond?.takeIf { state.engineStatus == EngineStatus.RUNNING }?.let {
                        stringResource(R.string.analysis_speed, "%,d".format(it / 1000))
                    },
                ).joinToString(" · ")
            }
            Text(
                status,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.engineStatus == EngineStatus.FINISHED && outcome == null) {
                TextButton(onClick = onGoDeeper) { Text(stringResource(R.string.analysis_go_deeper)) }
            }
            if (state.engineOn) {
                IconButton(onClick = onLineCount) {
                    Icon(painterResource(UiR.drawable.ic_tune), stringResource(R.string.analysis_lines), tint = muted)
                }
            }
            val switchLabel = stringResource(R.string.analysis_engine)
            Switch(
                checked = state.engineOn,
                onCheckedChange = { onToggle() },
                modifier = Modifier.padding(end = 8.dp).semantics { contentDescription = switchLabel },
            )
        }
        if (state.engineOn && state.outcome == null) {
            state.lines.forEachIndexed { index, line ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPlayLine(index) }
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        formatScore(line.score),
                        modifier = Modifier.widthIn(min = 48.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        line.text,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (state.lines.isNotEmpty()) Spacer(Modifier.height(4.dp))
        }
    }
}

/** The game written out with its variations; tapping a move goes to it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoveList(state: AnalysisUiState, onSelect: (io.github.wizard302.wise4chess.core.chess.GameNode) -> Unit, modifier: Modifier) {
    val listState = rememberLazyListState()
    val currentRow = remember(state.rows, state.current) {
        state.rows.indexOfFirst { row -> row.items.any { it is MoveListItem.MoveItem && it.node === state.current } }
    }
    LaunchedEffect(currentRow) {
        if (currentRow < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        val shown = visible.any { it.index == currentRow && it.offset >= 0 && it.offset + it.size <= listState.layoutInfo.viewportEndOffset }
        if (!shown) listState.animateScrollToItem(currentRow)
    }
    if (state.rows.isEmpty()) {
        Text(
            stringResource(R.string.analysis_empty),
            modifier = modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    LazyColumn(modifier, state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp)) {
        itemsIndexed(state.rows) { _, row ->
            val variation = row.depth > 0
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp + 16.dp * row.depth, end = 8.dp, top = if (variation) 0.dp else 2.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                for (item in row.items) {
                    when (item) {
                        is MoveListItem.MoveItem -> MoveChip(item, current = item.node === state.current, variation, onSelect)
                        is MoveListItem.Comment -> Text(
                            item.text,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MoveChip(
    item: MoveListItem.MoveItem,
    current: Boolean,
    variation: Boolean,
    onSelect: (io.github.wizard302.wise4chess.core.chess.GameNode) -> Unit,
) {
    val style = if (variation) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    val color = when {
        current -> MaterialTheme.colorScheme.onPrimaryContainer
        variation -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable { onSelect(item.node) }
            .padding(horizontal = 5.dp, vertical = 4.dp),
    ) {
        item.number?.let {
            Text(
                "$it ",
                style = style,
                color = if (current) color else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            item.text,
            style = style,
            fontWeight = if (current || !variation) FontWeight.SemiBold else FontWeight.Normal,
            color = color,
        )
    }
}

/** What can be done with the move on the board. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MoveActionsSheet(
    state: AnalysisUiState,
    onDismiss: () -> Unit,
    onGlyph: (Int?) -> Unit,
    onComment: () -> Unit,
    onMakeMainLine: () -> Unit,
    onPromote: () -> Unit,
    onDeleteFromHere: () -> Unit,
    onDeleteContinuation: () -> Unit,
) {
    val node = state.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 16.dp)) {
            if (!node.isRoot) {
                Text(
                    node.san ?: "",
                    modifier = Modifier.padding(horizontal = 20.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                FlowRow(
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val selected = node.nags.firstOrNull { it in MOVE_GLYPHS }
                    for (nag in GLYPH_ORDER) {
                        FilterChip(
                            selected = selected == nag,
                            onClick = { onGlyph(if (selected == nag) null else nag) },
                            label = { Text(MOVE_GLYPHS.getValue(nag), fontWeight = FontWeight.Bold) },
                        )
                    }
                }
            }
            SheetAction(
                if (node.isRoot) R.string.analysis_game_comment else R.string.analysis_comment,
                UiR.drawable.ic_edit_square,
                onComment,
            )
            if (state.inVariation) {
                if (state.nestedVariation) SheetAction(R.string.analysis_promote_variation, UiR.drawable.ic_arrow_upward, onPromote)
                SheetAction(R.string.analysis_make_main_line, UiR.drawable.ic_vertical_align_top, onMakeMainLine)
            }
            if (node.children.isNotEmpty()) {
                SheetAction(R.string.analysis_delete_continuation, UiR.drawable.ic_content_cut, onDeleteContinuation)
            }
            if (!node.isRoot) SheetAction(R.string.analysis_delete_from_here, UiR.drawable.ic_delete, onDeleteFromHere)
        }
    }
}

@Composable
private fun SheetAction(label: Int, icon: Int, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(label)) },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LineCountSheet(count: Int, onChange: (Int) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.analysis_lines), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.analysis_lines_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            LineCountChips(count, onChange)
        }
    }
}

/** Chips for 1 to 5 engine lines; also used on the settings screen. */
@Composable
fun LineCountChips(count: Int, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in 1..AnalysisViewModel.MAX_LINES) {
            FilterChip(selected = count == option, onClick = { onChange(option) }, label = { Text("$option") })
        }
    }
}

@Composable
private fun CommentDialog(initial: String, title: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
