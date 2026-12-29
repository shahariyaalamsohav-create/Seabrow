package tech.xvanturing.freeproxy.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.mtool.CUserExtractor
import tech.xvanturing.freeproxy.mtool.LiveUidCheckerClient
import tech.xvanturing.freeproxy.mtool.MToolNotepadRepository
import tech.xvanturing.freeproxy.mtool.NoteEntry
import tech.xvanturing.freeproxy.mtool.PasswordGeneratorEngine
import tech.xvanturing.freeproxy.mtool.UidCheckResultItem

data class LiveCheckerUiState(
    val inputText: String = "",
    val isChecking: Boolean = false,
    val progressPercent: Int = 0,
    val statusMessage: String = "",
    val liveResults: List<UidCheckResultItem> = emptyList(),
    val deadResults: List<UidCheckResultItem> = emptyList(),
    val showFullLine: Boolean = false,
    val compactMode: Boolean = false,
)

data class PasswordGeneratorUiState(
    val length: Int = 16,
    val includeUppercase: Boolean = true,
    val includeLowercase: Boolean = true,
    val includeNumbers: Boolean = true,
    val includeSymbols: Boolean = true,
    val quantity: Int = 1,
    val results: List<String> = emptyList(),
)

class MToolViewModel(
    private val notepadRepository: MToolNotepadRepository,
) : ViewModel() {

    val notes: StateFlow<List<NoteEntry>> = notepadRepository.notes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), emptyList())

    private val _cUserInput = MutableStateFlow("")
    val cUserInput: StateFlow<String> = _cUserInput.asStateFlow()

    private val _cUserExtractedCount = MutableStateFlow<Int?>(null)
    val cUserExtractedCount: StateFlow<Int?> = _cUserExtractedCount.asStateFlow()

    private val _liveState = MutableStateFlow(LiveCheckerUiState())
    val liveState: StateFlow<LiveCheckerUiState> = _liveState.asStateFlow()

    private val _passwordState = MutableStateFlow(PasswordGeneratorUiState())
    val passwordState: StateFlow<PasswordGeneratorUiState> = _passwordState.asStateFlow()

    private var liveCheckJob: Job? = null

    // ---------------- C-USER ----------------

    fun setCUserInput(text: String) {
        _cUserInput.value = text
    }

    fun extractCUserUids(): Int {
        val raw = _cUserInput.value.trim()
        if (raw.isEmpty()) {
            _cUserExtractedCount.value = 0
            return 0
        }
        val uids = CUserExtractor.extractUidsFromCookies(raw)
        if (uids.isEmpty()) {
            _cUserInput.value = "No valid c_user found in the provided cookies."
            _cUserExtractedCount.value = 0
            return 0
        }
        _cUserInput.value = uids.joinToString("\n")
        _cUserExtractedCount.value = uids.size
        return uids.size
    }

    fun clearCUserInput() {
        _cUserInput.value = ""
        _cUserExtractedCount.value = null
    }

    fun sendCUserToLiveChecker() {
        val current = _cUserInput.value.trim()
        if (current.isNotEmpty() && !current.startsWith("No valid c_user")) {
            _liveState.update { it.copy(inputText = current, statusMessage = "") }
        }
    }

    // ---------------- LIVE UID CHECKER ----------------

    fun setLiveInput(text: String) {
        _liveState.update { it.copy(inputText = text, statusMessage = "") }
    }

    fun setLiveDisplayFull(showFull: Boolean) {
        _liveState.update { it.copy(showFullLine = showFull) }
    }

    fun setLiveCompactMode(compact: Boolean) {
        _liveState.update { it.copy(compactMode = compact) }
    }

    fun startLiveCheck() {
        val rawInput = _liveState.value.inputText.trim()
        if (rawInput.isEmpty()) {
            _liveState.update { it.copy(statusMessage = "Please enter UIDs first") }
            return
        }
        val validInputs = CUserExtractor.parseUidInputs(rawInput)
        if (validInputs.isEmpty()) {
            _liveState.update { it.copy(statusMessage = "No valid UIDs found!") }
            return
        }

        liveCheckJob?.cancel()
        _liveState.update {
            it.copy(
                isChecking = true,
                progressPercent = 0,
                statusMessage = "",
                liveResults = emptyList(),
                deadResults = emptyList(),
            )
        }

        liveCheckJob = viewModelScope.launch {
            try {
                LiveUidCheckerClient.checkBatches(validInputs) { batchResults, processed, total ->
                    val newLive = batchResults.filter { it.isLive }
                    val newDead = batchResults.filterNot { it.isLive }
                    val progress = ((processed * 100) / total.coerceAtLeast(1)).coerceIn(0, 100)
                    _liveState.update { current ->
                        current.copy(
                            progressPercent = progress,
                            liveResults = current.liveResults + newLive,
                            deadResults = current.deadResults + newDead,
                        )
                    }
                }
            } finally {
                _liveState.update { it.copy(isChecking = false) }
            }
        }
    }

    fun resetLiveChecker() {
        liveCheckJob?.cancel()
        liveCheckJob = null
        _liveState.value = LiveCheckerUiState()
    }

    // ---------------- NOTEPAD ----------------

    fun saveNote(note: NoteEntry) {
        viewModelScope.launch {
            notepadRepository.upsertNote(note)
        }
    }

    fun deleteNote(id: String) {
        viewModelScope.launch {
            notepadRepository.deleteNote(id)
        }
    }

    // ---------------- RPASSWARD ----------------

    fun setPasswordLength(length: Int) {
        _passwordState.update { it.copy(length = length.coerceIn(4, 128)) }
    }

    fun togglePasswordUppercase(enabled: Boolean) {
        _passwordState.update { current ->
            if (!enabled && !current.includeLowercase && !current.includeNumbers && !current.includeSymbols) {
                current
            } else {
                current.copy(includeUppercase = enabled)
            }
        }
    }

    fun togglePasswordLowercase(enabled: Boolean) {
        _passwordState.update { current ->
            if (!enabled && !current.includeUppercase && !current.includeNumbers && !current.includeSymbols) {
                current
            } else {
                current.copy(includeLowercase = enabled)
            }
        }
    }

    fun togglePasswordNumbers(enabled: Boolean) {
        _passwordState.update { current ->
            if (!enabled && !current.includeUppercase && !current.includeLowercase && !current.includeSymbols) {
                current
            } else {
                current.copy(includeNumbers = enabled)
            }
        }
    }

    fun togglePasswordSymbols(enabled: Boolean) {
        _passwordState.update { current ->
            if (!enabled && !current.includeUppercase && !current.includeLowercase && !current.includeNumbers) {
                current
            } else {
                current.copy(includeSymbols = enabled)
            }
        }
    }

    fun setPasswordQuantity(quantity: Int) {
        _passwordState.update { it.copy(quantity = quantity.coerceIn(1, 50)) }
    }

    fun generatePasswords() {
        val s = _passwordState.value
        val generated = PasswordGeneratorEngine.generate(
            length = s.length,
            includeUppercase = s.includeUppercase,
            includeLowercase = s.includeLowercase,
            includeNumbers = s.includeNumbers,
            includeSymbols = s.includeSymbols,
            quantity = s.quantity,
        )
        _passwordState.update { it.copy(results = generated) }
    }

    fun resetPasswordGenerator() {
        _passwordState.value = PasswordGeneratorUiState()
    }

    companion object {
        private const val STOP_TIMEOUT = 5_000L

        val Factory = viewModelFactory {
            initializer { MToolViewModel(AppContainer.mToolNotepadRepository) }
        }
    }
}
