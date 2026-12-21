package com.lin0721.linmusic.di

import com.lin0721.linmusic.core.apiintercept.ApiCaptureDispatcher
import com.lin0721.linmusic.core.apiintercept.ApiCapturePreferences
import com.lin0721.linmusic.core.apiintercept.ApiCaptureSettings
import com.lin0721.linmusic.core.apiintercept.BackendReporter
import com.lin0721.linmusic.core.plugin.ScriptSandboxFactory
import com.lin0721.linmusic.core.preferences.PreferencesStores
import com.lin0721.linmusic.core.preferences.get
import com.lin0721.linmusic.core.source.AudioSourceProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.lin0721.linmusic.core.source.LxAudioSourceProvider
import com.lin0721.linmusic.core.source.LxPluginRuntime
import com.lin0721.linmusic.core.source.PlatformSearchProvider
import com.lin0721.linmusic.feature.source.plugin.LxPluginEngine
import com.lin0721.linmusic.feature.source.plugin.WebViewScriptSandboxFactory
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module

// LX Music 插件沙盒与音源注入模块；脚本沙盒工厂与插件系统共用
val lxPluginModule = module {
    single { ApiCapturePreferences(PreferencesStores.get(androidContext(), PreferencesStores.API_CAPTURE)) }
    single { BackendReporter(get(), get()) }
    single {
        ApiCaptureDispatcher(
            preferences = get(),
            sandboxFactory = get<ScriptSandboxFactory>(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            reporter = get(),
            json = get()
        )
    }
    single { ApiCaptureSettings(get(), get(), CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
    single<ScriptSandboxFactory> { WebViewScriptSandboxFactory(androidContext()) }
    single { LxPluginEngine(get()) } bind LxPluginRuntime::class
    single<AudioSourceProvider>(named("lx")) {
        LxAudioSourceProvider(get<LxPluginRuntime>(), get(), getAll<PlatformSearchProvider>())
    }
}
