package com.skydive.mobile

import android.app.Application
import com.skydive.mobile.agent.SkydiveAgentEngine
import com.skydive.mobile.data.SettingsStore
import com.skydive.mobile.data.UsageTracker
import com.skydive.mobile.llm.LlmClient
import com.skydive.mobile.typless.TyplessEngine

class SkydiveApp : Application() {

    lateinit var settingsStore: SettingsStore
        private set

    lateinit var usageTracker: UsageTracker
        private set

    lateinit var llmClient: LlmClient
        private set

    lateinit var agentEngine: SkydiveAgentEngine
        private set

    lateinit var typlessEngine: TyplessEngine
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsStore = SettingsStore(this)
        usageTracker = UsageTracker(this)
        llmClient = LlmClient()
        agentEngine = SkydiveAgentEngine(settingsStore, usageTracker, llmClient)
        typlessEngine = TyplessEngine(settingsStore, usageTracker, llmClient)
    }

    companion object {
        @Volatile
        lateinit var instance: SkydiveApp
            private set
    }
}
