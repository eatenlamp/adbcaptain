/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.presentation.screens.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import adb.captain.data.local.ActionLogStore
import adb.captain.domain.model.ActionLogEntry
import adb.captain.domain.model.DebugSession
import adb.captain.domain.model.CrashReport
import adb.captain.domain.model.Macro
import adb.captain.domain.model.MacroStep
import adb.captain.domain.model.RedactionKind
import adb.captain.domain.repository.AdbRepository
import adb.captain.domain.usecase.BugPackUseCase
import adb.captain.domain.usecase.MacroRunResult
import adb.captain.domain.usecase.MacroUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject

@HiltViewModel
class DebugViewModel @Inject constructor(
    private val useCase: BugPackUseCase,
    private val repository: AdbRepository,
    private val macroUseCase: MacroUseCase,
    private val actionLogStore: ActionLogStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(DebugUiState())
    val uiState: StateFlow<DebugUiState> = _uiState.asStateFlow()

    /** Every change made through the app, newest last. */
    val actionLog: StateFlow<List<ActionLogEntry>> = actionLogStore.entries

    fun clearActionLog() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            actionLogStore.clear()
        }
    }

    fun actionLogText(): String = actionLogStore.exportText()

    val macros: StateFlow<List<Macro>> = macroUseCase.observe()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Creates a macro or replaces the one with the same id. */
    fun saveMacro(name: String, steps: List<MacroStep>, id: Long = 0L) {
        viewModelScope.launch {
            macroUseCase.save(Macro(id = id, name = name, steps = steps))
            _uiState.update { it.copy(macroNotice = name.trim()) }
        }
    }

    fun deleteMacro(macro: Macro) {
        viewModelScope.launch { macroUseCase.delete(macro) }
    }

    fun runMacro(macro: Macro, variables: Map<String, String> = emptyMap()) {
        if (_uiState.value.runningMacroId == macro.id) return
        _uiState.update { it.copy(runningMacroId = macro.id, macroOutput = null) }
        viewModelScope.launch {
            val result = runCatching { macroUseCase.run(macro, variables) }
                .getOrElse { MacroRunResult(output = "Error: ${it.message}", success = false) }
            _uiState.update { it.copy(runningMacroId = null, macroOutput = result.output) }
        }
    }

    /** Serialises a macro for the export action. */
    fun macroJson(macro: Macro): String = macroUseCase.encode(macro)

    /** Parses and stores an imported macro. Returns false when the file is not one. */
    suspend fun importMacro(text: String): Boolean {
        val macro = macroUseCase.decode(text) ?: return false
        macroUseCase.save(macro)
        _uiState.update { it.copy(macroNotice = macro.name) }
        return true
    }

    /** Loads a macro when the app was opened from one of its shortcuts. */
    suspend fun findMacro(id: Long): Macro? = macroUseCase.find(id)

    fun clearMacroOutput() {
        _uiState.update { it.copy(macroOutput = null) }
    }

    fun clearMacroNotice() {
        _uiState.update { it.copy(macroNotice = null) }
    }

    fun loadCrashes() {
        if (_uiState.value.isLoadingCrashes) return
        _uiState.update { it.copy(isLoadingCrashes = true) }
        viewModelScope.launch {
            val crashes = runCatching { repository.getCrashReports() }.getOrDefault(emptyList())
            _uiState.update { it.copy(isLoadingCrashes = false, crashes = crashes) }
        }
    }

    private var sessionJob: Job? = null
    private val capturedLog = mutableListOf<String>()
    private val capturedPackages = linkedSetOf<String>()

    fun toggleOption(option: BugPackUseCase.Options.() -> BugPackUseCase.Options) {
        _uiState.update { state ->
            state.copy(options = option(state.options))
        }
    }

    fun setPackageName(name: String) {
        _uiState.update { it.copy(packageName = name) }
    }

    fun setNotes(notes: String) {
        _uiState.update { it.copy(notes = notes) }
    }

    /** Starts watching the foreground app and buffering logcat for the report. */
    fun startSession() {
        if (_uiState.value.sessionActive) return
        capturedLog.clear()
        capturedPackages.clear()
        _uiState.update {
            it.copy(
                sessionActive = true,
                sessionStartedAt = System.currentTimeMillis(),
                sessionPackages = emptyList()
            )
        }
        sessionJob = viewModelScope.launch {
            while (isActive) {
                runCatching { repository.getForegroundApp() }.getOrNull()?.let { fg ->
                    if (fg.packageName.isNotBlank()) capturedPackages.add(fg.packageName)
                    _uiState.update { it.copy(sessionPackages = capturedPackages.toList()) }
                }
                runCatching { repository.executeCommand("logcat -d -t 150") }.getOrNull()
                    ?.lineSequence()
                    ?.forEach { capturedLog.add(it) }
                // Keep the buffer bounded so a long session cannot eat memory.
                while (capturedLog.size > MAX_LOG_LINES) capturedLog.removeAt(0)
                delay(3000)
            }
        }
    }

    fun stopSession() {
        sessionJob?.cancel()
        sessionJob = null
        _uiState.update { it.copy(sessionActive = false) }
    }

    /** Builds a bug pack and puts it in [DebugUiState.preview] for the user to check. */
    fun collect() {
        if (_uiState.value.isCollecting) return
        _uiState.update { it.copy(isCollecting = true, error = null, preview = null) }
        viewModelScope.launch {
            try {
                val state = _uiState.value
                val options = state.options.copy(packageName = state.packageName)
                val session = state.currentSessionOrNull(capturedLog.toList())
                val extra = if (session != null) mapOf("debug_session.txt" to session.toReport()) else emptyMap()
                val pack = useCase.collect(options, extra)
                val entries = pack.entries
                val zip = buildZip(entries)
                val sampleName = entries.keys.firstOrNull { it == "system_info.txt" }
                    ?: entries.keys.firstOrNull().orEmpty()
                val sample = entries[sampleName].orEmpty()
                    .lineSequence()
                    .take(PREVIEW_LINES)
                    .joinToString("\n")
                _uiState.update {
                    it.copy(
                        isCollecting = false,
                        entryCount = entries.size,
                        preview = BugPackPreview(
                            zip = zip,
                            fileCount = entries.size,
                            redactions = pack.redactions,
                            sampleName = sampleName,
                            sample = sample
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isCollecting = false, error = e.message) }
            }
        }
    }

    /** Hands the checked ZIP to the caller and closes the preview. */
    fun consumePreview(): ByteArray? {
        val preview = _uiState.value.preview ?: return null
        _uiState.update { it.copy(preview = null) }
        return preview.zip
    }

    fun dismissPreview() {
        _uiState.update { it.copy(preview = null) }
    }

    private fun buildZip(entries: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private companion object {
        const val MAX_LOG_LINES = 4000
        const val PREVIEW_LINES = 25
    }
}

/** What the user sees between "collect" and "save": counts plus a short sample. */
class BugPackPreview(
    val zip: ByteArray,
    val fileCount: Int,
    val redactions: Map<RedactionKind, Int>,
    val sampleName: String,
    val sample: String
) {
    val redactionTotal: Int get() = redactions.values.sum()
}

data class DebugUiState(
    val options: BugPackUseCase.Options = BugPackUseCase.Options(),
    val packageName: String = "",
    val isCollecting: Boolean = false,
    val entryCount: Int = 0,
    val error: String? = null,
    val preview: BugPackPreview? = null,
    val sessionActive: Boolean = false,
    val sessionStartedAt: Long = 0L,
    val sessionPackages: List<String> = emptyList(),
    val notes: String = "",
    val runningMacroId: Long? = null,
    val macroOutput: String? = null,
    val macroNotice: String? = null,
    val isLoadingCrashes: Boolean = false,
    val crashes: List<CrashReport> = emptyList()
) {
    /** Available once a session has been started at least once. */
    fun currentSessionOrNull(logTail: List<String> = emptyList()): DebugSession? =
        if (sessionStartedAt == 0L) null else DebugSession(
            startedAt = sessionStartedAt,
            packageName = sessionPackages.lastOrNull() ?: "",
            logTail = logTail,
            notes = notes
        )
}
