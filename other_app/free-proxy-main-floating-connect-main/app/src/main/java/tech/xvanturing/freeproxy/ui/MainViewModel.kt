package tech.xvanturing.freeproxy.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.data.AutoClickerProfileRepository
import tech.xvanturing.freeproxy.data.ProxyRepository
import tech.xvanturing.freeproxy.data.model.AppSettings
import tech.xvanturing.freeproxy.data.model.AutoClickerPreset
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetImportResult
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetTransfer
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.SavedClickTarget
import tech.xvanturing.freeproxy.data.model.ThemeMode
import tech.xvanturing.freeproxy.vpn.AutoClickerManager
import tech.xvanturing.freeproxy.vpn.AutoClickerOverlayService
import tech.xvanturing.freeproxy.vpn.AutoClickerStateHolder
import tech.xvanturing.freeproxy.vpn.ProxyTimerStateHolder
import tech.xvanturing.freeproxy.vpn.VpnStateHolder
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(
    private val repository: ProxyRepository,
    private val clickerProfileRepository: AutoClickerProfileRepository,
) : ViewModel() {

    val profiles: StateFlow<List<ProxyProfile>> = repository.profiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), emptyList())

    val activeProfile: StateFlow<ProxyProfile?> = repository.activeProfile
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), null)

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), AppSettings())

    val permissionsOnboardingShown: StateFlow<Boolean?> = repository.permissionsOnboardingShown
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), null)

    val vpnState = VpnStateHolder.state

    val timerState = ProxyTimerStateHolder.state

    val isAccessibilityConnected = AutoClickerStateHolder.isAccessibilityConnected

    val isClickerOverlayShowing = AutoClickerStateHolder.isOverlayShowing

    val clickTargets = AutoClickerStateHolder.targets

    val clickerProfiles: StateFlow<List<AutoClickerProfile>> = clickerProfileRepository.profiles
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT),
            listOf(
                AutoClickerProfile(id = "profile1", number = 1, name = "Profile 1"),
                AutoClickerProfile(id = "profile2", number = 2, name = "Profile 2"),
                AutoClickerProfile(id = "profile3", number = 3, name = "Profile 3"),
            ),
        )

    val activeClickerProfile: StateFlow<AutoClickerProfile> = clickerProfileRepository.activeProfile
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT),
            AutoClickerProfile(id = "profile1", number = 1, name = "Profile 1"),
        )

    val clickerPresets: StateFlow<List<AutoClickerPreset>> = clickerProfileRepository.presets
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT),
            emptyList(),
        )

    fun newProfileId(): String = repository.newProfileId()

    fun saveProfile(profile: ProxyProfile) {
        viewModelScope.launch { repository.upsertProfile(profile) }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch { repository.deleteProfile(id) }
    }

    /**
     * 选中配置。[onCommitted] 在写入落盘后触发 —— 需要通知运行中的服务热切换时，
     * 必须等落盘完成再发请求，否则服务侧可能读到旧配置。
     */
    fun selectProfile(id: String, onCommitted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.setActiveProfile(id)
            onCommitted()
        }
    }

    fun duplicateProfile(profile: ProxyProfile) {
        viewModelScope.launch {
            repository.upsertProfile(
                profile.copy(id = repository.newProfileId(), name = "${profile.name} (2)"),
            )
        }
    }

    fun importProfilesFromText(
        rawText: String,
        defaultType: tech.xvanturing.freeproxy.data.model.ProxyType =
            tech.xvanturing.freeproxy.data.model.ProxyType.SOCKS5,
        onComplete: (tech.xvanturing.freeproxy.data.model.ProxyProfileImportResult) -> Unit,
    ) {
        viewModelScope.launch {
            val parsed = tech.xvanturing.freeproxy.data.model.ProxyProfileTransfer.parseImport(
                rawText = rawText,
                defaultType = defaultType,
                idGenerator = repository::newProfileId,
            )
            val result = if (parsed.isEmpty()) {
                tech.xvanturing.freeproxy.data.model.ProxyProfileImportResult(0, 0)
            } else {
                repository.importProfiles(parsed)
            }
            onComplete(result)
        }
    }

    fun exportProfilesJson(): String =
        tech.xvanturing.freeproxy.data.model.ProxyProfileTransfer.exportToJson(profiles.value)

    fun exportProfilesUriLines(): String =
        tech.xvanturing.freeproxy.data.model.ProxyProfileTransfer.exportToUriLines(profiles.value)

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }

    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }

    fun setFloatingButtonEnabled(enabled: Boolean) = update { it.copy(floatingButtonEnabled = enabled) }

    fun markPermissionsOnboardingShown() {
        viewModelScope.launch { repository.setPermissionsOnboardingShown(true) }
    }

    fun setTimerConfig(
        initialDelaySeconds: Int,
        connectDurationSeconds: Int,
        disconnectDurationSeconds: Int,
        loopEnabled: Boolean,
        onCommitted: () -> Unit = {},
    ) {
        viewModelScope.launch {
            repository.updateSettings {
                it.copy(
                    timerInitialDelaySeconds = initialDelaySeconds.coerceIn(0, MAX_TIMER_SECONDS),
                    timerConnectDurationSeconds = connectDurationSeconds.coerceIn(1, MAX_TIMER_SECONDS),
                    timerDisconnectDurationSeconds = disconnectDurationSeconds.coerceIn(1, MAX_TIMER_SECONDS),
                    timerLoopEnabled = loopEnabled,
                )
            }
            onCommitted()
        }
    }

    fun setAutoClickerConfig(
        enabled: Boolean,
        leadBeforeConnectSeconds: Int,
        durationSeconds: Int,
        nextLoopShiftSeconds: Int,
        onCommitted: () -> Unit = {},
    ) {
        viewModelScope.launch {
            repository.updateSettings {
                it.copy(
                    autoClickerEnabled = enabled,
                    clickLeadBeforeConnectSeconds = leadBeforeConnectSeconds.coerceIn(0, MAX_TIMER_SECONDS),
                    clickDurationSeconds = durationSeconds.coerceIn(1, MAX_TIMER_SECONDS),
                    nextLoopClickShiftSeconds = nextLoopShiftSeconds.coerceIn(
                        -AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                        AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                    ),
                )
            }
            onCommitted()
        }
    }

    fun setClickAutoLoopEnabled(enabled: Boolean) = update { it.copy(clickAutoLoopEnabled = enabled) }

    fun selectClickerProfile(profileId: String) {
        viewModelScope.launch {
            clickerProfileRepository.setActiveProfile(profileId)
        }
    }

    fun createClickerProfile() {
        viewModelScope.launch {
            clickerProfileRepository.createProfile()
        }
    }

    fun deleteClickerProfile(profileId: String) {
        viewModelScope.launch {
            clickerProfileRepository.deleteProfile(profileId)
        }
    }

    fun saveClickerPreset(
        name: String,
        onSaved: (AutoClickerPreset) -> Unit = {},
    ) {
        viewModelScope.launch {
            val currentSettings = settings.value
            val profilesSnapshot = snapshotProfilesWithLiveCoords()
            val activeId = clickerProfileRepository.snapshotActiveProfile().id
            val preset = clickerProfileRepository.savePreset(
                name = name,
                profilesSnapshot = profilesSnapshot,
                activeProfileIdSnapshot = activeId,
                leadBeforeConnectSeconds = currentSettings.clickLeadBeforeConnectSeconds,
                durationSeconds = currentSettings.clickDurationSeconds,
                nextLoopShiftSeconds = currentSettings.nextLoopClickShiftSeconds,
                autoLoopEnabled = currentSettings.clickAutoLoopEnabled,
            )
            onSaved(preset)
        }
    }

    fun overwriteClickerPreset(
        presetId: String,
        onUpdated: (AutoClickerPreset) -> Unit = {},
    ) {
        viewModelScope.launch {
            val currentSettings = settings.value
            val profilesSnapshot = snapshotProfilesWithLiveCoords()
            val activeId = clickerProfileRepository.snapshotActiveProfile().id
            val updated = clickerProfileRepository.overwritePreset(
                presetId = presetId,
                profilesSnapshot = profilesSnapshot,
                activeProfileIdSnapshot = activeId,
                leadBeforeConnectSeconds = currentSettings.clickLeadBeforeConnectSeconds,
                durationSeconds = currentSettings.clickDurationSeconds,
                nextLoopShiftSeconds = currentSettings.nextLoopClickShiftSeconds,
                autoLoopEnabled = currentSettings.clickAutoLoopEnabled,
            )
            if (updated != null) {
                onUpdated(updated)
            }
        }
    }

    fun renameClickerPreset(presetId: String, newName: String) {
        viewModelScope.launch {
            clickerProfileRepository.renamePreset(presetId, newName)
        }
    }

    fun deleteClickerPreset(presetId: String) {
        viewModelScope.launch {
            clickerProfileRepository.deletePreset(presetId)
        }
    }

    fun exportClickerPresetsJson(): String =
        AutoClickerPresetTransfer.exportToJson(clickerPresets.value)

    fun exportSingleClickerPresetJson(preset: AutoClickerPreset): String =
        AutoClickerPresetTransfer.exportSingleToJson(preset)

    fun importClickerPresetsFromText(
        rawText: String,
        onComplete: (AutoClickerPresetImportResult) -> Unit,
    ) {
        viewModelScope.launch {
            val parsed = AutoClickerPresetTransfer.parseImport(rawText)
            val result = if (parsed.isEmpty()) {
                AutoClickerPresetImportResult(addedCount = 0, skippedDuplicates = 0)
            } else {
                clickerProfileRepository.importPresets(parsed)
            }
            onComplete(result)
        }
    }

    fun applyClickerPreset(
        preset: AutoClickerPreset,
        onApplied: () -> Unit = {},
    ) {
        viewModelScope.launch {
            AutoClickerManager.stopClicking()
            clickerProfileRepository.replaceAllProfiles(
                newProfiles = preset.profiles,
                newActiveProfileId = preset.activeProfileId,
            )
            repository.updateSettings {
                it.copy(
                    clickLeadBeforeConnectSeconds = preset.leadBeforeConnectSeconds.coerceIn(0, MAX_TIMER_SECONDS),
                    clickDurationSeconds = preset.durationSeconds.coerceIn(1, MAX_TIMER_SECONDS),
                    nextLoopClickShiftSeconds = preset.nextLoopShiftSeconds.coerceIn(
                        -AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                        AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                    ),
                    clickAutoLoopEnabled = preset.autoLoopEnabled,
                )
            }
            val byProfile = preset.profiles.associate { profile ->
                profile.id to profile.targets.map { it.toClickTargetPoint() }
            }
            AutoClickerStateHolder.updateTargetsByProfile(byProfile, preset.activeProfileId)
            AutoClickerStateHolder.notifyPresetApplied()
            onApplied()
        }
    }

    private suspend fun snapshotProfilesWithLiveCoords(): List<AutoClickerProfile> {
        val stored = clickerProfileRepository.snapshotProfiles()
        val liveByProfile = AutoClickerStateHolder.targetsByProfile.value
        if (liveByProfile.isEmpty()) return stored
        return stored.map { profile ->
            val live = liveByProfile[profile.id]
            if (live.isNullOrEmpty()) {
                profile
            } else {
                val storedById = profile.targets.associateBy { it.id }
                val merged = live.map { point ->
                    val existing = storedById[point.id]
                    if (existing != null && existing.delayMs == point.delayMs) {
                        existing.copy(x = point.x, y = point.y)
                    } else {
                        SavedClickTarget(
                            id = point.id,
                            x = point.x,
                            y = point.y,
                            delayValue = point.delayMs.coerceAtLeast(SavedClickTarget.MIN_DELAY_MS),
                            delayUnitName = SavedClickTarget.UNIT_MILLISECONDS,
                        )
                    }
                }
                profile.copy(targets = merged)
            }
        }
    }

    fun setDnsServer(value: String) = update { it.copy(dnsServer = value) }

    fun setMtu(value: Int) = update { it.copy(mtu = value.coerceIn(576, 9000)) }

    fun setEnableIpv6(enabled: Boolean) = update { it.copy(enableIpv6 = enabled) }

    fun setBypassLan(enabled: Boolean) = update { it.copy(bypassLan = enabled) }

    fun setAutoStart(enabled: Boolean) = update { it.copy(autoStart = enabled) }

    fun setStopOnNetworkLoss(enabled: Boolean) = update { it.copy(stopOnNetworkLoss = enabled) }

    fun setDnsBlockEnabled(enabled: Boolean) = update { it.copy(dnsBlockEnabled = enabled) }

    fun setDnsBlockResponseIp(value: String) = update { it.copy(dnsBlockResponseIp = value) }

    fun toggleDnsBlockApp(packageName: String) = update { current ->
        val updated = current.dnsBlockApps.toMutableSet()
        if (!updated.add(packageName)) updated.remove(packageName)
        current.copy(dnsBlockApps = updated)
    }

    /**
     * 添加域名规则；导入与手动添加共用，重复项由集合语义自动去掉。
     *
     * @param sourcePackage 从日志添加时记录来源应用的包名，仅作展示，不影响匹配。
     */
    fun addDnsBlockDomains(domains: Collection<String>, sourcePackage: String? = null) = update { current ->
        val normalized = domains.mapNotNull { normalizeDomain(it) }
        val sources = if (sourcePackage == null || normalized.isEmpty()) {
            current.dnsBlockDomainSources
        } else {
            current.dnsBlockDomainSources + normalized.associateWith { sourcePackage }
        }
        current.copy(
            dnsBlockDomains = current.dnsBlockDomains + normalized,
            dnsBlockDomainSources = sources,
        )
    }

    fun removeDnsBlockDomain(domain: String) = update { current ->
        current.copy(
            dnsBlockDomains = current.dnsBlockDomains - domain,
            dnsBlockDomainSources = current.dnsBlockDomainSources - domain,
        )
    }

    fun resetSettings() = update {
        // 外观偏好与拦截名单属于个人积累，重置网络参数时不要一并抹掉
        AppSettings(
            themeMode = it.themeMode,
            dynamicColor = it.dynamicColor,
            floatingButtonEnabled = it.floatingButtonEnabled,
            routingMode = it.routingMode,
            selectedApps = it.selectedApps,
            dnsBlockEnabled = it.dnsBlockEnabled,
            dnsBlockApps = it.dnsBlockApps,
            dnsBlockDomains = it.dnsBlockDomains,
            dnsBlockDomainSources = it.dnsBlockDomainSources,
            dnsBlockResponseIp = it.dnsBlockResponseIp,
        )
    }

    /** 与 [tech.xvanturing.freeproxy.vpn.dns.DnsBlocker] 的规范化保持一致：小写、去根点。 */
    private fun normalizeDomain(raw: String): String? =
        raw.trim().lowercase().removeSuffix(".").ifEmpty { null }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repository.updateSettings(transform) }
    }

    companion object {
        private const val STOP_TIMEOUT = 5_000L
        const val MAX_TIMER_SECONDS = 86_400

        val Factory = viewModelFactory {
            initializer {
                MainViewModel(
                    repository = AppContainer.proxyRepository,
                    clickerProfileRepository = AppContainer.autoClickerProfileRepository,
                )
            }
        }
    }
}
