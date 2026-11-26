package com.pureclip.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pureclip.app.data.DownloadProgress
import com.pureclip.app.data.MediaRepository
import com.pureclip.app.data.MediaStoreSaver
import com.pureclip.app.data.ResolvedMedia
import com.pureclip.app.domain.LinkParseResult
import com.pureclip.app.domain.MediaLinkParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface DownloadStage {
    data object Idle : DownloadStage
    data object Resolving : DownloadStage
    data class Downloading(
        val media: ResolvedMedia,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : DownloadStage

    data class SavingToGallery(val media: ResolvedMedia) : DownloadStage
    data class Completed(
        val media: ResolvedMedia,
        val savedUri: Uri,
        val savedBytes: Long
    ) : DownloadStage

    data class Error(val message: String) : DownloadStage
}

data class PureClipUiState(
    val urlInput: String = "",
    val stage: DownloadStage = DownloadStage.Idle
) {
    val isBusy: Boolean
        get() = stage is DownloadStage.Resolving ||
            stage is DownloadStage.Downloading ||
            stage is DownloadStage.SavingToGallery
}

class PureClipViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = MediaRepository(MediaStoreSaver(application))

    private val _uiState = MutableStateFlow(PureClipUiState())
    val uiState: StateFlow<PureClipUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null

    fun onUrlChanged(newValue: String) {
        _uiState.update { state ->
            val nextStage = if (state.stage is DownloadStage.Error) DownloadStage.Idle else state.stage
            state.copy(urlInput = newValue, stage = nextStage)
        }
    }

    fun onPasteFromClipboard(clipboardText: String?) {
        val text = clipboardText?.trim().orEmpty()
        if (text.isEmpty()) {
            _uiState.update { it.copy(stage = DownloadStage.Error("Clipboard is empty.")) }
            return
        }
        _uiState.update { it.copy(urlInput = text, stage = DownloadStage.Idle) }
    }

    fun onSharedLinkReceived(sharedText: String) {
        val parsed = MediaLinkParser.parse(sharedText)
        if (parsed is LinkParseResult.Valid) {
            _uiState.update { it.copy(urlInput = parsed.normalizedUrl, stage = DownloadStage.Idle) }
            startDownload()
        }
    }

    fun startDownload() {
        if (_uiState.value.isBusy) return

        when (val parsed = MediaLinkParser.parse(_uiState.value.urlInput)) {
            is LinkParseResult.Invalid -> {
                _uiState.update { it.copy(stage = DownloadStage.Error(parsed.reason)) }
            }

            is LinkParseResult.Valid -> {
                activeJob?.cancel()
                activeJob = viewModelScope.launch {
                    repository.downloadVideo(parsed.normalizedUrl)
                        .catch { error ->
                            _uiState.update {
                                it.copy(
                                    stage = DownloadStage.Error(
                                        error.message ?: "Download failed. Check your connection and try again."
                                    )
                                )
                            }
                        }
                        .collect { progress ->
                            val mappedStage = when (progress) {
                                DownloadProgress.Resolving -> DownloadStage.Resolving
                                is DownloadProgress.Downloading -> DownloadStage.Downloading(
                                    media = progress.media,
                                    bytesDownloaded = progress.bytesDownloaded,
                                    totalBytes = progress.totalBytes
                                )
                                is DownloadProgress.SavingToGallery -> DownloadStage.SavingToGallery(progress.media)
                                is DownloadProgress.Completed -> DownloadStage.Completed(
                                    media = progress.media,
                                    savedUri = progress.savedUri,
                                    savedBytes = progress.savedBytes
                                )
                                is DownloadProgress.Failed -> DownloadStage.Error(progress.message)
                            }
                            _uiState.update { it.copy(stage = mappedStage) }
                        }
                }
            }
        }
    }

    fun reset() {
        activeJob?.cancel()
        _uiState.value = PureClipUiState()
    }
}
