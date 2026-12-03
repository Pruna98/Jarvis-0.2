
package com.example.jarvis

import android.app.Application
import com.example.jarvis.ai.LlmClient
import com.example.jarvis.ai.UnavailableLocalModelEngine
import com.example.jarvis.apps.AppAccessRepository
import com.example.jarvis.database.JarvisDatabase
import com.example.jarvis.database.JarvisRepository
import com.example.jarvis.core.JarvisEngine
import com.example.jarvis.pairing.PairingManager
import com.example.jarvis.updater.ApkInstaller
import com.example.jarvis.updater.SelfUpgradeManager
import com.example.jarvis.updater.UpdateVerifier
import com.example.jarvis.voice.ElevenLabsTts

class JarvisApplication : Application() {

    lateinit var database: JarvisDatabase
        private set

    lateinit var repository: JarvisRepository
        private set

    lateinit var llmClient: LlmClient
        private set

    lateinit var localModel: UnavailableLocalModelEngine
        private set

    lateinit var appAccessRepository: AppAccessRepository
        private set

    lateinit var engine: JarvisEngine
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

        llmClient = LlmClient(this)
        localModel = UnavailableLocalModelEngine()

        appAccessRepository = AppAccessRepository(this)

        engine = JarvisEngine(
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
