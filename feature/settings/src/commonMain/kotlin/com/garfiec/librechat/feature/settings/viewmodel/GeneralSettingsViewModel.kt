package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.AppInfo
import com.garfiec.librechat.core.common.datetime.DateTimeFormatPrefs
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.DateTimePrefsStore
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.logging.PlatformInfo
import com.garfiec.librechat.core.model.config.BuildInfo
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.ui.certificates.CertificateDetails
import com.garfiec.librechat.core.ui.certificates.certificateDetails
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The plain-English text About's Copy diagnostics puts on the clipboard, after web's About tab. It
 * leaves out the server address, which can name a private host in a public bug report.
 */
internal fun aboutDiagnostics(
    appVersion: String,
    gitSha: String,
    serverVersion: String?,
    buildInfo: BuildInfo?,
    device: String,
    installSource: String,
): String = listOf(
    "Switchboard version: $appVersion",
    "Switchboard build: ${gitSha.ifBlank { DIAGNOSTICS_MISSING }}",
    "Install source: $installSource",
    "LibreChat version: ${serverVersion ?: DIAGNOSTICS_MISSING}",
    "Commit: ${buildInfo?.commit?.takeIf { it.isNotBlank() } ?: DIAGNOSTICS_MISSING}",
    "Branch: ${buildInfo?.branch?.takeIf { it.isNotBlank() } ?: DIAGNOSTICS_MISSING}",
    "Build date: ${buildInfo?.buildDate?.takeIf { it.isNotBlank() } ?: DIAGNOSTICS_MISSING}",
    "Device: $device",
).joinToString("\n")

private const val DIAGNOSTICS_MISSING = "—"

/** The Device line of [aboutDiagnostics]. */
internal fun diagnosticsDevice(platformInfo: PlatformInfo): String =
    "${platformInfo.osName} ${platformInfo.osVersion} · ${platformInfo.deviceModel}"

/** The Install source line of [aboutDiagnostics]: the build's channel, then what installed it. */
internal fun diagnosticsInstallSource(appInfo: AppInfo, platformInfo: PlatformInfo): String =
    listOfNotNull(appInfo.channel.wireName, platformInfo.installSource).joinToString(" · ")

/** The active server and how its certificate is trusted, combined first to stay within `combine`'s five-flow overload. */
private data class GeneralServer(val url: String, val trustedViaUserCa: Boolean, val certificate: CertificateDetails?)

/** Persisted preferences, combined first to stay within `combine`'s five-flow overload. */
private data class GeneralPrefs(
    val language: String,
    val dateTime: DateTimeFormatPrefs,
    val tabletGesture: Boolean,
    val showDrawerAgents: Boolean,
    val advancedSearch: Boolean,
    val homeChats: HomeChatPrefs,
)

/** Backs Language & region, About, Administration's admin panel link and the sidebar gesture. No network loads. */
class GeneralSettingsViewModel(
    private val settingsDataStore: SettingsDataStore,
    private val dateTimePrefsStore: DateTimePrefsStore,
    serverDataStore: ServerDataStore,
    configRepository: ConfigRepository,
    appInfo: AppInfo,
    private val preferenceStore: PreferenceStore,
    certificateTrust: CertificateTrustRegistry,
    platformInfo: PlatformInfo,
    trustStore: ServerTrustStore = ServerTrustStore(),
) : ViewModel() {

    private val device = diagnosticsDevice(platformInfo)
    private val installSource = diagnosticsInstallSource(appInfo, platformInfo)

    private val showLanguageDialog = MutableStateFlow(false)

    private val prefs = combine(
        settingsDataStore.selectedLanguage,
        dateTimePrefsStore.prefs,
        combine(
            settingsDataStore.tabletSidebarGestureEnabled,
            preferenceStore.observe(AppPreferences.ShowDrawerAgents),
        ) { gesture, showAgents -> gesture to showAgents },
        preferenceStore.observe(AppPreferences.AdvancedSearch),
        combine(
            settingsDataStore.thinkingOpenByDefault,
            preferenceStore.observe(AppPreferences.ArtifactDisplay),
            settingsDataStore.autoReadEnabled,
        ) { thinkingOpen, artifacts, autoRead -> HomeChatPrefs(thinkingOpen, artifacts, autoRead) },
    ) { language, dateTime, (tabletGesture, showDrawerAgents), advancedSearch, homeChats ->
        GeneralPrefs(language, dateTime, tabletGesture, showDrawerAgents, advancedSearch, homeChats)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val server = serverDataStore.currentUrlFlow.flatMapLatest { url ->
        combine(certificateTrust.observe(url), trustStore.trusted) { seen, trusted ->
            GeneralServer(
                url = url,
                trustedViaUserCa = seen?.lastGood?.authority == CertificateAuthority.UserInstalled,
                certificate = seen?.let { certificateDetails(it.endpoint, it, trusted[it.endpoint].orEmpty()) },
            )
        }
    }

    private val initial = GeneralSettingsUiState(appVersion = appInfo.versionName, gitSha = appInfo.gitSha)

    val uiState: StateFlow<GeneralSettingsUiState> = combine(
        showLanguageDialog,
        prefs,
        server,
        configRepository.startupConfig,
        configRepository.detectedBackendVersion,
    ) { languageDialog, prefs, server, config, version ->
        initial.copy(
            selectedLanguage = prefs.language,
            showLanguageDialog = languageDialog,
            dateTimePrefs = prefs.dateTime,
            tabletSidebarGestureEnabled = prefs.tabletGesture,
            showDrawerAgents = prefs.showDrawerAgents,
            advancedSearchEnabled = prefs.advancedSearch,
            serverUrl = server.url,
            serverTrustedViaUserCa = server.trustedViaUserCa,
            serverCertificate = server.certificate,
            buildInfo = config?.buildInfo,
            serverVersion = version,
            adminPanelUrl = config?.adminPanelURL?.takeIf { it.isNotBlank() },
            homeChats = prefs.homeChats,
            diagnostics = aboutDiagnostics(initial.appVersion, initial.gitSha, version, config?.buildInfo, device, installSource),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    fun showLanguageDialog() {
        showLanguageDialog.value = true
    }

    fun dismissLanguageDialog() {
        showLanguageDialog.value = false
    }

    fun setLanguage(languageCode: String) {
        viewModelScope.launch { settingsDataStore.setSelectedLanguage(languageCode) }
        showLanguageDialog.value = false
    }

    fun updateDateTimePrefs(transform: (DateTimeFormatPrefs) -> DateTimeFormatPrefs) {
        viewModelScope.launch { dateTimePrefsStore.update(transform) }
    }

    fun setTabletSidebarGestureEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setTabletSidebarGestureEnabled(enabled) }
    }

    fun setShowDrawerAgents(enabled: Boolean) {
        viewModelScope.launch { preferenceStore.set(AppPreferences.ShowDrawerAgents, enabled) }
    }

    fun setAdvancedSearchEnabled(enabled: Boolean) {
        viewModelScope.launch { preferenceStore.set(AppPreferences.AdvancedSearch, enabled) }
    }
}
