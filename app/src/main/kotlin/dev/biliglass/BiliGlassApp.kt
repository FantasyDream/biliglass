package dev.biliglass

import android.app.Application
import dev.biliglass.data.network.AndroidLogDiagnostics
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.Diagnostics
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.RpcTransport
import dev.biliglass.data.network.NetworkPolicy
import dev.biliglass.data.account.LoginGateway
import dev.biliglass.data.comments.CommentRepository
import dev.biliglass.data.danmaku.DanmakuRepository
import dev.biliglass.data.feed.FeedRepository
import dev.biliglass.data.feed.FeedSource
import dev.biliglass.data.feed.RemoteFeedSource
import dev.biliglass.data.playback.PlayUrlRepository
import dev.biliglass.data.search.SearchRepository
import dev.biliglass.data.video.VideoDetailRepository
import dev.biliglass.data.library.LocalReplyStore
import dev.biliglass.data.settings.DiagnosticsRepository
import dev.biliglass.data.feed.FeedLocalStore
import dev.biliglass.data.download.DownloadLocalStore
import dev.biliglass.data.download.OfflineDownloadHost
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.discovery.DiscoveryRuntime
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.settings.LegacySettingsMigrator
import dev.biliglass.data.settings.UpdateCheckCenter
import dev.biliglass.data.settings.UpdateChecker
import dev.biliglass.data.settings.toDiscoveryFilter
import dev.biliglass.data.pending.PendingActionStore
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AndroidKeystoreCredentialCipher
import dev.biliglass.data.session.EncryptedFileCredentialPersistence
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.storage.PreferencesStore
import dev.biliglass.data.storage.RecoveryReport
import dev.biliglass.data.storage.StartupRecovery
import dev.biliglass.data.storage.ValidTasksRecovery
import dev.biliglass.data.watch.WatchProgressStore
import dev.biliglass.media.AppImageLoader
import dev.biliglass.platform.android.NotificationChannels
import dev.biliglass.playback.media3.VideoMediaControls
import dev.biliglass.platform.android.MessageNotificationCenter
import dev.biliglass.data.message.MessageNotificationSettings
import dev.biliglass.playback.media3.MediaCacheController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

open class BiliGlassApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startupPrepared = CompletableDeferred<Unit>()
    @Volatile
    private var networkPolicy = NetworkPolicy()
    @Volatile
    private var networkLoggingEnabled = true
    @Volatile
    private var personalizedRecommend = true
    @Volatile
    private var checkedUpdateUrl: String? = null
    @Volatile
    private var latestDeviceSettings = dev.biliglass.data.storage.DeviceSettings()
    @Volatile
    var startupRecoveryReport: RecoveryReport? = null
        private set

    /** Suspends callers until account credentials and legacy settings have been restored. */
    suspend fun awaitStartupPrepared() {
        startupPrepared.await()
    }

    fun configureNetwork(settings: dev.biliglass.data.storage.DeviceSettings) {
        latestDeviceSettings = settings
        val policy = NetworkPolicy.from(settings)
        networkPolicy = policy
        networkLoggingEnabled = settings.loggingEnabled
        personalizedRecommend = settings.privacyPersonalizedRecommend
        DiagnosticsRepository.Shared.configure(settings.loggingEnabled, settings.logLevel)
        AppImageLoader.configureCacheLimitMb(settings.cacheLimitMb)
        MediaCacheController.configureCacheLimitMb(settings.cacheLimitMb)
        httpClientsRef?.updatePolicy(policy)
    }

    open val feedSource: FeedSource by lazy {
        RemoteFeedSource(
            api = apiClient,
            router = sessionRouter,
            personalizedRecommend = { personalizedRecommend },
        )
    }

    val feedRepository: FeedRepository by lazy { FeedRepository(feedSource, cache = feedLocalStore) }

    val accountStore: AccountStore by lazy {
        AccountStore(
            persistence = EncryptedFileCredentialPersistence(
                file = File(filesDir, "session/accounts.enc"),
                cipher = AndroidKeystoreCredentialCipher(),
            ),
        )
    }

    val sessionRouter: SessionRouter by lazy { SessionRouter(accountStore) }

    @Volatile
    private var httpClientsRef: HttpClients? = null

    val httpClients: HttpClients
        get() = httpClientsRef ?: synchronized(this) {
            httpClientsRef ?: createHttpClients().also { httpClientsRef = it }
        }

    private fun createHttpClients(): HttpClients {
        val policy = networkPolicy
        return HttpClients(
            router = sessionRouter,
            diagnostics = object : Diagnostics {
                private val android = AndroidLogDiagnostics()
                override fun logError(tag: String, message: String) {
                    if (!networkLoggingEnabled) return
                    android.logError(tag, message)
                    DiagnosticsRepository.Shared.error(tag, message)
                }
            },
            proxy = policy.proxyOrNull(),
            http2Enabled = policy.http2Enabled,
            certificatePolicy = policy.certificatePolicy,
            retryPolicy = policy.toRetryPolicy(),
        )
    }

    val apiClient: ApiClient by lazy { ApiClient(httpClients) }

    val rpcTransport: RpcTransport by lazy { RpcTransport(httpClients) }

    val loginGateway: LoginGateway by lazy { LoginGateway(apiClient, accountStore) }

    internal val videoMediaControls by lazy { VideoMediaControls(this) }

    val videoDetailRepository: VideoDetailRepository by lazy { VideoDetailRepository(apiClient) }

    val playUrlRepository: PlayUrlRepository by lazy { PlayUrlRepository(apiClient) }

    val commentRepository: CommentRepository by lazy {
        CommentRepository(
            api = apiClient,
            uploadClients = httpClients,
            rpc = rpcTransport,
            accountStore = accountStore,
            replyStore = LocalReplyStore(File(filesDir, "library")),
        )
    }

    val danmakuRepository: DanmakuRepository by lazy { DanmakuRepository(apiClient) }

    val searchRepository: SearchRepository by lazy {
        SearchRepository(apiClient, wbiSigner = WbiSigner(httpClients))
    }

    val database: BiliDatabase by lazy { BiliDatabase.create(this) }

    val preferencesStore: PreferencesStore by lazy { PreferencesStore.create(this) }

    val feedLocalStore: FeedLocalStore by lazy { FeedLocalStore(database) }

    val watchProgressStore: WatchProgressStore by lazy { WatchProgressStore(database) }

    val pendingActionStore: PendingActionStore by lazy { PendingActionStore(database) }

    val downloadLocalStore: DownloadLocalStore by lazy { DownloadLocalStore(database) }

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureDefaults(this)
        MessageNotificationCenter.initialize(this) {
            val settings = latestDeviceSettings
            MessageNotificationSettings(
                globalDnd = settings.messageGlobalDnd,
                notifyReplies = settings.message.notifyReplies,
                notifyMentions = settings.message.notifyMentions,
                notifyLikes = settings.message.notifyLikes,
                notifySystem = settings.message.notifySystem,
                notifyWhispers = settings.message.notifyWhispers,
                imPushEnabled = settings.messageImPushEnabled,
                soundEnabled = settings.message.soundEnabled,
                vibrationEnabled = settings.message.vibrationEnabled,
            )
        }
        appScope.launch {
            try {
                runCatching { accountStore.load() }
                runCatching { migrateLegacySettings() }
                runCatching { configureNetwork(preferencesStore.deviceSettings.first()) }
            } finally {
                startupPrepared.complete(Unit)
            }
            appScope.launch {
                runCatching {
                    preferencesStore.deviceSettings.collect { settings ->
                        runCatching {
                            configureNetwork(settings)
                            DiscoveryRuntime.updateFilter(settings.toDiscoveryFilter())
                            if (settings.autoUpdateCheck &&
                                settings.updateUrl.isNotBlank() &&
                                checkedUpdateUrl != settings.updateUrl
                            ) {
                                checkedUpdateUrl = settings.updateUrl
                                appScope.launch {
                                    val result = runCatching {
                                        UpdateChecker(httpClients).check(BuildConfig.VERSION_NAME, settings.updateUrl)
                                    }.getOrNull()
                                    if (result != null) UpdateCheckCenter.publish(result)
                                }
                            }
                        }
                    }
                }
            }
            runCatching { runStartupRecovery() }
            runCatching { OfflineDownloadHost.get(this@BiliGlassApp).recover() }
        }
    }

    private suspend fun migrateLegacySettings() {
        val legacy = readLegacyPreferences()
        val owner = CachePolicy.accountOwner(sessionRouter.snapshot(AccountRole.Main).accountId)
        LegacySettingsMigrator.migrate(
            store = preferencesStore,
            owner = owner,
            deviceLegacy = legacy,
            legacyDiscoveryFilterFile = File(filesDir, "discovery/filter_settings.json"),
        )
    }

    private suspend fun runStartupRecovery() {
        val report = StartupRecovery(
            loadIdentityAndTheme = { preferencesStore.deviceSettings.first() },
            restoreNavigationAndSnapshot = { settings ->
                val role = if (settings.homeTabId == "hot") AccountRole.Main else AccountRole.Recommend
                val queryKey = homeFeedQueryKey(settings)
                val snapshot = sessionRouter.snapshot(role)
                val scope = snapshot.scope(queryKey)
                feedLocalStore.load(CachePolicy.feedOwner(scope), scope.queryKey)?.takeUnless { cached ->
                    CachePolicy.isExpired(
                        cached.updatedAt,
                        System.currentTimeMillis(),
                        CachePolicy.FeedSnapshotTtlMillis,
                    )
                }
            },
            restoreValidTasks = {
                val owner = CachePolicy.accountOwner(sessionRouter.snapshot(AccountRole.Main).accountId)
                ValidTasksRecovery(pendingActions = pendingActionStore.recover(owner))
            },
            scheduleBackgroundRefresh = {
                appScope.launch {
                    runCatching { feedLocalStore.pruneExpired() }
                }
            },
        ).run()
        startupRecoveryReport = report
    }

    private fun homeFeedQueryKey(settings: dev.biliglass.data.storage.DeviceSettings): String = when {
        settings.homeTabId == "hot" -> "hot"
        settings.homeTabId == "recommend" && settings.recommendSource == "web" -> "recommend"
        settings.homeTabId == "recommend" -> "recommend:${settings.recommendSource}"
        else -> CachePolicy.normalizeQueryKey(settings.homeTabId)
    }

    private fun readLegacyPreferences(): Map<String, Any?> = runCatching {
        getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE)
            .all
            .mapKeys { (key, _) -> key.removePrefix("flutter.") }
    }.getOrDefault(emptyMap())
}
