package com.cavefm.di

import com.cavefm.brain.AiProviderRegistry
import com.cavefm.brain.GeminiKeyVerifier
import com.cavefm.brain.GeminiLlmClient
import com.cavefm.brain.GeminiRouter
import com.cavefm.brain.GeminiTtsClient
import com.cavefm.brain.KeyFingerprint
import com.cavefm.brain.KeySlot
import com.cavefm.brain.KeyVerifyResult
import com.cavefm.brain.OpenAiCompatLlmProvider
import com.cavefm.brain.OpenAiCompatTtsProvider
import com.cavefm.brain.PromptBuilder
import com.cavefm.brain.ScriptGenerator
import com.cavefm.brain.permitsCloud
import com.cavefm.core.TimeProvider
import com.cavefm.radio.AssetFactory
import com.cavefm.radio.LiveBreakFactory
import com.cavefm.telemetry.TelemetryCollector
import okhttp3.OkHttpClient

/** AI sub-graph: router with persisted cooldowns, LLM/TTS gateways, break & asset factories. */
class AiGraph(
    private val storage: StorageGraph,
    private val http: OkHttpClient,
    private val clock: TimeProvider,
    private val telemetry: TelemetryCollector,
    private val bedDuckFor: () -> Float = { storage.settingsRepo.settings.value.audio.bedDuckDb },
) {
    private val prompts = PromptBuilder()
    val ttsClient = GeminiTtsClient(http)
    val keyVerifier = GeminiKeyVerifier(http)

    private fun keySlots(): List<KeySlot> = storage.secureStorage.geminiApiKeys().map { key -> KeySlot(KeyFingerprint.of(key), key) }

    var router: GeminiRouter = buildRouter()
        private set

    var scriptGenerator: ScriptGenerator =
        ScriptGenerator(GeminiLlmClient(http), router, prompts, clock, storage.logger)
        private set

    val voices =
        com.cavefm.brain.VoicePipeline(
            ttsClient,
            { router },
            { buildProviderRegistry() },
            clock,
            storage.synthesisBudget,
            offlineStrict = { storage.settingsRepo.settings.value.offlineStrict },
        )
    val breakFactory =
        LiveBreakFactory(
            scriptGenerator,
            router,
            ttsClient,
            storage.breaksCacheDir,
            clock,
            telemetry,
            storage.assetsRoot,
            storage.logger,
            voices = voices,
            localRegistryProvider = { buildProviderRegistry() },
            bedDuckDbFor = bedDuckFor,
        )

    val assetFactory =
        AssetFactory(
            assetsRoot = storage.assetsRoot,
            tts = ttsClient,
            apiKey = {
                storage.secureStorage
                    .geminiApiKeys()
                    .firstOrNull()
                    .orEmpty()
            },
            ttsModel = {
                storage.settingsRepo.settings.value.ttsModels
                    .first()
            },
            clock = clock,
            routerProvider = { router },
            bedGain = { storage.settingsRepo.settings.value.audio.bedDuckDb },
            budget = storage.synthesisBudget,
            voices = voices,
            lan = { storage.settingsRepo.settings.value.localLanAi },
            offlineStrict = { storage.settingsRepo.settings.value.offlineStrict },
        )

    private fun buildRouter(): GeminiRouter {
        val s = storage.settingsRepo.settings.value
        return GeminiRouter(
            keySlots(),
            s.llmModels,
            s.ttsModels,
            clock,
            observer =
                com.cavefm.telemetry.ProviderObserver(storage.scoreboard) {
                    if (storage.requests.trySend(it).isFailure) telemetry.recordQueueDrop("requests")
                },
        ).apply {
            restoreState(storage.routerStateStore.load())
        }
    }

    fun buildProviderRegistry(): AiProviderRegistry {
        val lan = storage.settingsRepo.settings.value.localLanAi
        val llms =
            buildList {
                if (lan.enabled && lan.baseUrl.isNotBlank()) {
                    add(OpenAiCompatLlmProvider(http, lan, { storage.secureStorage.localLanApiToken }))
                }
            }
        val ttsList =
            buildList {
                if (lan.enabled && lan.ttsEnabled && lan.baseUrl.isNotBlank()) {
                    add(OpenAiCompatTtsProvider(http, lan, { storage.secureStorage.localLanApiToken }))
                }
            }
        return AiProviderRegistry(llms, ttsList, allowCloudFailover = !lan.localOnly && lan.cloudFailoverEnabled)
    }

    fun persistRouterState() {
        storage.routerStateStore.save(router.exportState())
    }

    fun refreshKeys() {
        persistRouterState()
        storage.syncRedactorSecrets()
        router = buildRouter()
        scriptGenerator = ScriptGenerator(GeminiLlmClient(http), router, prompts, clock, storage.logger)
        breakFactory.refresh(scriptGenerator, router)
        telemetry.updateKeyMetrics(router.metrics())
    }

    suspend fun verifyGeminiKeys(): List<KeyVerifyResult> {
        val s = storage.settingsRepo.settings.value
        if (s.offlineStrict || !s.localLanAi.permitsCloud) return emptyList()
        val configured = (s.llmModels + s.ttsModels).distinct()
        val results = keyVerifier.verifyKeys(keySlots(), configured)
        val live = results.firstOrNull { it.ok }?.availableModels.orEmpty()
        if (live.isNotEmpty()) {
            val llm = GeminiKeyVerifier.discoverFreeLlmModels(live, s.llmModels)
            val tts = GeminiKeyVerifier.discoverTtsModels(live, s.ttsModels)
            if (llm.isNotEmpty() || tts.isNotEmpty()) {
                storage.settingsRepo.update { cur ->
                    cur.copy(
                        llmModels = llm.ifEmpty { cur.llmModels },
                        ttsModels = tts.ifEmpty { cur.ttsModels },
                    )
                }
                refreshKeys()
            }
            storage.logger.i(
                "Verified ${results.size} key(s); live free LLM=${llm.joinToString()} | TTS=${tts.joinToString()}",
            )
        }
        return results
    }
}
