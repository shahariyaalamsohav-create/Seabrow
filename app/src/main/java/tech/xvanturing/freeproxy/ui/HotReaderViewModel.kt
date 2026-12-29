package tech.xvanturing.freeproxy.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.hotreader.HotReaderApiClient
import tech.xvanturing.freeproxy.hotreader.HotReaderAutoCopyManager
import tech.xvanturing.freeproxy.hotreader.HotReaderPreferences
import tech.xvanturing.freeproxy.hotreader.HotReaderRepository
import tech.xvanturing.freeproxy.hotreader.HotReaderStateHolder
import tech.xvanturing.freeproxy.hotreader.MailAccount
import tech.xvanturing.freeproxy.hotreader.MailApiMode
import tech.xvanturing.freeproxy.hotreader.MailApiProvider
import tech.xvanturing.freeproxy.hotreader.MailFilterType
import tech.xvanturing.freeproxy.hotreader.parseBulkMailAccounts
import tech.xvanturing.freeproxy.hotreader.parseSingleMailAccount

class HotReaderViewModel(
    private val repository: HotReaderRepository,
) : ViewModel() {

    val accounts: StateFlow<List<MailAccount>> = repository.accounts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), emptyList())

    val preferences: StateFlow<HotReaderPreferences> = repository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), HotReaderPreferences())

    val runtimeStatus = HotReaderStateHolder.status

    val autoCopyStatus = HotReaderAutoCopyManager.status

    private val _refreshingIds = MutableStateFlow<Set<String>>(emptySet())
    val refreshingIds: StateFlow<Set<String>> = _refreshingIds.asStateFlow()

    fun setPreferences(
        apiProvider: MailApiProvider,
        apiMode: MailApiMode,
        filterType: MailFilterType,
    ) {
        viewModelScope.launch {
            repository.setPreferences(apiProvider, apiMode, filterType)
            val saved = repository.snapshotAccounts()
            if (saved.isNotEmpty()) {
                refreshAccountsInternal(saved)
            }
        }
    }

    fun setAutoCopyLatestCode(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoCopyLatestCode(enabled)
        }
    }

    fun setAutoCopyFirebaseSignal(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoCopyFirebaseSignal(enabled)
        }
    }

    fun saveSingleAccount(
        rawLine: String,
        apiProvider: MailApiProvider,
        apiMode: MailApiMode,
        filterType: MailFilterType,
        onResult: (savedCount: Int) -> Unit,
    ) {
        val parsed = parseSingleMailAccount(rawLine, apiMode, filterType, apiProvider)
        if (parsed == null) {
            onResult(0)
            return
        }
        viewModelScope.launch {
            repository.addAccounts(listOf(parsed))
            onResult(1)
            refreshAccountsInternal(listOf(parsed))
        }
    }

    fun saveBulkAccounts(
        rawText: String,
        apiProvider: MailApiProvider,
        apiMode: MailApiMode,
        filterType: MailFilterType,
        onResult: (savedCount: Int) -> Unit,
    ) {
        val parsed = parseBulkMailAccounts(rawText, apiMode, filterType, apiProvider)
        if (parsed.isEmpty()) {
            onResult(0)
            return
        }
        viewModelScope.launch {
            repository.addAccounts(parsed)
            onResult(parsed.size)
            refreshAccountsInternal(parsed)
        }
    }

    fun deleteAccount(id: String) {
        viewModelScope.launch {
            repository.deleteAccount(id)
        }
    }

    fun deleteAllAccounts() {
        viewModelScope.launch {
            repository.deleteAll()
        }
    }

    fun refreshAccount(account: MailAccount) {
        if (account.id in _refreshingIds.value) return
        viewModelScope.launch {
            refreshAccountsInternal(listOf(account))
        }
    }

    private suspend fun refreshAccountsInternal(targets: List<MailAccount>) {
        val toFetch = targets.filterNot { it.id in _refreshingIds.value }
        if (toFetch.isEmpty()) return
        val ids = toFetch.map { it.id }.toSet()
        _refreshingIds.value = _refreshingIds.value + ids
        try {
            val semaphore = Semaphore(MAX_CONCURRENT_REFRESHES)
            coroutineScope {
                toFetch.map { account ->
                    async {
                        try {
                            val result = semaphore.withPermit {
                                HotReaderApiClient.fetchCode(account)
                            }
                            repository.updateAccountResults(mapOf(account.id to result))
                        } finally {
                            _refreshingIds.value = _refreshingIds.value - account.id
                        }
                    }
                }.awaitAll()
            }
        } finally {
            _refreshingIds.value = _refreshingIds.value - ids
        }
    }

    companion object {
        private const val STOP_TIMEOUT = 5_000L
        private const val MAX_CONCURRENT_REFRESHES = 5

        val Factory = viewModelFactory {
            initializer { HotReaderViewModel(AppContainer.hotReaderRepository) }
        }
    }
}
