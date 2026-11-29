package io.github.wizard302.wise4chess.feature.settings

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.wizard302.wise4chess.R
import io.github.wizard302.wise4chess.core.ui.R as UiR
import io.github.wizard302.wise4chess.data.downloads.Asset
import io.github.wizard302.wise4chess.data.downloads.AssetState
import io.github.wizard302.wise4chess.data.downloads.DownloadManager
import io.github.wizard302.wise4chess.data.downloads.DownloadProblem
import io.github.wizard302.wise4chess.settings.AppSettings
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The outcome of installing a file by hand, to be shown once. */
sealed interface ImportResult {
    data class Installed(val asset: Asset) : ImportResult

    data object NotRecognised : ImportResult
}

class DownloadsViewModel(
    private val downloads: DownloadManager,
    private val openStream: (String) -> InputStream?,
) : ViewModel() {
    val states: StateFlow<Map<Asset, AssetState>> = downloads.states

    private val mutableImporting = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = mutableImporting.asStateFlow()

    private val mutableResult = MutableStateFlow<ImportResult?>(null)
    val result: StateFlow<ImportResult?> = mutableResult.asStateFlow()

    fun download(asset: Asset) = downloads.download(asset)

    fun cancel(asset: Asset) = downloads.cancel(asset)

    fun delete(asset: Asset) = downloads.delete(asset)

    /** Installs the file at [uri] if it is one of the known networks. */
    fun import(uri: String) {
        if (mutableImporting.value) return
        mutableImporting.value = true
        viewModelScope.launch {
            val asset = try {
                downloads.import { openStream(uri) }
            } catch (_: IOException) {
                null
            }
            mutableResult.value = if (asset != null) ImportResult.Installed(asset) else ImportResult.NotRecognised
            mutableImporting.value = false
        }
    }

    fun resultShown() {
        mutableResult.value = null
    }
}

/** Networks the app can download: the full Stockfish network and the Maia models. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    settings: AppSettings,
    onChange: (AppSettings) -> Unit,
    onClose: () -> Unit,
) {
    val states by viewModel.states.collectAsStateWithLifecycle()
    val importing by viewModel.importing.collectAsStateWithLifecycle()
    val result by viewModel.result.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var deleting by rememberSaveable { mutableStateOf<Asset?>(null) }
    val chooseFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.import(uri.toString())
    }

    val installedText = result?.let {
        when (it) {
            is ImportResult.Installed -> stringResource(R.string.downloads_imported, stringResource(titleOf(it.asset)))
            ImportResult.NotRecognised -> stringResource(R.string.downloads_not_recognised)
        }
    }
    LaunchedEffect(installedText) {
        if (installedText != null) {
            viewModel.resultShown()
            snackbar.showSnackbar(installedText)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.downloads_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(UiR.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionTitle("Stockfish")
            Explanation(stringResource(R.string.downloads_stockfish_description))
            val network = Asset.STOCKFISH_NETWORK
            AssetRow(
                asset = network,
                state = states.getValue(network),
                title = stringResource(titleOf(network)),
                onDownload = { viewModel.download(network) },
                onCancel = { viewModel.cancel(network) },
                onDelete = { deleting = network },
            )
            SwitchSetting(
                title = stringResource(R.string.downloads_use_full_stockfish),
                description = stringResource(R.string.downloads_use_full_stockfish_description),
                checked = settings.fullStockfish,
                onChange = { onChange(settings.copy(fullStockfish = it)) },
                enabled = states[network] is AssetState.Installed,
            )

            SectionTitle("Maia-3")
            Explanation(stringResource(R.string.downloads_maia_description))
            for (asset in Asset.MAIA) {
                val installed = states[asset] is AssetState.Installed
                AssetRow(
                    asset = asset,
                    state = states.getValue(asset),
                    title = stringResource(titleOf(asset)),
                    note = stringResource(
                        when (asset) {
                            Asset.MAIA_5M -> R.string.downloads_maia_5m
                            Asset.MAIA_23M -> R.string.downloads_maia_23m
                            else -> R.string.downloads_maia_79m
                        },
                    ),
                    onDownload = { viewModel.download(asset) },
                    onCancel = { viewModel.cancel(asset) },
                    onDelete = { deleting = asset },
                    selected = if (installed) settings.maiaModel == asset.name else null,
                    onSelect = { onChange(settings.copy(maiaModel = asset.name)) },
                )
            }

            Spacer(Modifier.size(8.dp))
            Explanation(stringResource(R.string.downloads_import_description))
            OutlinedButton(
                onClick = { chooseFile.launch(arrayOf("*/*")) },
                enabled = !importing,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                if (importing) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(painterResource(UiR.drawable.ic_folder_open), contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.downloads_import))
            }
            Spacer(Modifier.size(16.dp))
        }
    }

    deleting?.let { asset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.downloads_delete_title, stringResource(titleOf(asset)))) },
            text = { Text(stringResource(R.string.downloads_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(asset)
                    deleting = null
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

internal fun titleOf(asset: Asset): Int = when (asset) {
    Asset.STOCKFISH_NETWORK -> R.string.downloads_stockfish_network
    Asset.MAIA_5M -> R.string.downloads_maia_5m_title
    Asset.MAIA_23M -> R.string.downloads_maia_23m_title
    Asset.MAIA_79M -> R.string.downloads_maia_79m_title
}

@Composable
private fun Explanation(text: String) {
    Text(
        text,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * One downloadable file: what it is, where its download stands, and the one action that
 * fits. With [selected] set, a radio button picks it among its kind.
 */
@Composable
private fun AssetRow(
    asset: Asset,
    state: AssetState,
    title: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    note: String? = null,
    selected: Boolean? = null,
    onSelect: () -> Unit = {},
) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val total = size(asset.size)
    val status = when (state) {
        is AssetState.Missing -> if (state.partial > 0) stringResource(R.string.downloads_paused, size(state.partial), total) else total
        is AssetState.Downloading -> stringResource(R.string.downloads_progress, size(state.done), total)
        AssetState.Verifying -> stringResource(R.string.downloads_verifying)
        is AssetState.Installed -> stringResource(R.string.downloads_installed, total)
        is AssetState.Failed -> stringResource(
            when (state.problem) {
                DownloadProblem.NETWORK -> R.string.downloads_failed_network
                DownloadProblem.CORRUPT -> R.string.downloads_failed_corrupt
                DownloadProblem.NO_SPACE -> R.string.downloads_failed_space
            },
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = selected == false, role = Role.RadioButton, onClick = onSelect)
            .padding(start = if (selected != null) 4.dp else 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected != null) RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            val details = listOfNotNull(status, note).joinToString(" · ")
            Text(
                details,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state is AssetState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            when (state) {
                is AssetState.Downloading -> {
                    CircularProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.size(40.dp), strokeWidth = 3.dp)
                    IconButton(onClick = onCancel) {
                        Icon(painterResource(UiR.drawable.ic_close), stringResource(R.string.downloads_cancel), Modifier.size(18.dp))
                    }
                }
                AssetState.Verifying -> CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                is AssetState.Installed -> IconButton(onClick = onDelete) {
                    Icon(painterResource(UiR.drawable.ic_delete), stringResource(R.string.action_delete))
                }
                else -> IconButton(onClick = onDownload) {
                    Icon(painterResource(UiR.drawable.ic_download), stringResource(R.string.downloads_download))
                }
            }
        }
    }
}
