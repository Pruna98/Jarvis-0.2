
package com.example.jarvis

import android.app.Application
import com.example.jarvis.ai.LlmClient
import com.example.jarvis.ai.GemmaLocalModelEngine
import com.example.jarvis.apps.AppAccessRepository
import com.example.jarvis.database.JarvisDatabase
import com.example.jarvis.database.JarvisRepository
import com.example.jarvis.database.ArchiveSettingsStore
import com.example.jarvis.core.JarvisEngine
import com.example.jarvis.core.CoordinatorAuthority
import com.example.jarvis.pairing.PairingManager
import com.example.jarvis.updater.ApkInstaller
import com.example.jarvis.updater.SelfUpgradeManager
import com.example.jarvis.updater.UpdateVerifier
import com.example.jarvis.voice.LocalTts
import com.example.jarvis.archive.JarvisDayNightStore
import com.example.jarvis.archive.NightArchiveAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

class JarvisApplication : Application() {

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var nightAnalysisJob: Job? = null

    lateinit var database: JarvisDatabase
        private set

    lateinit var repository: JarvisRepository
        private set

    lateinit var archiveSettings: ArchiveSettingsStore
        private set

    lateinit var llmClient: LlmClient
        private set

    lateinit var localModel: GemmaLocalModelEngine
        private set

    lateinit var appAccessRepository: AppAccessRepository
        private set

    lateinit var engine: JarvisEngine
        private set

    lateinit var coordinatorAuthority: CoordinatorAuthority
        private set

    lateinit var tts: LocalTts
        private set

    lateinit var pairingManager: PairingManager
        private set

    lateinit var selfUpgradeManager: SelfUpgradeManager
        private set

    lateinit var updateVerifier: UpdateVerifier
        private set

    lateinit var apkInstaller: ApkInstaller
        private set

    override fun onCreate() {
        super.onCreate()
        reportToTester("JARVIS_APPLICATION_CREATE", "Application.onCreate начат")

        database = JarvisDatabase.getDatabase(this)
        coordinatorAuthority = CoordinatorAuthority(this)
        repository = JarvisRepository(database.jarvisDao(), coordinatorAuthority)
        archiveSettings = ArchiveSettingsStore(this)
        // The global active period only controls when records are compressed.
        // No archive entry is automatically deleted.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            // Complete the one-time plaintext-to-encrypted archive migration before compaction.
            runCatching { repository.ensureArchiveEncryption() }
            val cutoff = archiveSettings.getCompressionCutoff()
            if (cutoff != null) runCatching { repository.compactArchive(cutoff) }
        }

        llmClient = LlmClient(this)
        localModel = GemmaLocalModelEngine(this)

        appAccessRepository = AppAccessRepository(this)

        engine = JarvisEngine(
            authority = coordinatorAuthority,
            repository = repository,
            llmClient = llmClient,
            localModel = localModel,
            appAccessRepository = appAccessRepository
        )

        reportToTester("ENGINE_INITIALIZED", "JarvisEngine и CoordinatorAuthority созданы")
        reportToTester("ROOM_INITIALIZED", "Room database и repository созданы")

        tts = LocalTts(this)
        pairingManager = PairingManager(this)

        selfUpgradeManager = SelfUpgradeManager(repository)
        updateVerifier = UpdateVerifier(this)
        apkInstaller = ApkInstaller(this)

        // If the device/app process was interrupted during night mode, resume
        // unfinished local batches on the next app process start.
        if (JarvisDayNightStore(this).getMode() == "Ночь") {
            startNightArchiveAnalysis()
        }
    }

    private fun reportToTester(event: String, detail: String) {
        runCatching {
            sendBroadcast(android.content.Intent("com.example.jarvistester.DIAGNOSTIC_EVENT").apply {
                setPackage("com.example.jarvistester")
                putExtra("source_package", packageName)
                putExtra("event", event)
                putExtra("detail", detail)
                putExtra("timestamp", System.currentTimeMillis())
            })
        }
    }

    @Synchronized
    fun startNightArchiveAnalysis() {
        if (nightAnalysisJob?.isActive == true) return
        nightAnalysisJob = backgroundScope.launch {
            val result = NightArchiveAnalyzer(this@JarvisApplication, repository, localModel).run()
            repository.recordAuditEvent(
                taskId = "night-analysis-result-${System.currentTimeMillis()}",
                eventType = "NIGHT_ANALYSIS_STATUS",
                actor = "Jarvis",
                detail = result.message,
                success = result.message == "Анализ завершён."
            )
        }
    }

    override fun onTerminate() {
        try {
            pairingManager.stop()
        } catch (_: Exception) {
        }

        try {
            tts.shutdown()
        } catch (_: Exception) {
        }

        try {
            llmClient.shutdown()
        } catch (_: Exception) {
        }

        try {
            localModel.shutdown()
        } catch (_: Exception) {
        }

        super.onTerminate()
    }
}
