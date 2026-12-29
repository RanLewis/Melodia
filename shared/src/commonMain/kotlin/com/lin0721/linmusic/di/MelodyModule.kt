package com.lin0721.linmusic.di

import com.lin0721.linmusic.core.network.BackendHttpTransport
import com.lin0721.linmusic.core.network.DefaultBackendHttpTransport
import com.lin0721.linmusic.core.melody.MelodyAuthProvider
import com.lin0721.linmusic.core.melody.MelodyGateway
import com.lin0721.linmusic.core.melody.MelodyPlaybackProvider
import com.lin0721.linmusic.core.melody.MelodyPlatformAlbumRepository
import com.lin0721.linmusic.core.melody.MelodyPlatformArtistRepository
import com.lin0721.linmusic.core.melody.MelodyPlatformPlaylistRepository
import com.lin0721.linmusic.core.melody.MelodyPlatformSearchRepository
import com.lin0721.linmusic.core.melody.MelodyUserPlaylistRepository
import org.koin.dsl.module

/**
 * Lewis Melody 平台依赖：网关、播放提供者与四大只读仓储。
 * 依赖 ApiCapturePreferences（各端模块已注册）提供后端地址/密码/token。
 */
val melodyModule = module {
    single<BackendHttpTransport> { DefaultBackendHttpTransport }
    single { MelodyGateway(get(), get()) }
    single { MelodyAuthProvider(get(), get()) }
    single { MelodyPlaybackProvider(get()) }
    single { MelodyPlatformSearchRepository(get()) }
    single { MelodyPlatformPlaylistRepository(get()) }
    single { MelodyPlatformAlbumRepository(get()) }
    single { MelodyPlatformArtistRepository(get()) }
    single { MelodyUserPlaylistRepository(get()) }
}
