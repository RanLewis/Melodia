package com.lin0721.linmusic.core.melody

import com.lin0721.linmusic.core.auth.PlatformAuthProvider
import com.lin0721.linmusic.core.auth.PlatformAuthResult
import com.lin0721.linmusic.core.auth.PlatformQrKey
import com.lin0721.linmusic.core.auth.PlatformQrPollResult
import com.lin0721.linmusic.core.auth.PlatformUserDetail
import com.lin0721.linmusic.core.auth.StoredAccount
import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.platform.AccountId
import com.lin0721.linmusic.core.source.MusicPlatform

/**
 * Lewis Melody 平台鉴权提供方。
 *
 * 与网易云/酷狗不同，自建后端使用「地址 + 密码」连接（无二维码），
 * 因此扫码/短信入口明确不支持；connect() 由 [MelodyLoginViewModel] 调用，
 * 成功后按统一契约写入 UserPreferences(MELODY)，从而进入头像菜单的账号切换器。
 */
class MelodyAuthProvider(
    private val gateway: MelodyGateway,
    private val userPreferences: UserPreferences,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) : PlatformAuthProvider {

    override val platform: MusicPlatform = MusicPlatform.MELODY

    override suspend fun createQrLogin(): Result<PlatformQrKey> =
        Result.failure(UnsupportedOperationException("Lewis Melody 请使用后端地址与密码连接"))

    override suspend fun pollQrLogin(key: String): Result<PlatformQrPollResult> =
        Result.failure(UnsupportedOperationException("Lewis Melody 不支持扫码登录"))

    /** 密码连接：校验可连接 → 拉取账号资料 → 落盘为 Melody 平台账号。 */
    suspend fun connect(): Result<StoredAccount> = runCatching {
        gateway.verifyConnection().getOrThrow()
        val profile = gateway.fetchAccount().profile
        val uid = profile.userId
        val account = StoredAccount(
            uid = uid,
            nickname = profile.nickname.ifBlank { "Lewis Melody" },
            avatarUrl = profile.avatarUrl,
            cookies = "",
            lastLoginRefreshAt = nowMs(),
            lastUsedAt = nowMs(),
            platform = MusicPlatform.MELODY,
            platformUid = uid.toString(),
            credentials = mapOf("backend" to gateway.effectiveBaseUrl())
        )
        userPreferences.upsertPlatformAccount(account, activate = true)
        account
    }

    override suspend fun refreshSession(account: StoredAccount): Result<PlatformAuthResult> =
        runCatching {
            gateway.verifyConnection().getOrThrow()
            PlatformAuthResult(
                platform = MusicPlatform.MELODY,
                accountId = AccountId.of(MusicPlatform.MELODY, account.effectivePlatformUid),
                nickname = account.nickname,
                avatarUrl = account.avatarUrl,
                account = account
            )
        }

    override suspend fun fetchUserDetail(account: StoredAccount): Result<PlatformUserDetail> =
        runCatching {
            val profile = gateway.fetchAccount().profile
            PlatformUserDetail(
                accountId = AccountId.of(MusicPlatform.MELODY, account.effectivePlatformUid),
                nickname = profile.nickname.ifBlank { account.nickname },
                avatarUrl = profile.avatarUrl.ifBlank { account.avatarUrl }
            )
        }
}
