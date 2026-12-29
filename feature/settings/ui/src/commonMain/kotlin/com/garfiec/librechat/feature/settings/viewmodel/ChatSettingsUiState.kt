package com.garfiec.librechat.feature.settings.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.ArtifactsMode
import com.garfiec.librechat.core.model.preferences.ArtifactDisplayMode
import com.garfiec.librechat.core.model.preferences.ArtifactLibraryDecision
import com.garfiec.librechat.core.model.preferences.ArtifactLibrarySubject
import com.garfiec.librechat.core.model.preferences.DuringRunAction
import com.garfiec.librechat.core.model.preferences.InlineArtifactPrefs
import com.garfiec.librechat.core.model.preferences.LatexRenderer
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import com.garfiec.librechat.core.model.preferences.StarredModelsDisplay
import com.garfiec.librechat.core.model.preferences.TTS_SOURCE_DEVICE
import com.garfiec.librechat.core.model.preferences.UploadRoutingMode
import com.garfiec.librechat.core.model.preferences.WebSearchPreference
import com.garfiec.librechat.core.model.speech.TtsVoice

@Immutable
data class ChatSettingsUiState(
    /** A voice preview or playback failure for the snackbar; cleared by [ChatSettingsViewModel.dismissError]. */
    val error: SpeechFailure? = null,
    // Chat preferences
    /** Whether a reply's reasoning block starts expanded; the block itself is always shown. */
    val thinkingOpenByDefault: Boolean = false,
    /** What the composer's send does mid-run (v0.8.8 steering): inject into the running reply,
     *  or queue for after it. Honoured only where the server supports steering. */
    val duringRunAction: DuringRunAction = DuringRunAction.STEER,
    val uploadRoutingMode: UploadRoutingMode = UploadRoutingMode.AUTO,
    val showImageDescriptions: Boolean = false,
    val showSiteIcons: Boolean = false,
    val dismissKeyboardOnSend: Boolean = true,
    // Speech settings
    val autoReadEnabled: Boolean = false,
    val selectedVoice: TtsVoice? = null,
    val availableVoices: List<TtsVoice> = emptyList(),
    val sttEngine: String = "",
    val sttLanguage: String = "",
    val sttAutoSend: Boolean = false,
    /** Mobile-only: prefer the platform on-device recognizer for the Browser engine. Default ON. */
    val sttOnDevice: Boolean = true,
    /** Mobile-only: stop dictation at end-of-speech (hands-free) vs. run continuously. Default OFF. */
    val sttEndOfSpeech: Boolean = false,
    /** The microphone opens again once the reply to a spoken message has been read aloud. */
    val handsFreeConversation: Boolean = false,
    /** Whether the server has external STT (Whisper) configured — gates the External engine option. */
    val serverSttEnabled: Boolean = false,
    /**
     * Whether the server has TTS configured (`ttsExternal`). Gates the Server TTS source and the
     * voices fetch, which a server without TTS answers with a 500. False until the config loads.
     */
    val serverTtsEnabled: Boolean = false,
    val ttsSpeechRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val ttsDeviceVoiceName: String = "",
    val ttsSource: String = TTS_SOURCE_DEVICE,
    val availableDeviceVoices: List<DeviceVoiceInfo> = emptyList(),
    // TTS preview
    val isTtsPreviewPlaying: Boolean = false,
    val latexRenderer: LatexRenderer = LatexRenderer.KATEX,
    // Mobile-only: how pinned models/agents surface in the model-selection sheet
    val starredModelsDisplay: StarredModelsDisplay = StarredModelsDisplay.GROUPED,
    // Mobile-only: open new chats on the last-used model instead of the server's prioritized spec
    val preferLastUsedModel: Boolean = false,
    // Mobile-only: which web search the chat's one web-search control tries first
    val webSearchFirst: WebSearchPreference = WebSearchPreference.LIBRECHAT_FIRST,
    // Mobile-only: whether side chats are deleted with the visit or kept as chats
    val sideChatStorage: SideChatStorage = SideChatStorage.TEMPORARY,
    /** Long user messages render collapsed with Show more (web's `collapseLongUserMessages`). */
    val collapseLongUserMessages: Boolean = true,
    /** The chat scrolls along with a reply being written (web's `followResponse`). */
    val followResponse: Boolean = true,
    /** A reply's tool calls start expanded (web's `autoExpandTools`). */
    val actionsOpenByDefault: Boolean = false,
    /** Settings › Chat "Resize images before upload", as the user set it. */
    val clientImageResizePreference: Boolean = true,
    /** The admin's `clientImageResize.enabled` when set (the user's choice is then ignored); null otherwise. */
    val clientImageResizeAdmin: Boolean? = null,
    // Inline artifact rendering (per-type toggles)
    val inlineArtifactPrefs: InlineArtifactPrefs = InlineArtifactPrefs(),
    // Artifact viewer presentation (bottom sheet vs full screen + selector visibility)
    val artifactDisplayMode: ArtifactDisplayMode = ArtifactDisplayMode.AUTOMATIC,
    // What the Artifacts tool is taught when on; app-wide, read by chat's request
    val artifactsMode: ArtifactsMode = ArtifactsMode.DEFAULT,
)

/**
 * A device voice offered on the Voice page; [id] is what Settings stores and playback looks up. It must
 * be unique per voice: iOS reuses a voice's [name] across locales.
 */
data class DeviceVoiceInfo(
    val id: String,
    val name: String,
    val locale: String,
)

/** Speech failures the page shows; the screen maps each to its string. */
enum class SpeechFailure { VOICE_PREVIEW, PLAYBACK }

/** Which server-gated rows the Chats and Advanced pages show; each follows the gate chat or web uses. */
@Immutable
data class ChatSettingsGates(
    val contextUsage: Boolean = false,
    val presets: Boolean = true,
    val apiKeys: Boolean = true,
    /** The server offers web's side chats, so there is a choice to make. */
    val savedSideChats: Boolean = false,
)

/** A flagged artifact library and what applies to it on this device. */
data class ArtifactLibraryChoice(val subject: ArtifactLibrarySubject, val decision: ArtifactLibraryDecision)
