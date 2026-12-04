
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
import com.example.jarvis.voice.ElevenLabsTts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class JarvisApplication : Application() {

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

    lateinit var tts: ElevenLabsTts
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

        database = JarvisDatabase.getDatabase(this)
        repository = JarvisRepository(database.jarvisDao())
        archiveSettings = ArchiveSettingsStore(this)
        // The global active period only controls when records are compressed.
        // No archive entry is automatically deleted.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val cutoff = archiveSettings.getCompressionCutoff()
            if (cutoff != null) runCatching { repository.compactArchive(cutoff) }
        }

        llmClient = LlmClient(this)
        localModel = GemmaLocalModelEngine(this)

        appAccessRepository = AppAccessRepository(this)

        coordinatorAuthority = CoordinatorAuthority()

        engine = JarvisEngine(
            authority = coordinatorAuthority,
            repository = repository,
            llmClient = llmClient,
            localModel = localModel,
            appAccessRepository = appAccessRepository
        )

        tts = ElevenLabsTts(this)
        pairingManager = PairingManager(this)

        selfUpgradeManager = SelfUpgradeManager(repository)
        updateVerifier = UpdateVerifier(this)
        apkInstaller = ApkInstaller(this)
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
