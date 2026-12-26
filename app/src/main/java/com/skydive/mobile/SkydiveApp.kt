package com.skydive.mobile

import android.app.Application
import com.skydive.mobile.agent.SkydiveAgentEngine
import com.skydive.mobile.data.SettingsStore
import com.skydive.mobile.data.UsageTracker
import com.skydive.mobile.llm.LlmClient

class SkydiveApp : Application() {

    lateinit var settingsStore: SettingsStore
        private set

    lateinit var usageTracker: UsageTracker
        private set

    lateinit var llmClient: LlmClient
        private set

    lateinit var agentEngine: SkydiveAgentEngine
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsStore = SettingsStore(this)
        usageTracker = UsageTracker(this)
        llmClient = LlmClient()
        agentEngine = SkydiveAgentEngine(settingsStore, usageTracker, llmClient)
    }

    companion object {
        @Volatile
        lateinit var instance: SkydiveApp
            private set
    }
}
