package dev.mjwatch.playback

import android.app.PictureInPictureParams
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.Futures
import coil.ImageLoader
import dev.mjwatch.core.*
import dev.mjwatch.core.Metadata
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

private fun formatPlaybackSpeed(speed: Float): String = "${speed.toString().removeSuffix(".0")}×"

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_OFFLINE="offlinePlayback"
        const val EXTRA_ANIME_HANDLE = "animeHandle"
        const val EXTRA_OTHER_SOURCES = "otherSources"
        const val EXTRA_SEGMENT_QUEUE_SEASON = "segmentQueueSeason"
        const val EXTRA_FILE_BYTES = "playbackFileBytes"
        const val EXTRA_RUNTIME_MS = "playbackRuntimeMs"

        fun offlineIntent(
            context:Context,
            episode:PlaybackEpisode,
            title:String,
            releaseId:String,
            mobile:Boolean,
            episodes:List<PlaybackEpisode> = emptyList()
        ):Intent = Intent(context,PlaybackActivity::class.java)
            .putExtra(EXTRA_OFFLINE,true)
            .putExtra("uri",episode.uri)
            .putExtra("path",episode.path)
            .putExtra("fileId",episode.fileId)
            .putExtra("contentKey",episode.contentKey)
            .putExtra("title",title)
            .putExtra("releaseId",releaseId)
            .putExtra("mobile",mobile)
            .putExtra("episodes",PlaybackEpisode.encode(episodes))

        private fun isLocalFile(uri:String):Boolean = Uri.parse(uri).let {
            it.scheme==ContentResolver.SCHEME_FILE && it.authority.isNullOrEmpty() && it.path?.startsWith('/')==true
        }

        private var active:java.lang.ref.WeakReference<PlaybackActivity>?=null
        fun hasActivePlayback()=active?.get()?.let {!it.released&&!it.isFinishing}==true
        internal fun hasVisibleTvPlayback(): Boolean = active?.get()?.let { activity ->
            !activity.released && !activity.isFinishing && !activity.offline &&
                !activity.intent.getBooleanExtra("mobile", true) &&
                activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        } == true
        fun remoteVideo():RemoteVideo?=active?.get()?.takeIf {!it.released&&it::player.isInitialized}?.let {a->
            if(a.offline||a.intent.getBooleanExtra("mobile",true))return@let null
            val p=a.player;val audio=a.getSystemService(android.media.AudioManager::class.java)
            val canSwitch = a.episodeIndex in a.episodes.indices && a.episodeLoad?.isActive != true
            val episode = a.currentEpisodeIdentity()
            RemoteVideo(a.playbackSession,a.remoteContentId,a.intent.getStringExtra("title").orEmpty(),when {a.terminalError||p.playerError!=null->"error";p.playbackState==Player.STATE_ENDED->"ended";!a.firstFrame||p.playbackState==Player.STATE_BUFFERING->"loading";p.isPlaying->"playing";else->"paused"},a.playbackPosition(),p.duration.coerceAtLeast(0),p.isCurrentMediaItemSeekable,audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC),if(audio.isVolumeFixed)0 else audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC),a.releaseId,a.intent.getStringExtra("metadataId").orEmpty(),
                previousEpisode=canSwitch && a.episodeIndex>0,
                nextEpisode=canSwitch && a.episodeIndex<a.episodes.lastIndex,
                season=episode?.season, episode=episode?.episode
            ).let {if(it.volumeMax==0)it.copy(volume=0) else it}
        }
        fun remoteCommand(command:org.json.JSONObject) {
            val a=active?.get()?.takeIf {!it.released&&it::player.isInitialized&&!it.offline&&!it.intent.getBooleanExtra("mobile",true)} ?: return
            if(command.optString("session")!=a.playbackSession)return
            when(command.optString("action")) {
                "play"->a.player.play()
                "pause"->a.player.pause()
                "previous"->if(a.episodeIndex>0)a.switchEpisode(a.episodeIndex-1)
                "next"->if(a.episodeIndex>=0)a.switchEpisode(a.episodeIndex+1)
                "seek"->if(a.player.isCurrentMediaItemSeekable)a.player.seekTo(command.optLong("position").coerceIn(0,a.player.duration.coerceAtLeast(0)))
                "volume"->{val audio=a.getSystemService(android.media.AudioManager::class.java);if(!audio.isVolumeFixed)audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC,command.optInt("volume").coerceIn(0,audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)),0)}
                "stop"->stopActivePlayback()
            }
        }
        fun stopActivePlayback() {active?.get()?.let {it.save();it.releasePlayer();it.finish()}}
    }
    private val offline get()=intent.getBooleanExtra(EXTRA_OFFLINE,false)
    private val queue by lazy {
        intent.getStringExtra(PlaybackQueue.EXTRA)?.let {PlaybackQueue.open(cacheDir,it)}
    }
    private var episodes by androidx.compose.runtime.mutableStateOf(emptyList<PlaybackEpisode>())
    private val tvPlayback = TvPlaybackState()
    private var episodeIndex by androidx.compose.runtime.mutableIntStateOf(-1)
    private var startupJob:Job?=null
    private var episodeLoad:Job?=null
    private var segmentLookup:Job?=null
    private var skipSegments by androidx.compose.runtime.mutableStateOf(emptyList<SkipSegment>())
    private val anime get() = !offline && releaseId.startsWith("animetka:")
    private var animeStream: AnimeStream? = null
    private var animeOptionsJob: Job? = null
    private var animeVoiceJob: Job? = null
    private var animeOptions by androidx.compose.runtime.mutableStateOf<AnimeOptions?>(null)
    private var animeSelection by androidx.compose.runtime.mutableStateOf<AnimeSelection?>(null)
    private var animePendingPosition: Long? = null
    private var inPip by androidx.compose.runtime.mutableStateOf(false)
    private var mediaInteraction by androidx.compose.runtime.mutableIntStateOf(0)
    private var panelOpen by androidx.compose.runtime.mutableStateOf(false)
    private var tvBackHandler:(()->Unit)?=null
    private var controlsVisible by androidx.compose.runtime.mutableStateOf(true)
    private lateinit var overlay:androidx.compose.ui.platform.ComposeView
    private var released=false
    private var lastProgressWrite:Job?=null
    private var progressSync:Job?=null
    private var episodeCompleted=false
    private val decoderFallback=DecoderFallback()
    private var playbackSource: DataSource.Factory? = null
    private var externalVideo: Uri? = null
    private var bufferPlan=PlaybackBuffer(4*1048576,4*1048576)
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private var subtitlePresentation: SubtitlePresentation? = null
    private lateinit var frozenFrame: VideoFreezeFrame
    private var session: MediaSession?=null
    private var tvSessionPlayer:TvSessionPlayer?=null
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var partyApi: ManagedApi? = null
    private var party: PartyPlayback? = null
    private var partyJob: Job? = null
    private var creatingParty: Job? = null
    private var leavingParty: Job? = null
    private var partyState by androidx.compose.runtime.mutableStateOf<PartyState?>(null)
    private var partyConnected by androidx.compose.runtime.mutableStateOf(true)
    private val saveMutex=kotlinx.coroutines.sync.Mutex()
    private val handler=Handler(Looper.getMainLooper())
    var firstFrameSeen=false; private set
    private var terminalError=false
    private var firstFrame=false
    private var startupRestarted=false
    private var startupPosition=0L
    private var recoveryJob:Job?=null
    private var stablePlayback:Job?=null
    private var retries=0
    private var panel: android.app.AlertDialog?=null
    private var tvPanelShade: View? = null
    private var panelBack: (() -> Unit)? = null
    private var startedAt=0L
    private lateinit var diagnostics: Diagnostics
    private var decoderRecoveryPending: DecoderFallback.Recovery? = null
    private var playbackConfig:Config?=null
    // One authenticated client per playback. Tokens are still read for each request.
    private val playbackApi by lazy { ManagedApi(checkNotNull(playbackConfig), SecretStore(applicationContext)) }

    private fun progressEngine(current: Config): SyncEngine {
        val api = if (current.connectionKey == playbackApi.config.connectionKey) playbackApi
            else ManagedApi(current, playbackApi.secrets)
        return SyncEngine(api, db.syncDao())
    }
    private var playbackSession=java.util.UUID.randomUUID().toString()
    private var streamView=java.util.UUID.randomUUID().toString()
    private var remoteContentId=""
    private var playbackSequence=0L
    private var contentIdentity=""
    private var releaseId=""; private var path=""; private var fileId=0
    private var rememberedAudio:RememberedAudio?=null
    private var lastKnownTracks = Tracks.EMPTY
    private var status by androidx.compose.runtime.mutableStateOf<PlaybackStatus?>(bufferingStatus(false))
    private var artwork by androidx.compose.runtime.mutableStateOf<PlaybackArtwork?>(null)
    private var artworkDetails: Metadata? = null
    private var artworkJob: Job? = null
    private val networkBytes = AtomicLong()
    private var streamByteBaseline = 0L
    private var streamBytesReceived by androidx.compose.runtime.mutableLongStateOf(0)
    private var streamBytesPerSecond by androidx.compose.runtime.mutableStateOf<Double?>(null)
    private var torrentStats by androidx.compose.runtime.mutableStateOf<TorrentPlaybackStats?>(null)
    private var startupProgress by androidx.compose.runtime.mutableStateOf<StartupLoadingProgress?>(null)
    private var startupEstimate = StartupLoadingEstimate()
    private var startupExpectedBytes = startupByteTarget(0, 0, INITIAL_BUFFER_MS)

    private lateinit var db: WatchDatabase

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        diagnostics = Diagnostics.get(this)
        active?.get()?.takeIf {it!==this}?.let {previous -> previous.save();previous.releasePlayer();previous.finish()}
        active=java.lang.ref.WeakReference(this)
        if(intent.getBooleanExtra("mobile",true)&&resources.configuration.smallestScreenWidthDp<600) requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        playbackSession=intent.getStringExtra("remoteSession") ?: playbackSession
        remoteContentId=intent.getStringExtra("remoteContentId").orEmpty()
        contentIdentity=intent.getStringExtra("contentKey") ?: ""
        releaseId=intent.getStringExtra("releaseId") ?: ""; path=intent.getStringExtra("path") ?: ""; fileId=intent.getIntExtra("fileId",0)
        db=WatchDatabase.get(applicationContext)
        window.decorView.setBackgroundColor(android.graphics.Color.BLACK)
        val root=FrameLayout(this).apply {setBackgroundColor(android.graphics.Color.BLACK)}
        val backdropPreferences=VideoBackdropPreferences(this)
        val backdrop=if(backdropPreferences.enabled) {
            VideoBackdrop(this,backdropPreferences.brightness,backdropPreferences.transitionMs).also {
                root.addView(it,FrameLayout.LayoutParams(-1,-1))
            }
        } else null
        view=PlayerView(this).apply {setBackgroundColor(android.graphics.Color.TRANSPARENT);setShutterBackgroundColor(android.graphics.Color.BLACK);setShowSubtitleButton(true); setShowNextButton(false); setShowPreviousButton(false); setShowFastForwardButton(true); setShowRewindButton(true); controllerShowTimeoutMs=if((getSystemService(ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager).isTouchExplorationEnabled) 0 else 4000 }
        val surface = view.videoSurfaceView as SurfaceView
        val content = surface.parent as FrameLayout
        val shutter = content.findViewById<View>(androidx.media3.ui.R.id.exo_shutter)
        frozenFrame = VideoFreezeFrame(this)
        content.addView(frozenFrame, content.indexOfChild(shutter) + 1, FrameLayout.LayoutParams(-1, -1))
        root.addView(view,FrameLayout.LayoutParams(-1,-1))
        view.useController=false
        overlay=androidx.compose.ui.platform.ComposeView(this).apply {setContent {
            PlayerControls(tvState=tvPlayback,player={if(::player.isInitialized&&!released) player else null},title=intent.getStringExtra("title") ?: path,visible=controlsVisible,mobile=intent.getBooleanExtra("mobile",true),status=status,onRetry={retryPlayback()},keepVisible=(getSystemService(ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager).isTouchExplorationEnabled,onVisibility={controlsVisible=it},onBack={exitPlayback()},onTracks={tracks(C.TRACK_TYPE_TEXT)},onAudio={if (anime) showAnimeVoices() else tracks(C.TRACK_TYPE_AUDIO)},onPip={enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16,9)).build())},episodeCount=if(partyState==null)episodes.size else 0,episodeIndex=if(partyState==null)episodeIndex else -1,episodeLabel=currentEpisodeLabel(),onEpisodes={showEpisodes()},onEpisode={switchEpisode(it)},advanceAfterCredits=::advanceAfterCredits,episodes=if(partyState==null)episodes else emptyList(),partyLabel=partyLabel(),externalPanel=panelOpen||inPip,skipSegments=if(partyState==null)currentSkipSegments() else emptyList(),onTvBackHandler={tvBackHandler=it},onVideo={videoSettings()},mediaInteraction=mediaInteraction,beforeFirstFrame=!firstFrameSeen,artwork=artwork,metrics=if(anime || intent.getStringExtra("torrentHandle")==null) null else PlaybackLoadingMetrics(
                torrentStats,streamBytesPerSecond,intent.getIntExtra("trackerSeeders",-1).takeIf {it>=0},streamBytesReceived),progress=startupProgress)
        }}
        root.addView(overlay,FrameLayout.LayoutParams(-1,-1))
        if (!intent.getBooleanExtra("mobile", true)) {
            // Some TV window managers inset dialogs even with MATCH_PARENT. The
            // shade must cover the video surface independently of the dialog.
            tvPanelShade = View(this).apply {
                visibility = View.INVISIBLE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                root.addView(this, FrameLayout.LayoutParams(-1, -1))
            }
        }
        setContentView(root)
        if(backdrop!=null) scope.launch {
            while(isActive) {
                delay(1000)
                if(!released&&firstFrame&&lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                    backdrop.sample(view.videoSurfaceView)
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(250)
                if (!released && firstFrame && player.isPlaying) frozenFrame.sample(surface)
            }
        }
        androidx.core.view.WindowCompat.getInsetsController(window,root).apply {hide(androidx.core.view.WindowInsetsCompat.Type.systemBars());systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE}
        onBackPressedDispatcher.addCallback(this,object: OnBackPressedCallback(true) { override fun handleOnBackPressed() = handlePlaybackBack() })
        startupJob=scope.launch {
            val config=Settings(applicationContext).config.first();playbackConfig=config
            val downloadId = intent.getStringExtra("offlineDownloadId")?.takeIf { offline }
            episodes=withContext(Dispatchers.IO) {
                if (downloadId != null) {
                    return@withContext OfflineDownloads.get(applicationContext).localEpisodes(config, downloadId)
                        .map { (item, file) ->
                            PlaybackEpisode(Uri.fromFile(file).toString(), item.path, item.fileId, item.contentKey, download = item)
                        }
                }
                val stored=queue
                val loaded=if(stored==null) PlaybackEpisode.decode(intent.getStringExtra("episodes")) else try {
                    stored.read()
                } catch(e:IOException) {
                    android.util.Log.w("MJWatch","Unable to read playback queue",e)
                    emptyList()
                }
                if(offline)loaded.filter {isLocalFile(it.uri)} else loaded
            }
            episodeIndex=episodes.indexOfFirst {
                if (downloadId != null) it.download?.id == downloadId else it.path==path&&it.fileId==fileId
            }
            val uri=intent.getStringExtra("uri") ?: return@launch finish()
            if (anime && config.historyEnabled) {
                animeStream = runCatching {
                    intent.getStringExtra(EXTRA_ANIME_HANDLE)?.let { AnimeStream(endpoint(config.managedUrl), it) }
                }.getOrNull()
                animeSelection = savedInstanceState?.let {
                    AnimeSelection(it.getInt("anime-tid"), it.getInt("anime-quality"))
                }?.takeIf { it.tid > 0 && it.quality > 0 }
            }
            val joinedRoom = intent.getStringExtra(PARTY_EXTRA)?.takeUnless { anime }?.let { raw ->
                if (intent.getStringExtra(PARTY_PROFILE) != config.profileKey || !config.historyEnabled) {
                    status = PlaybackStatus(appText(R.string.player_connection_changed))
                    return@launch
                }
                runCatching { PartyState.read(org.json.JSONObject(raw)) }.getOrElse { finish(); return@launch }
            }
            val streamPause = StreamPause()
            val dataSource:DataSource.Factory
            if(offline) {
                if(!isLocalFile(uri)) {
                    diagnostics.record(Diagnostics.Event.PLAYBACK_PREPARATION) {"local_file_unavailable=true"}
                    showPlaybackFailure()
                    return@launch
                }
                dataSource=DataSource.Factory {FileDataSource()}
            } else {
                if(!validStreamUri(uri,config)) {
                    status=if (anime) animeFailure(retry = false) else
                        PlaybackStatus(appText(R.string.player_connection_changed),appText(R.string.player_select_release_again))
                    return@launch
                }
                if (uri.startsWith("asset:")) {
                    // Demo video is bundled, but its subtitle tracks can be local files.
                    // Disable the HTTP fallback for both.
                    dataSource = DefaultDataSource.Factory(this@PlaybackActivity, PlaceholderDataSource.FACTORY)
                } else {
                    val managedApi = try {
                        withContext(Dispatchers.IO) {
                            val api = playbackApi
                            api to (!anime && (joinedRoom != null || api.authorized("me").optBoolean("watchParty")))
                        }.let { (api, supportsParty) ->
                            if (supportsParty) partyApi = api
                            api
                        }
                    } catch(e:CancellationException) {throw e}
                    catch(e:Exception) {
                        diagnostics.failure(Diagnostics.Event.PLAYBACK_PREPARATION,e)
                        status=if (anime) animeFailure(retry = false) else
                            PlaybackStatus(appText(R.string.player_session_unavailable),appText(R.string.player_check_account_connection))
                        return@launch
                    }
                    launch(Dispatchers.IO) {
                        while(isActive) {delay(60_000);runCatching {managedApi.authorized("me")}}
                    }
                    val http = withContext(Dispatchers.IO) {
                        val client = managedApi.playbackClient().newBuilder()
                            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
                        animeStream?.let { stream ->
                            client.cache(null).followRedirects(false).followSslRedirects(false)
                            client.interceptors().add(0, okhttp3.Interceptor { chain ->
                                val request = chain.request()
                                if (!stream.allows(request.url)) throw IOException("Invalid HLS playback address")
                                chain.proceed(request)
                            })
                        }
                        OkHttpDataSource.Factory(client.build()).setTransferListener(streamTransferListener)
                    }
                    dataSource = if (anime) http else DataSource.Factory {
                        ResumeHttpDataSource(http.createDataSource(), cacheDir, streamPause.paused, scope)
                    }
                }
            }
            playbackSource = dataSource
            if(!offline) { loadArtwork(config); trackLoading(config) }
            val memory=android.app.ActivityManager.MemoryInfo()
            val manager=getSystemService(android.app.ActivityManager::class.java)
            manager.getMemoryInfo(memory)
            val runtime=Runtime.getRuntime()
            bufferPlan=playbackBuffer(runtime.maxMemory(),runtime.totalMemory()-runtime.freeMemory(),memory.availMem,manager.isLowRamDevice)
            val requested=getSharedPreferences("playback-preferences",MODE_PRIVATE).getInt("buffer-mib",0)
            val bufferTargetBytes=if(requested<=0)bufferPlan.recommendedBytes else (requested.toLong()*1048576).coerceIn(4L*1048576,bufferPlan.maximumBytes.toLong()).toInt()
            val loadControl=playbackLoadControl(bufferTargetBytes)
            player=ExoPlayer.Builder(this@PlaybackActivity,decoderFallback.renderers(this@PlaybackActivity)).setLoadControl(loadControl).setMediaSourceFactory(DefaultMediaSourceFactory(dataSource).setLoadErrorHandlingPolicy(StreamLoadErrorPolicy(anime)))
                .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build()
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),true)
            player.setHandleAudioBecomingNoisy(true)
            val preferences=getSharedPreferences("playback-preferences",MODE_PRIVATE)
            rememberedAudio=audioPreferenceKey(config)?.let {RememberedAudio.decode(preferences.getString(it,null))}
            player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(if (anime) null else rememberedAudio?.language ?: preferences.getString("audio-language",null))
                .setPreferredTextLanguage(preferences.getString("subtitle-language",null))
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,preferences.getBoolean("subtitles-off",false)).build()
            if (!anime) player.trackSelectionParameters=player.trackSelectionParameters.buildUpon().setMaxVideoSize(Int.MAX_VALUE,preferences.getInt("max-video-height",Int.MAX_VALUE)).build()
            player.setPlaybackSpeed(savedInstanceState?.getFloat("speed",preferences.getFloat("speed",1f)) ?: preferences.getFloat("speed",1f))
            view.resizeMode=savedInstanceState?.getInt("resize-mode") ?: preferences.getInt("resize-mode",androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT)
            view.player=player
            if (preferences.contains("subtitle-style") || preferences.contains("subtitle-size") ||
                preferences.contains("subtitle-position")) {
                applySubtitleAppearance(preferences)
            }
            if(!intent.getBooleanExtra("mobile",true)) tvSessionPlayer=TvSessionPlayer(player)
            session=MediaSession.Builder(this@PlaybackActivity,tvSessionPlayer ?: player).setCallback(object:MediaSession.Callback {
                override fun onMediaButtonEvent(session:MediaSession,controllerInfo:MediaSession.ControllerInfo,intent:android.content.Intent):Boolean {
                    @Suppress("DEPRECATION") val event=intent.getParcelableExtra<KeyEvent>(android.content.Intent.EXTRA_KEY_EVENT) ?: return false
                    return handleMediaKey(event)
                }
            }).build()
            player.addListener(streamPause)
            player.addListener(object: Player.Listener {
                override fun onTimelineChanged(timeline:Timeline,reason:Int) {
                    if (firstFrame || player.duration <= 0 || startupPosition < player.duration) return
                    val item=player.currentMediaItem
                    handler.post {
                        if (!released && player.currentMediaItem === item && player.duration > 0 &&
                            startupPosition >= player.duration) restartStartup()
                    }
                }

                override fun onTracksChanged(tracks:Tracks) {
                    if (!tracks.isEmpty) lastKnownTracks = tracks
                    if (!anime) restoreAudio(tracks)
                }

                override fun onEvents(player:Player,events:Player.Events) {
                    view.keepScreenOn=player.isPlaying||(player.playWhenReady&&player.playbackState==Player.STATE_BUFFERING)
                }
                override fun onRenderedFirstFrame() {
                    animePendingPosition = null
                    decoderRecoveryPending?.let { recovery ->
                        diagnostics.record(Diagnostics.Event.DECODER_RECOVERED) {"recovery=$recovery"}
                        decoderRecoveryPending = null
                    }
                    firstFrame=true; firstFrameSeen=true; artworkJob?.cancel(); view.setKeepContentOnPlayerReset(true); status=null
                    frozenFrame.showLiveVideo()
                    surface.postOnAnimation { if (!released && firstFrame) frozenFrame.sample(surface) }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if(state==Player.STATE_BUFFERING) {
                        if (firstFrame) frozenFrame.hold()
                        status=bufferingStatus(firstFrame); startedAt=System.currentTimeMillis()
                    }
                    if(state==Player.STATE_READY&&firstFrame) {
                        frozenFrame.onReady()
                        status=null
                    }
                    if(state==Player.STATE_ENDED) {
                        if (!firstFrame) {
                            val sessionId=playbackSession
                            handler.post {
                                if(!released&&sessionId==playbackSession&&!firstFrame&&!terminalError&&
                                    player.playbackState==Player.STATE_ENDED) recoverStartupEnd()
                            }
                            return
                        }
                        save(true)
                        if (player.playWhenReady && !tvPlayback.nextDismissed && episodeIndex in 0 until episodes.lastIndex &&
                            preferences.getBoolean("auto-next", true)
                        ) {
                            // Leave the listener callback before replacing the current media item.
                            val sessionId = playbackSession
                            handler.post {
                                if (!released && !isFinishing && sessionId == playbackSession &&
                                    player.playbackState == Player.STATE_ENDED && player.playWhenReady
                                ) advanceAfterCredits(automatic = true)
                            }
                        }
                        status=PlaybackStatus(appText(R.string.player_playback_finished))
                    }
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    stablePlayback?.cancel()
                    if(!isPlaying)save() else stablePlayback=scope.launch {delay(20_000);retries=0}
                }
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,newPosition: Player.PositionInfo,reason:Int) {
                    save()
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (firstFrame) frozenFrame.hold(waitForFirstFrame = true)
                    save()
                    if (anime) animePendingPosition = playbackPosition()
                    val streamStopped = !offline && (streamLimitScope(error)!=null || streamWasStopped(error))
                    val recovered = !streamStopped && !released && decoderFallback.recover(this@PlaybackActivity,player,error)
                    val previousRecovery = decoderRecoveryPending
                    val nextRecovery = decoderFallback.lastRecovery.takeIf { recovered }
                    decoderRecoveryPending = nextRecovery
                    diagnostics.record(Diagnostics.Event.PLAYER_ERROR) {
                        val format = (error as? ExoPlaybackException)?.rendererFormat
                        val http = generateSequence<Throwable>(error) { it.cause }
                            .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                            .firstOrNull()?.responseCode
                        val codecError = generateSequence<Throwable>(error) { it.cause }
                            .filterIsInstance<android.media.MediaCodec.CodecException>().firstOrNull()
                        "code=${error.errorCode} cause=${error.cause?.javaClass?.simpleName} http=$http " +
                            "mime=${format?.sampleMimeType} codec=${format?.codecs} size=${format?.width}x${format?.height} " +
                            "fps=${format?.frameRate} decoder=${error.failedMediaCodec()?.name} codec_error=${codecError?.errorCode} " +
                            "offline=$offline posMs=${player.currentPosition} previous_recovery=$previousRecovery retry=$nextRecovery"
                    }
                    if(streamStopped){showPlaybackFailure(error);return}
                    if(recovered) {
                        terminalError=false;startedAt=System.currentTimeMillis()
                        status=PlaybackStatus(appText(R.string.player_decoder_recovery),appText(R.string.player_try_compatible_decoder),loading=true,compact=firstFrame)
                        return
                    }
                    val response = generateSequence<Throwable>(error) { it.cause }
                        .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                    val http = response?.responseCode
                    val missingAnimePlaylist = anime && http == 404 &&
                        response?.dataSpec?.uri?.getQueryParameter("part") == null
                    if(!offline&&!missingAnimePlaylist&&recoverablePlaybackError(error.errorCode,http,config.historyEnabled)&&retries<3) recoverPlayback(automatic=true)
                    else showPlaybackFailure(error)
                }
            })
            val progress=if(config.historyEnabled) db.syncDao().resumeProgress(config.scope,releaseId,contentIdentity.ifBlank {"$releaseId|$path"}) else null
            startupExpectedBytes = startupByteTarget(
                intent.getLongExtra(EXTRA_FILE_BYTES, 0),
                progress?.durationMs ?: intent.getLongExtra(EXTRA_RUNTIME_MS, 0),
                INITIAL_BUFFER_MS,
            )
            val roomAtStart = joinedRoom?.let { initial ->
                val api = partyApi ?: return@let initial
                try {
                    withTimeoutOrNull(3_000) {
                        withContext(Dispatchers.IO) {
                            PartyState.read(api.authorized("watch-party/${initial.code}?buffering=1"))
                        }
                    } ?: initial
                } catch (e: CancellationException) { throw e }
                catch (e: HttpFailure) {
                    if (e.status in listOf(401, 403, 404)) {
                        showPartyEnded(guest = true)
                        return@launch
                    }
                    initial
                } catch (_: Exception) { initial }
            }
            val resumeAt = roomAtStart?.preparationPosition() ?: savedInstanceState?.getLong("position")
                ?: if (intent.hasExtra("remotePosition")) intent.getLongExtra("remotePosition", 0)
                else progress?.takeUnless { it.completed }?.positionMs ?: 0
            if (anime) restoreAnimeVoice(config, animeSelection)
            if (released) return@launch
            setMedia(uri, checkedResumePosition(uri, resumeAt))
            startedAt=System.currentTimeMillis(); player.prepare()
            player.playWhenReady = roomAtStart?.playing ?: savedInstanceState?.getBoolean("playing",true) ?: true
            if (anime && animeOptions == null) refreshAnimeOptions()
            if (roomAtStart != null) {
                player.setPlaybackSpeed(roomAtStart.speed)
                val api = partyApi
                if (api == null) {
                    showPartyEnded(guest = true)
                    return@launch
                }
                startParty(api, roomAtStart)
            } else {
                val savedCode = savedInstanceState?.getString("party-code")
                val api = partyApi
                if (savedCode != null && api != null) {
                    try {
                        val state = withContext(Dispatchers.IO) { PartyState.read(api.authorized("watch-party/$savedCode")) }
                        startParty(api, state)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { showPartyEnded(guest = false) }
                }
            }
            view.requestFocus()
            fetchSkipSegments(config)
            while(isActive) { delay(15000); save()
                if(!terminalError&&(player.playbackState==Player.STATE_BUFFERING || !firstFrame)) {
                    val elapsed=System.currentTimeMillis()-startedAt
                    if(elapsed>180_000) {
                        diagnostics.record(Diagnostics.Event.PLAYBACK_TIMEOUT) {
                            "ms=$elapsed offline=$offline first_frame=$firstFrame recovery=$decoderRecoveryPending"
                        }
                        decoderRecoveryPending=null
                        if (anime) animePendingPosition = playbackPosition()
                        terminalError=true;recoveryJob?.cancel();if(firstFrame)frozenFrame.hold(waitForFirstFrame=true);player.stop();status=when {
                            anime -> animeFailure()
                            offline -> localFailureStatus(retry=true)
                            else -> PlaybackStatus(appText(R.string.player_video_load_failed),appText(R.string.player_retry_or_use_different_release),retry=true)
                        }
                    }
                    else if(!offline&&elapsed>=30_000) status=bufferingStatus(firstFrame,elapsed)
                }
            }
        }
    }
    private fun validStreamUri(uri: String, config: Config, episode: Int = fileId): Boolean {
        if (anime) return animeStream?.allowsRoot(uri, episode) == true
        if (uri.startsWith("asset:///")) return true
        if (!config.historyEnabled) return false
        return runCatching {
            val base = endpoint(config.managedUrl)
            val stream = uri.toHttpUrl()
            val prefix = base.child("api/v1/playback/").encodedPath
            stream.isHttps && stream.origin() == base.origin() && stream.username.isEmpty() &&
                stream.password.isEmpty() && stream.encodedPath.startsWith(prefix) &&
                stream.encodedPath.removePrefix(prefix).matches(Regex("[A-Za-z0-9_-]{43}/stream")) &&
                (stream.queryParameter("file")?.toIntOrNull() ?: 0) > 0
        }.getOrDefault(false)
    }

    private fun mediaItem(uri:String)=MediaItem.Builder().setUri(
        if (anime) checkNotNull(animeStream).bind(fileId, streamView, animeSelection).toString()
        else if(!offline&&playbackConfig?.historyEnabled==true&&!uri.startsWith("asset:"))
            uri.toHttpUrl().newBuilder().setQueryParameter("view",streamView)
                .setQueryParameter("title",intent.getStringExtra("title")?.take(160)).build().toString()
        else uri
    )
        .apply {
            if (anime) setMimeType(MimeTypes.APPLICATION_M3U8)
            else if(path.substringAfterLast('.').equals("mkv",ignoreCase=true))setMimeType(MimeTypes.VIDEO_MATROSKA)
        }.setMediaId(contentIdentity.ifBlank {"$releaseId|$path"})
        .setMediaMetadata(MediaMetadata.Builder().setTitle(intent.getStringExtra("title") ?: path).setSubtitle(path.substringAfterLast('/')).build()).build()
    /** ExoPlayer owns one stream at a time. The session also exposes the activity's episode queue. */
    private inner class TvSessionPlayer(player:Player):ForwardingSimpleBasePlayer(player) {
        override fun getState():State {
            val state=super.getState()
            val commands=state.availableCommands.buildUpon()
            if(partyState==null && episodeIndex>=0 && episodeIndex<episodes.lastIndex) {
                commands.add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            }
            return state.buildUpon().setAvailableCommands(commands.build()).build()
        }
        override fun handleSeek(mediaItemIndex:Int,positionMs:Long,seekCommand:Int):com.google.common.util.concurrent.ListenableFuture<*> {
            if(seekCommand==Player.COMMAND_SEEK_TO_NEXT || seekCommand==Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) {
                switchEpisode(episodeIndex+1)
                return Futures.immediateVoidFuture()
            }
            return super.handleSeek(mediaItemIndex,positionMs,seekCommand)
        }
        fun episodeChanged()=invalidateState()
    }
    private val streamTransferListener = object : TransferListener {
        override fun onTransferInitializing(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean) = Unit
        override fun onTransferStart(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean) = Unit
        override fun onTransferEnd(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean) = Unit
        override fun onBytesTransferred(source:DataSource,dataSpec:DataSpec,isNetwork:Boolean,bytesTransferred:Int) {
            if(isNetwork) networkBytes.addAndGet(bytesTransferred.toLong())
        }
    }

    private fun trackLoading(config: Config) {
        scope.launch {
            snapshotFlow { status?.loading == true && !firstFrameSeen }.collectLatest { loading ->
                if (!loading) return@collectLatest
                while (isActive) {
                    if (!released && ::player.isInitialized) {
                        val speed = player.playbackParameters.speed
                        val bufferedFraction = if (player.playbackState == Player.STATE_BUFFERING) {
                            player.totalBufferedDuration / (INITIAL_BUFFER_MS * speed)
                        } else 0f
                        startupProgress = startupEstimate.sample(
                            android.os.SystemClock.elapsedRealtime(),
                            streamBytesReceived,
                            torrentStats?.cachedBytes,
                            (startupExpectedBytes * speed.toDouble()).toLong().coerceAtLeast(1),
                            bufferedFraction,
                        )
                    }
                    delay(200)
                }
            }
        }
        if (anime || intent.getStringExtra("torrentHandle").isNullOrBlank()) return
        scope.launch {
            snapshotFlow { status?.loading == true }.collectLatest { loading ->
                if (!loading) return@collectLatest
                var previousBytes = networkBytes.get()
                streamByteBaseline = previousBytes
                var previousTime = android.os.SystemClock.elapsedRealtime()
                try {
                    while (isActive) {
                        delay(500)
                        val now = android.os.SystemClock.elapsedRealtime()
                        val bytes = networkBytes.get()
                        streamBytesReceived = bytes - streamByteBaseline
                        val count = bytes - previousBytes
                        if (count > 0 || streamBytesPerSecond != null) {
                            streamBytesPerSecond = count * 1000.0 / (now - previousTime).coerceAtLeast(1)
                        }
                        previousBytes = bytes
                        previousTime = now
                    }
                } finally {
                    streamBytesPerSecond = null
                    streamBytesReceived = 0
                }
            }
        }
        if (!config.historyEnabled) return
        scope.launch {
            val source = TorrentPlaybackStatsSource(playbackApi)
            snapshotFlow { status?.loading == true }.collectLatest { loading ->
                if (!loading) return@collectLatest
                try {
                    while (isActive) {
                        val handle = intent.getStringExtra("torrentHandle") ?: break
                        val index = fileId
                        val stats = try {
                            withTimeoutOrNull(4_000) { withContext(Dispatchers.IO) { source.read(handle, index) } }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        if (handle == intent.getStringExtra("torrentHandle") && index == fileId) torrentStats = stats
                        delay(1_250)
                    }
                } finally {
                    torrentStats = null
                }
            }
        }
    }

    private fun loadArtwork(config: Config) {
        if (!config.historyEnabled) return
        val metadataId = (intent.getStringExtra("artMetadataId") ?: intent.getStringExtra("metadataId"))
            ?.takeIf { it.matches(Regex("tmdb:(movie|tv):[0-9]+")) }
        val backdrop = intent.getStringExtra("artBackdrop")
        val poster = intent.getStringExtra("artPoster")
        val logo = intent.getStringExtra("artLogo")
        if (metadataId == null && backdrop == null && poster == null && logo == null && episodes.none { it.still != null }) return
        artworkJob?.cancel()
        val season = currentEpisodeIdentity()?.season
        artworkJob = scope.launch {
            try {
                val loader = artwork?.loader ?: run {
                    val client = withContext(Dispatchers.IO) { managedImageClient(config, playbackApi.secrets) }
                    ImageLoader.Builder(applicationContext).okHttpClient(client).memoryCache(null)
                        .diskCache(ArtworkCache.get(applicationContext)).build()
                }
                fun show(details: Metadata?) {
                    artwork = PlaybackArtwork(loader, details?.backdrop ?: backdrop, details?.poster ?: poster,
                        details?.logo ?: logo, details?.seasonPoster(path, season) ?: intent.getStringExtra("artSeasonPoster"))
                }
                show(artworkDetails)
                if (artworkDetails == null && metadataId != null && (backdrop.isNullOrBlank() || logo == null || metadataId.startsWith("tmdb:tv:"))) {
                    artworkDetails = withContext(Dispatchers.IO) {
                        val adapter = ManagedMetadata(playbackApi)
                        MetadataRepository(adapter, db.dao(), config.scope)
                            .details(metadataId, withArtwork = true)
                    }
                    show(artworkDetails)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The title is available while optional artwork is unavailable.
            }
        }
    }

    private fun advanceAfterCredits(automatic: Boolean): Boolean {
        if (episodeIndex < 0) return false
        if (automatic && !getSharedPreferences("playback-preferences", MODE_PRIVATE).getBoolean("auto-next", true)) return false
        return switchEpisode(episodeIndex + 1, completed = true)
    }

    private fun switchEpisode(index:Int, completed:Boolean = false): Boolean {
        val episode=episodes.getOrNull(index) ?: return false
        val config=playbackConfig ?: return false
        if(partyState!=null||creatingParty?.isActive==true||!::player.isInitialized||released||index==episodeIndex||episodeLoad?.isActive==true)return false
        if(!offline&&!validStreamUri(episode.uri,config,episode.fileId))return false
        panel?.dismiss()
        save(completed)
        val previousWrite=lastProgressWrite
        episodeLoad?.cancel();recoveryJob?.cancel();stablePlayback?.cancel();handler.removeCallbacksAndMessages(null)
        segmentLookup?.cancel();skipSegments=emptyList()
        val previousAnimeSelection = animeSelection
        animeOptionsJob?.cancel()
        animeVoiceJob?.cancel()
        animeOptions = null
        animeSelection = null
        animePendingPosition = null
        firstFrame=false;firstFrameSeen=false;startupRestarted=false;episodeCompleted=false;terminalError=false;retries=0
        decoderRecoveryPending=null
        resetLoadingProgress()
        startupExpectedBytes = startupByteTarget(0, 0, INITIAL_BUFFER_MS)
        frozenFrame.clear()
        view.setKeepContentOnPlayerReset(false)
        player.stop();decoderFallback.reset()
        lastKnownTracks = Tracks.EMPTY
        if (C.TRACK_TYPE_AUDIO in player.trackSelectionParameters.disabledTrackTypes) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build()
        }
        revokeExternalVideo()
        episodeIndex=index;path=episode.path;fileId=episode.fileId;contentIdentity=episode.contentKey
        tvSessionPlayer?.episodeChanged()
        remoteContentId=remoteContentId.substringBeforeLast(':',"")+":"+fileId
        playbackSession=java.util.UUID.randomUUID().toString()
        intent.putExtra("uri",episode.uri).putExtra("path",path).putExtra("fileId",fileId).putExtra("contentKey",contentIdentity)
        intent.removeExtra("segmentSeason")
        intent.removeExtra("segmentEpisode")
        episode.download?.let { item ->
            releaseId = item.releaseId
            intent.putExtra("releaseId", releaseId).putExtra("offlineDownloadId", item.id)
                .putExtra("segmentSeason", item.season ?: -1).putExtra("segmentEpisode", item.episode ?: -1)
        }
        intent.removeExtra("artSeasonPoster")
        if (!offline) loadArtwork(config)
        intent.removeExtra(EXTRA_FILE_BYTES)
        controlsVisible=true;status=PlaybackStatus(appText(R.string.player_preparing_video),appText(R.string.player_episode_loading),loading=true)
        episodeLoad=scope.launch {
            previousWrite?.join()
            val progress=if(config.historyEnabled)withContext(Dispatchers.IO) {db.syncDao().resumeProgress(config.scope,releaseId,contentIdentity.ifBlank {"$releaseId|$path"})} else null
            val resumeAt = progress?.takeUnless { it.completed }?.positionMs ?: 0
            if (anime) restoreAnimeVoice(config, previousAnimeSelection)
            if (released) return@launch
            setMedia(episode.uri, checkedResumePosition(episode.uri, resumeAt))
            startedAt=System.currentTimeMillis();player.prepare();player.play()
            if (anime && animeOptions == null) refreshAnimeOptions()
            fetchSkipSegments(config)
        }
        return true
    }

    private fun fetchSkipSegments(config:Config) {
        if (offline) {
            val id = intent.getStringExtra("offlineDownloadId") ?: return
            segmentLookup = scope.launch {
                try {
                    skipSegments = OfflineDownloads.get(applicationContext).localSegments(config, id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Local video is playable without markers.
                }
            }
            return
        }
        val metadataId=intent.getStringExtra("metadataId")?.takeIf {it.startsWith("tmdb:tv:")} ?: return
        if(config.demo)return
        val currentPath=path
        val season=intent.getIntExtra("segmentSeason",-1).takeIf {it>0}
            ?: intent.getIntExtra(EXTRA_SEGMENT_QUEUE_SEASON,-1).takeIf {it>0}
        val episode=intent.getIntExtra("segmentEpisode",-1).takeIf {it>0}
        segmentLookup=scope.launch {
            while(player.duration<=0||!player.isCurrentMediaItemSeekable) {
                if(terminalError||player.playbackState==Player.STATE_ENDED||
                    (player.duration>0&&player.playbackState==Player.STATE_READY))return@launch
                delay(250)
            }
            val duration=player.duration
            try {
                skipSegments=withContext(Dispatchers.IO) {
                    loadSkipSegments(config,playbackApi.secrets,metadataId,currentPath,duration,season,episode) { primary ->
                        withContext(Dispatchers.Main.immediate) { skipSegments = primary }
                    }
                }
            } catch(e:CancellationException) {
                throw e
            } catch(_:Exception) {
                // A failed lookup must leave ordinary playback available.
            }
        }
    }

    // A decoder initialized past EOF can stall even after a seek to zero. Check
    // local media before preparing it. Network streams use the timeline callback
    // so resuming never opens a second stream or bypasses the configured client.
    private suspend fun checkedResumePosition(uri: String, position: Long): Long {
        if (position <= 0) return 0L
        val source = Uri.parse(uri)
        if (!offline && source.scheme != "asset") return position
        val duration = withContext(Dispatchers.IO) {
            runCatching {
                val reader = MediaMetadataRetriever()
                try {
                    val file = requireNotNull(source.path)
                    if (source.scheme == "asset") {
                        assets.openFd(file.trimStart('/')).use { asset ->
                            reader.setDataSource(asset.fileDescriptor, asset.startOffset, asset.length)
                        }
                    } else {
                        reader.setDataSource(file)
                    }
                    reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } finally {
                    reader.release()
                }
            }.getOrNull()
        }
        return if (duration != null && duration in 1..position) 0L else position
    }

    private fun setMedia(uri:String,position:Long) {
        startupPosition=position.coerceAtLeast(0)
        if (anime) {
            if (firstFrame) frozenFrame.hold(waitForFirstFrame = true)
            firstFrame = false
            animePendingPosition = startupPosition
        }
        player.setMediaItem(mediaItem(uri),startupPosition)
    }

    private fun playbackPosition(): Long = animePendingPosition ?: player.currentPosition.coerceAtLeast(0)

    private fun restartStartup() {
        startupRestarted=true
        startedAt=System.currentTimeMillis()
        status=bufferingStatus(false)
        // The source has already reported its duration. Replacing it here can leave
        // an initializing decoder waiting for the old stream to finish draining.
        if (player.isCurrentMediaItemSeekable && player.playbackState != Player.STATE_IDLE) {
            startupPosition = 0L
            if (anime) animePendingPosition = 0L
            player.seekTo(0L)
        } else {
            setMedia(intent.getStringExtra("uri")!!, 0L)
            player.prepare()
        }
    }

    private fun recoverStartupEnd() {
        diagnostics.record(Diagnostics.Event.PLAYBACK_PREPARATION) {
            "ended_before_first_frame=true offline=$offline posMs=${player.currentPosition} retry=$retries"
        }
        if (!startupRestarted && startupPosition > 0) {
            restartStartup()
        } else if (!offline && retries < 3) {
            recoverPlayback(automatic=true, restartFromBeginning=true)
        } else {
            terminalError=true
            status=when {
                anime -> animeFailure()
                offline -> localFailureStatus()
                else -> PlaybackStatus(appText(R.string.player_video_start_failed),
                    appText(R.string.player_ended_before_first_frame), retry=true)
            }
        }
    }

    private fun retryPlayback() {
        if(!::player.isInitialized||released)return
        if(!offline) {
            recoverPlayback(automatic=false, restartFromBeginning=!firstFrame&&player.playbackState==Player.STATE_ENDED)
        } else {
            terminalError=false
            startedAt=System.currentTimeMillis()
            player.prepare()
        }
    }

    private fun localFailureStatus(error:PlaybackException?=null,retry:Boolean=false):PlaybackStatus {
        val diagnostic=error?.let {appText(R.string.player_error_code, it.errorCode)}.orEmpty()
        return PlaybackStatus(appText(R.string.player_download_open_failed),appText(R.string.player_check_download_file),
            retry=retry,diagnostic=diagnostic)
    }
    private fun showPlaybackFailure(error:PlaybackException?=null,limitScope:String?=null) {
        terminalError=true
        if(offline&&error?.errorCode !in 4000..5999) {
            status=localFailureStatus(error,retry=error!=null)
            return
        }
        if(streamWasStopped(error)) {
            status=PlaybackStatus(appText(R.string.player_playback_stopped),appText(R.string.player_playback_stopped_by_owner),retry=true)
                .withAnimeSourceAction()
            return
        }
        (limitScope ?: streamLimitScope(error))?.let {status=streamLimitStatus(it).withAnimeSourceAction();return}
        if (anime) {
            status=animeFailure()
            return
        }
        val format=(error as? ExoPlaybackException)?.rendererFormat
        val details=format?.let {f->listOfNotNull(f.codecs,if(f.width>0&&f.height>0) "${f.width}×${f.height}" else null,if(f.channelCount>0) appText(R.string.player_channel_count, f.channelCount) else null,error?.failedMediaCodec()?.name?.let {appText(R.string.player_decoder_name, it)}).joinToString(" · ")}.orEmpty()
        val failure = playbackFailureStatus(error?.errorCode,format?.sampleMimeType,details,offline)
        val external = if (error?.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED &&
            format?.sampleMimeType == MimeTypes.VIDEO_H265 && format.drmInitData == null) externalVideoAction() else null
        status = if (external == null) failure else failure.copy(
            message = appText(R.string.player_external_video_guidance),
            openExternalVideo = external,
        )
    }

    private fun animeFailure(retry: Boolean = true): PlaybackStatus {
        val position = if (::player.isInitialized) playbackPosition() else intent.getLongExtra("remotePosition", 0)
        val message = if (position > 0) appText(R.string.player_source_position, playerTime(position))
            else appText(R.string.player_retry_or_use_different_source)
        return PlaybackStatus(appText(R.string.player_source_unavailable), message, retry = retry,
            openOtherSources = ::exitToOtherSources, sourceEpisode = currentEpisodeLabel())
    }

    private fun PlaybackStatus.withAnimeSourceAction(): PlaybackStatus =
        if (anime) copy(openOtherSources = ::exitToOtherSources) else this

    private fun exitToOtherSources() {
        val position = if (::player.isInitialized) playbackPosition() else intent.getLongExtra("remotePosition", 0)
        if (intent.hasExtra("remoteSession")) {
            RemoteReceiver.chooseSource(RemoteReceiver.SourceRequest(releaseId, intent.getStringExtra("title").orEmpty(), fileId, position))
        }
        setResult(RESULT_OK, Intent().putExtra(EXTRA_OTHER_SOURCES, true)
            .putExtra("fileId", fileId).putExtra("position", position))
        exitPlayback()
    }

    private fun externalVideoAction(): (() -> Unit)? {
        val factory = playbackSource ?: return null
        val uri = player.currentMediaItem?.localConfiguration?.uri ?: return null
        val name = path.substringAfterLast('/').substringAfterLast('\\').ifBlank { return null }
        val size = if (offline) uri.path?.let { java.io.File(it).length() } else
            contentIdentity.substringAfterLast('|').toLongOrNull()?.takeIf { it > 0 }
                ?: intent.getLongExtra(EXTRA_FILE_BYTES, 0)
        if (size == null || size <= 0) return null
        return {
            revokeExternalVideo()
            val link = ExternalVideoProvider.offer(this, uri, name, size, factory)
            externalVideo = link
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(link, contentResolver.getType(link) ?: "video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(Intent.createChooser(viewIntent, appText(R.string.player_open_external_video)))
            } catch (_: android.content.ActivityNotFoundException) {
                revokeExternalVideo()
                Toast.makeText(this, appText(R.string.player_no_external_video_player), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun revokeExternalVideo() {
        externalVideo?.let { ExternalVideoProvider.revoke(this, it) }
        externalVideo = null
    }
    private fun recoverPartyBuffer() {
        val room = party ?: return
        if (released || terminalError || recoveryJob?.isActive == true) return
        diagnostics.record(Diagnostics.Event.PLAYBACK_TIMEOUT) { "party_buffer_stall=true retry=$retries" }
        room.applyLocally { player.stop() }
        decoderRecoveryPending = null
        if (retries >= 2) {
            showPlaybackFailure()
        } else {
            streamView = java.util.UUID.randomUUID().toString()
            recoverPlayback(automatic = true)
        }
    }

    private fun recoverPlayback(automatic:Boolean,restartFromBeginning:Boolean=false) {
        if(!::player.isInitialized||released||recoveryJob?.isActive==true)return
        val config=playbackConfig ?: return
        if(!automatic) {
            retries=0
            streamView=java.util.UUID.randomUUID().toString()
            if (anime) refreshAnimeOptions()
        }
        val position=if(restartFromBeginning) 0L else playbackPosition()
        terminalError=false;startedAt=System.currentTimeMillis()
        resetLoadingProgress()
        recoveryJob=scope.launch {
            while(isActive&&!released) {
                status=PlaybackStatus(appText(R.string.player_reconnecting),if(automatic)appText(R.string.player_reconnection_attempt, retries + 1) else appText(R.string.player_connecting_to_stream),loading=true,compact=firstFrame)
                if(automatic||retries>0)delay(listOf(1000L,3000L,8000L)[retries.coerceAtMost(2)])
                retries++
                try {
                    val previousEpisodes=episodes
                    val currentPath=path
                    val raw=intent.getStringExtra("recoveryRelease")
                    val previousHandle=intent.getStringExtra("torrentHandle")
                    val source=withContext(Dispatchers.IO) {
                        val secrets = playbackApi.secrets
                        if(Settings(applicationContext).config.first().profileKey!=config.profileKey)error(appText(R.string.player_connection_changed))
                        val managedApi = playbackApi.also {if (!anime) it.authorized("me")}
                        if(anime || raw==null)null else {
                            val json=org.json.JSONObject(raw)
                            val hash=json.getString("hash")
                            val release=Release(json.getString("id"),json.getString("title"),json.getString("source"),hash=hash,
                                magnet=json.optString("magnet").takeIf {it.isNotBlank()},download=json.optString("download").takeIf {it.isNotBlank()})
                            val gateway=playbackRepositories(config,secrets,managedApi=managedApi).second
                            val handle=recoverTorrent(gateway,release,previousHandle ?: hash,hash,currentPath)
                            val files=handle.files.groupBy {it.path}
                            val current=files.getValue(currentPath).single()
                            val restored=previousEpisodes.map {episode->
                                files[episode.path]?.singleOrNull()?.let {file->
                                    episode.copy(uri=gateway.stream(handle,file).uri,fileId=file.serverFileId)
                                } ?: episode
                            }
                            val uri=gateway.stream(handle,current).uri
                            val stored=queue
                            stored?.write(restored)
                            RecoveredSource(handle.hash,current.serverFileId,uri,restored,
                                if(stored==null)PlaybackEpisode.encode(restored) else null)
                        }
                    }
                    if(released)return@launch
                    if(source!=null) {
                        fileId=source.fileId
                        intent.putExtra("torrentHandle",source.handle).putExtra("fileId",fileId).putExtra("uri",source.uri)
                        episodes=source.episodes
                        source.legacyQueue?.let {intent.putExtra("episodes",it)}
                    }
                    startedAt=System.currentTimeMillis()
                    val room = party
                    if (room == null) {
                        setMedia(intent.getStringExtra("uri")!!,position)
                        player.prepare()
                    } else room.applyLocally {
                        setMedia(intent.getStringExtra("uri")!!, room.targetPosition())
                        player.prepare()
                        player.playWhenReady = room.shouldPlay()
                    }
                    return@launch
                } catch(e:TimeoutCancellationException) {
                    diagnostics.failure(Diagnostics.Event.PLAYBACK_PREPARATION,e)
                    if(!automatic||retries>=3) {showPlaybackFailure();return@launch}
                } catch(e:CancellationException) {throw e} catch(e:Exception) {
                    diagnostics.failure(Diagnostics.Event.PLAYBACK_PREPARATION,e)
                    streamLimitScope(e)?.let {showPlaybackFailure(limitScope=it);return@launch}
                    if(!automatic||retries>=3||e is HttpFailure&&e.status in listOf(400,401,403)||e is IllegalStateException) {showPlaybackFailure();return@launch}
                }
            }
        }
    }

    private fun resetLoadingProgress() {
        startupProgress = null
        startupEstimate = StartupLoadingEstimate()
        torrentStats = null
        streamByteBaseline = networkBytes.get()
        streamBytesReceived = 0
    }

    private data class RecoveredSource(val handle:String,val fileId:Int,val uri:String,
        val episodes:List<PlaybackEpisode>,val legacyQueue:String?)

    private fun save(ended:Boolean=false) {
        val config=playbackConfig ?: return
        if(!::player.isInitialized || released || !firstFrame || !config.historyEnabled) return
        val duration=player.duration.takeIf { it>0 }
        val position=playbackPosition()
        episodeCompleted=episodeCompleted || ended || duration?.let { position>=it*0.95 }==true
        val progress=Progress(contentIdentity.ifBlank {"$releaseId|$path"},releaseId,fileId,path,position,duration,System.currentTimeMillis(),episodeCompleted)
        val opening=LibraryEntry(releaseId,intent.getStringExtra("title").orEmpty().ifBlank {path},"MJWatch",
            openedAt=progress.updatedAt,metadataId=intent.getStringExtra("metadataId")?.takeIf {it.isNotBlank()})
        val sessionId=playbackSession
        val sequence=++playbackSequence
        lastProgressWrite=scope.launch {
            val engine=saveMutex.withLock {
                withContext(Dispatchers.IO) {
                    val current=Settings(applicationContext).config.first()
                    if(current.profileKey!=config.profileKey) return@withContext null
                    progressEngine(current).also {
                        it.recordPlayback(opening,progress,sessionId,sequence)
                    }
                }
            }
            if(engine!=null&&!offline&&progressSync?.isActive!=true) {
                progressSync=scope.launch(Dispatchers.IO) {
                    try {engine.sync()}
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){ /* Room keeps the pending changes for the next sync. */ }
                }
            }
        }
    }
    private fun audioPreferenceKey(config:Config):String? =
        releaseId.takeIf {it.isNotBlank()}?.let {"audio-track:${config.profileKey}:$it"}

    private fun restoreAudio(tracks:Tracks) {
        if(released||tracks.isEmpty)return
        val saved=rememberedAudio ?: return
        val target=tracks.playbackTracks().filter {(group,index)->
            group.type==C.TRACK_TYPE_AUDIO&&saved.matches(group.getTrackFormat(index))
        }.drop(saved.ordinal).firstOrNull()?.let {(group,index)->TrackSelectionOverride(group.mediaTrackGroup,index)}
        val parameters=player.trackSelectionParameters
        val current=parameters.overrides.values.firstOrNull {it.type==C.TRACK_TYPE_AUDIO}
        if(current==target)return
        val updated=parameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        if(target!=null)updated.addOverride(target)
        player.trackSelectionParameters=updated.build()
    }

    private fun episodeIdentity(index: Int): EpisodeNumber {
        episodes[index].download?.let { return EpisodeNumber(it.season, it.episode) }
        val parsed = episodeNumber(episodes[index].path)
        val explicitSeason = intent.getIntExtra("segmentSeason", -1).takeIf { it >= 0 && index == episodeIndex }
        val explicitEpisode = intent.getIntExtra("segmentEpisode", -1).takeIf { it >= 0 && index == episodeIndex }
        val queueSeason = intent.getIntExtra(EXTRA_SEGMENT_QUEUE_SEASON, -1).takeIf { it >= 0 }
        return EpisodeNumber(explicitSeason ?: parsed.season ?: queueSeason, explicitEpisode ?: parsed.episode)
    }

    private fun currentEpisodeIdentity(): EpisodeNumber? {
        val metadata = intent.getStringExtra("metadataId").orEmpty()
        if (metadata.startsWith("tmdb:movie:")) return null
        val knownSeason = intent.getIntExtra("segmentSeason", -1).takeIf { it >= 0 }
        val knownEpisode = intent.getIntExtra("segmentEpisode", -1).takeIf { it >= 0 }
        val knownSeries = metadata.startsWith("tmdb:tv:") || knownSeason != null || knownEpisode != null
        val identity = when {
            episodeIndex in episodes.indices -> episodeIdentity(episodeIndex)
            knownSeries -> episodeNumber(intent.getStringExtra("path").orEmpty()).let {
                EpisodeNumber(knownSeason ?: it.season, knownEpisode ?: it.episode)
            }
            else -> return null
        }
        return identity.takeIf { knownSeries || episodes.size > 1 || it.season != null }
    }

    private fun currentEpisodeLabel(): String =
        currentEpisodeIdentity()?.let { playbackEpisodeLabel(it.season, it.episode) }.orEmpty()

    private fun showEpisodes() {
        val identities = episodes.indices.map(::episodeIdentity)
        val seasons = episodes.indices.groupBy { identities[it].season }
        if (seasons.isEmpty()) return
        val activeSeason = identities.getOrNull(episodeIndex)?.season
        val progress = if (::player.isInitialized && player.duration > 0) {
            (player.currentPosition.toFloat() / player.duration).coerceIn(0f, 1f)
        } else 0f
        val items = seasons.map { (season, indices) ->
            val seasonName = when (season) {
                null -> appText(R.string.player_season_unknown)
                0 -> appText(R.string.player_specials)
                else -> appText(R.string.player_season, season)
            }
            PlaybackEpisodeSeason(seasonName, indices.map { index ->
                val episode = episodes[index]
                val current = index == episodeIndex
                PlaybackEpisodeMenuItem(
                    index = index,
                    title = episode.title ?: episode.episodeDisplayName(identities[index].episode),
                    number = identities[index].episode,
                    artwork = episode.still,
                    current = current,
                    progress = if (current) progress else 0f,
                    filename = episode.episodeDisplayName(null),
                )
            })
        }
        val tv = !intent.getBooleanExtra("mobile", true)
        val dialog = createPlaybackEpisodesMenu(this, appText(R.string.player_episodes_short), tv, items,
            seasons.keys.indexOf(activeSeason).coerceAtLeast(0), ::handlePanelBack,
            choose = { switchEpisode(it) }, imageLoader = artwork?.loader)
        displayPlaybackPanel(dialog, null, tvShadeColor = 0x61090910)
    }

    private suspend fun restoreAnimeVoice(config: Config, previous: AnimeSelection?) {
        val key = animeVoiceKey(config.profileKey, releaseId) ?: return
        val preferences = getSharedPreferences("playback-preferences", MODE_PRIVATE)
        val local = preferences.getInt(key, 0)
        val options = readAnimeOptions(fileId, preferred = true)?.withLocalVoice(local) { tid ->
            readAnimeOptions(fileId, tid)
        } ?: return
        animeOptions = options
        animeSelection = options.selection(previous?.quality)
        val saved = options.preferredTid ?: 0
        if (saved > 0 && saved != local) preferences.edit().putInt(key, saved).apply()
    }

    private suspend fun readAnimeOptions(
        episode: Int, tid: Int = 0, preferred: Boolean = false, remember: Boolean = false,
    ): AnimeOptions? {
        val stream = animeStream ?: return null
        return withTimeoutOrNull(3_000) {
            try {
                withContext(Dispatchers.IO) { playbackApi.animeOptions(stream.handle, episode, tid, preferred, remember) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun refreshAnimeOptions(): Job {
        animeOptionsJob?.cancel()
        val episode = fileId
        val session = playbackSession
        val tid = animeSelection?.tid ?: 0
        return scope.launch {
            val options = readAnimeOptions(episode, tid)
            if (!released && session == playbackSession && options != null && (tid == 0 || tid == options.tid)) animeOptions = options
        }.also { animeOptionsJob = it }
    }

    private fun redrawAnimeMenuAfterOptions(redraw: () -> Unit) {
        val menu = panel ?: return
        val load = animeOptionsJob?.takeIf { it.isActive } ?: refreshAnimeOptions()
        scope.launch {
            load.join()
            if (!released && panel === menu) redraw()
        }
    }

    private fun currentSkipSegments(): List<SkipSegment> {
        val options = animeOptions ?: return skipSegments
        val tid = animeSelection?.tid ?: options.tid
        val source = options.voices.firstOrNull { it.id == tid }?.segments().orEmpty()
        return source.withFallbackSegments(skipSegments)
    }

    private fun showAnimeVoices(refresh: Boolean = true) {
        if (!::player.isInitialized || released) return
        val options = animeOptions
        val voices = options?.voices.orEmpty()
        val selected = animeSelection ?: options?.selection()
        val loading = refresh && options == null
        showPlaybackMenu(appText(R.string.player_audio_short), voices.map {
            PlaybackMenuRow(it.name, selected = it.id == selected?.tid)
        }, subtitle = animeOptionsMessage(voices.isEmpty(), loading),
            selection = voices.indexOfFirst { it.id == selected?.tid }.coerceAtLeast(0)) { index, _ ->
            selectAnimeVoice(voices[index].id)
        }
        if (loading) redrawAnimeMenuAfterOptions { showAnimeVoices(refresh = false) }
    }

    private fun showAnimeQuality(parent: () -> Unit, refresh: Boolean = true) {
        val options = animeOptions
        val selected = animeSelection ?: options?.selection()
        val qualities = options?.voices?.firstOrNull { it.id == selected?.tid }?.qualities.orEmpty().sortedDescending()
        val loading = refresh && options == null
        showPlaybackMenu(appText(R.string.player_quality), qualities.map {
            PlaybackMenuRow("${it}p", selected = it == selected?.quality)
        }, subtitle = animeOptionsMessage(qualities.isEmpty(), loading),
            selection = qualities.indexOfFirst { it == selected?.quality }.coerceAtLeast(0), parent = parent) { index, _ ->
            animeVoiceJob?.cancel()
            if (options != null && selected != null) changeAnimeSelection(selected.copy(quality = qualities[index]), options)
        }
        if (loading) redrawAnimeMenuAfterOptions { showAnimeQuality(parent, refresh = false) }
    }

    private fun animeOptionsMessage(empty: Boolean, loading: Boolean): String? = when {
        loading -> appText(R.string.player_loading_source_options)
        empty -> appText(R.string.player_source_options_unavailable)
        else -> null
    }

    private fun selectAnimeVoice(tid: Int) {
        val active = animeSelection ?: animeOptions?.selection() ?: return
        animeVoiceJob?.cancel()
        val config = playbackConfig ?: return
        val key = animeVoiceKey(config.profileKey, releaseId) ?: return
        val supportsPreference = animeOptions?.preferredTid != null
        val session = playbackSession
        val episode = fileId
        animeVoiceJob = scope.launch {
            val options = readAnimeOptions(episode, tid, remember = supportsPreference)
            if (released || session != playbackSession) return@launch
            val voice = options?.voices?.firstOrNull { it.id == tid }
            if (options == null || options.tid != tid || voice == null || options.quality !in voice.qualities) {
                Toast.makeText(this@PlaybackActivity, appText(R.string.player_source_options_unavailable), Toast.LENGTH_SHORT).show()
                return@launch
            }
            getSharedPreferences("playback-preferences", MODE_PRIVATE).edit().putInt(key, tid).apply()
            if (tid == active.tid) {
                animeOptions = options
                return@launch
            }
            changeAnimeSelection(options.selection(active.quality), options)
        }
    }

    private fun changeAnimeSelection(selection: AnimeSelection, options: AnimeOptions) {
        val uri = intent.getStringExtra("uri") ?: return
        if (selection.forEpisode(options) == null || selection == (animeSelection ?: animeOptions?.selection()) ||
            released || episodeLoad?.isActive == true || recoveryJob?.isActive == true) return
        val position = playbackPosition()
        val playing = player.playWhenReady
        save()
        segmentLookup?.cancel()
        skipSegments = emptyList()
        animeOptionsJob?.cancel()
        animeOptions = options
        animeSelection = selection
        decoderFallback.reset()
        decoderRecoveryPending = null
        retries = 0
        terminalError = false
        startupRestarted = false
        resetLoadingProgress()
        startedAt = System.currentTimeMillis()
        setMedia(uri, position)
        player.prepare()
        player.playWhenReady = playing
        playbackConfig?.let(::fetchSkipSegments)
    }

    private fun tracks(type: Int, focusAppearance: Boolean = false) {
        if (!::player.isInitialized || released) return
        val subtitles = type == C.TRACK_TYPE_TEXT
        val audioRecovery = !subtitles && status?.audioRecovery == true
        val tracks = player.currentTracks.takeUnless { audioRecovery && it.isEmpty } ?: lastKnownTracks
        val choices = tracks.playbackTracks().toList()
        val visibleChoices = choices.withIndex().filter { (_, track) ->
            val (group, index) = track
            group.type == type && (!audioRecovery || !group.isTrackSelected(index))
        }
        val descriptions = visibleChoices.map { (_, track) ->
            val (group, index) = track
            val format = group.getTrackFormat(index)
            val language = displayTrackLanguage(format.language, AppLanguage.locale)
            val label = format.label?.trim()?.takeUnless { it.isEmpty() || it.equals(language, ignoreCase = true) }
            val role = when {
                subtitles && format.roleFlags and (C.ROLE_FLAG_CAPTION or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0 ->
                    appText(R.string.player_track_captions)
                subtitles && format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 ->
                    appText(R.string.player_track_forced)
                !subtitles && format.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 ->
                    appText(R.string.player_track_audio_description)
                !subtitles && format.roleFlags and C.ROLE_FLAG_DUB != 0 ->
                    appText(R.string.player_track_dub)
                else -> null
            }
            val title = language ?: label ?: appText(R.string.player_language_unknown)
            title to listOfNotNull(role, label?.takeUnless { it == title }).distinct().joinToString(" · ")
        }
        val duplicateCounts = descriptions.groupingBy { it }.eachCount()
        val trackRows = visibleChoices.mapIndexed { position, (_, track) ->
            val (group, index) = track
            val (title, description) = descriptions[position]
            val number = appText(R.string.player_track_number, position + 1)
                .takeIf { duplicateCounts.getValue(descriptions[position]) > 1 }
            PlaybackMenuRow(title, selected = group.isTrackSelected(index),
                detail = listOfNotNull(description.ifBlank { null }, number).joinToString(" · ").ifBlank { null })
        }
        val hasSubtitleOff = subtitles && trackRows.isNotEmpty()
        val rows = when {
            hasSubtitleOff -> listOf(PlaybackMenuRow(appText(R.string.player_subtitles_off),
                selected = trackRows.none { it.selected })) + trackRows
            audioRecovery -> trackRows + PlaybackMenuRow(appText(R.string.player_continue_without_audio))
            else -> trackRows
        }
        val appearance: Pair<String, () -> Unit>? = if (subtitles) {
            appText(R.string.player_appearance_short) to {
                subtitleAppearance(parent = { tracks(type, focusAppearance = true) })
            }
        } else null
        val title = when {
            subtitles -> appText(R.string.player_subtitles)
            audioRecovery -> appText(R.string.player_audio_tracks)
            else -> appText(R.string.player_audio_short)
        }
        showPlaybackMenu(title, rows, selection = rows.indexOfFirst { it.selected }.coerceAtLeast(0),
            subtitle = if (rows.isEmpty() && subtitles) appText(R.string.player_no_subtitles) else null,
            appearanceAction = appearance, focusAppearance = focusAppearance) { which, _ ->
            val builder = player.trackSelectionParameters.buildUpon()
            val selected = visibleChoices.getOrNull(if (hasSubtitleOff) which - 1 else which)
            val preferences=getSharedPreferences("playback-preferences",MODE_PRIVATE)
            if (audioRecovery && selected == null) {
                player.trackSelectionParameters = builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                restartWithAudioSelection()
                return@showPlaybackMenu
            }
            if (selected == null) {
                builder.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                preferences.edit().putBoolean("subtitles-off", true).apply()
            } else {
                val (group,index)=selected.value
                val format=group.getTrackFormat(index)
                builder.setTrackTypeDisabled(group.type, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
                if(group.type==C.TRACK_TYPE_AUDIO) {
                    val choice=RememberedAudio(format.language,format.label,0)
                    val ordinal=choices.take(selected.index).count {(previous,position)->
                        previous.type==C.TRACK_TYPE_AUDIO&&choice.matches(previous.getTrackFormat(position))
                    }
                    val exactChoice=choice.copy(ordinal=ordinal)
                    rememberedAudio=exactChoice
                    preferences.edit().putString("audio-language",format.language).apply {
                        playbackConfig?.let(::audioPreferenceKey)?.let {putString(it,exactChoice.encode())}
                    }.apply()
                    builder.setPreferredAudioLanguage(format.language)
                } else {
                    preferences.edit().putString("subtitle-language",format.language).putBoolean("subtitles-off",false).apply()
                    builder.setPreferredTextLanguage(format.language)
                }
            }
            save()
            player.trackSelectionParameters = builder.build()
            if (audioRecovery) restartWithAudioSelection()
            val c=playbackConfig
            if(c?.historyEnabled==true)scope.launch(Dispatchers.IO){
                val current = Settings(applicationContext).config.first()
                if (current.profileKey != c.profileKey) return@launch
                val value=org.json.JSONObject().put("quality",preferences.getString("quality","Все")).put("audioLanguage",preferences.getString("audio-language",null)).put("subtitleLanguage",if(preferences.getBoolean("subtitles-off",false))"off" else preferences.getString("subtitle-language",null))
                runCatching {val engine=progressEngine(current);engine.enqueue("preferences","profile",value);if(!offline)engine.sync()}
            }
        }
    }
    private fun subtitleAppearance(parent: () -> Unit, selection: Int = 0) {
        val preferences = getSharedPreferences("playback-preferences", MODE_PRIVATE)
        val settings = listOf(
            Triple("subtitle-style", R.string.player_subtitle_style, SubtitleStyle.entries.map { it.label }),
            Triple("subtitle-size", R.string.player_subtitle_size, listOf(
                R.string.player_subtitle_small, R.string.player_subtitle_medium, R.string.player_subtitle_large, R.string.player_subtitle_largest,
            )),
            Triple("subtitle-position", R.string.player_subtitle_position, listOf(
                R.string.player_subtitle_above, R.string.player_subtitle_normal_position, R.string.player_subtitle_below,
            )),
        )
        fun selected(key: String, count: Int): Int =
            preferences.getInt(key, if (key == "subtitle-style") 0 else 1).coerceIn(0, count - 1)

        val rows = settings.map { (key, label, options) ->
            PlaybackMenuRow(appText(label), value = appText(options[selected(key, options.size)]), opensMenu = true)
        }
        showPlaybackMenu(appText(R.string.player_subtitle_appearance), rows, selection = selection, parent = parent,
            preview = subtitleAppearanceSettings(preferences)) { which, _ ->
            val (key, label, options) = settings[which]
            val active = selected(key, options.size)
            showPlaybackMenu(
                appText(label),
                options.mapIndexed { index, option -> PlaybackMenuRow(appText(option), selected = index == active) },
                selection = active,
                parent = { subtitleAppearance(parent, which) },
                preview = subtitleAppearanceSettings(preferences),
            ) { option, _ ->
                preferences.edit().putInt(key, option).apply()
                applySubtitleAppearance(preferences)
                subtitleAppearance(parent, which)
            }
        }
    }

    private fun applySubtitleAppearance(preferences: android.content.SharedPreferences) {
        val subtitleView = view.subtitleView ?: return
        val settings = subtitleAppearanceSettings(preferences)
        val presentation = subtitlePresentation ?: SubtitlePresentation(player, subtitleView).also {
            subtitlePresentation = it
        }
        presentation.apply(settings.style, settings.size, settings.bottom)
    }

    private fun subtitleAppearanceSettings(preferences: android.content.SharedPreferences): SubtitleAppearancePreview {
        val style = SubtitleStyle.entries.getOrNull(preferences.getInt("subtitle-style", 0)) ?: SubtitleStyle.STANDARD
        val size = when (preferences.getInt("subtitle-size", 1)) {
            0 -> .8f
            2 -> 1.2f
            3 -> 1.4f
            else -> 1f
        }
        val bottom = when (preferences.getInt("subtitle-position", 1)) {
            0 -> .20f
            2 -> .025f
            else -> androidx.media3.ui.SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
        }
        return SubtitleAppearancePreview(style, size, bottom)
    }

    private fun restartWithAudioSelection() {
        decoderFallback.reset()
        terminalError = false
        startedAt = System.currentTimeMillis()
        player.prepare()
    }

    private fun handlePlaybackBack() {
        if (panel != null) { handlePanelBack(); return }
        val handleTvBack = tvBackHandler
        // The activity updates the status before the TV controls can recompose for the new episode.
        if (!intent.getBooleanExtra("mobile", true) && status?.compact != false && handleTvBack != null) {
            handleTvBack()
        } else {
            exitPlayback()
        }
    }

    private fun exitPlayback() {save();finish()}
    private fun partyMenuAvailable() = partyApi != null &&
        (partyState != null || intent.getStringExtra("torrentHandle") != null)

    private fun videoSettings(selection: Int = 0, refreshAnime: Boolean = true) {
        if(!::player.isInitialized||released)return
        val preferences=getSharedPreferences("playback-preferences",MODE_PRIVATE)
        val heights=player.currentTracks.groups.filter {it.type==C.TRACK_TYPE_VIDEO}.flatMap {group->
            (0 until group.length).filter {group.isTrackSupported(it)}.map {group.getTrackFormat(it).height}
        }.filter {it>0}.distinct().sortedDescending()
        val fitModes=listOf(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT,
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM,androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL)
        val fitLabels=listOf(appText(R.string.player_fit),appText(R.string.player_fill),appText(R.string.player_stretch))
        val autoNext=preferences.getBoolean("auto-next",true)
        val heightLimit=preferences.getInt("max-video-height",Int.MAX_VALUE)
        val hasParty = partyMenuAvailable()
        val rows=buildList {
            if (anime) add(PlaybackMenuRow(appText(R.string.player_quality), Icons.Outlined.HighQuality,
                (animeSelection ?: animeOptions?.selection())?.let { "${it.quality}p" }, opensMenu = true))
            if (hasParty) add(PlaybackMenuRow(appText(R.string.player_watch_party), Icons.Outlined.Group, opensMenu=true))
            add(PlaybackMenuRow(appText(R.string.player_speed),Icons.Outlined.Speed,formatPlaybackSpeed(partyState?.speed ?: player.playbackParameters.speed),opensMenu=true))
            add(PlaybackMenuRow(appText(R.string.player_scaling),Icons.Outlined.AspectRatio,fitLabels.getOrNull(fitModes.indexOf(view.resizeMode)),opensMenu=true))
            add(PlaybackMenuRow(appText(R.string.player_autoplay_next_episode),Icons.Outlined.SkipNext,selected=autoNext,toggle=true))
            add(PlaybackMenuRow(appText(R.string.player_skip_segments),Icons.Outlined.FastForward,opensMenu=true))
            add(PlaybackMenuRow(appText(R.string.player_buffer),Icons.Outlined.Storage,preferences.getInt("buffer-mib", 0).let { if (it == 0) appText(R.string.player_auto) else appText(R.string.player_buffer_mib, it) },opensMenu=true))
            if(!anime&&heights.size>1)add(PlaybackMenuRow(appText(R.string.player_quality),Icons.Outlined.HighQuality,
                if(heightLimit==Int.MAX_VALUE)appText(R.string.player_auto) else appText(R.string.player_maximum_resolution, heightLimit),opensMenu=true))
        }
        showPlaybackMenu(appText(R.string.player_video_short),rows,selection=selection) {which,checked ->
            val returnToVideo = { videoSettings(which) }
            if (anime && which == 0) {
                showAnimeQuality(returnToVideo)
                return@showPlaybackMenu
            }
            if (hasParty && which == 0) {
                showPartyMenu()
                return@showPlaybackMenu
            }
            when(which - if (hasParty || anime) 1 else 0) {
            0 -> {
                val speeds=listOf(.5f,.75f,1f,1.25f,1.5f,2f)
                showPlaybackMenu(appText(R.string.player_speed),speeds.map {
                    PlaybackMenuRow(formatPlaybackSpeed(it),selected=(partyState?.speed ?: player.playbackParameters.speed)==it)
                }, parent = returnToVideo) {selection,_ ->
                    val speed=speeds[selection]
                    player.setPlaybackSpeed(speed)
                    if (partyState == null) preferences.edit().putFloat("speed",speed).apply()
                }
            }
            1 -> showPlaybackMenu(appText(R.string.player_scaling),fitLabels.mapIndexed {index,label->
                PlaybackMenuRow(label,selected=view.resizeMode==fitModes[index])
            }, parent = returnToVideo) {selection,_ ->
                view.resizeMode=fitModes[selection]
                preferences.edit().putInt("resize-mode",view.resizeMode).apply()
            }
            2 -> {
                preferences.edit().putBoolean("auto-next", checked).apply()
            }
            3 -> showSkipSettings(preferences)
            4 -> {
                val maximum=bufferPlan.maximumBytes/1048576
                val choices=(listOf(16,32,64,128).filter{it<=maximum}+maximum).distinct().sorted()
                val saved=preferences.getInt("buffer-mib",0)
                val options=listOf(PlaybackMenuRow(appText(R.string.player_auto),value=appText(R.string.player_buffer_mib, bufferPlan.recommendedBytes / 1048576),selected=saved==0))+
                    choices.map {PlaybackMenuRow(appText(R.string.player_buffer_mib, it),value=if(it==maximum)appText(R.string.player_maximum) else null,selected=it==saved)}
                val buffered=((player.bufferedPosition-player.currentPosition).coerceAtLeast(0)/1000)
                showPlaybackMenu(appText(R.string.player_buffer),options, parent = returnToVideo,
                    subtitle=appText(R.string.player_buffer_next_playback, buffered)) {selection,_ ->
                    preferences.edit().putInt("buffer-mib",if(selection==0)0 else choices[selection-1]).apply()
                    Toast.makeText(this,appText(R.string.player_buffer_saved),Toast.LENGTH_SHORT).show()
                }
            }
            5 -> {
                val options=listOf(PlaybackMenuRow(appText(R.string.player_auto),selected=heightLimit==Int.MAX_VALUE))+
                    heights.map {PlaybackMenuRow(appText(R.string.player_maximum_resolution, it),selected=heightLimit==it)}
                showPlaybackMenu(appText(R.string.player_quality),options,parent=returnToVideo) {selection,_ ->
                    val limit=if(selection==0)Int.MAX_VALUE else heights[selection-1]
                    save()
                    player.trackSelectionParameters=player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).setMaxVideoSize(Int.MAX_VALUE,limit).build()
                    preferences.edit().putInt("max-video-height",limit).apply()
                }
            }
        }}
        if (anime && refreshAnime && animeOptions == null)
            redrawAnimeMenuAfterOptions { videoSettings(selection, refreshAnime = false) }
    }

    private fun partyLabel(): String? = partyState?.let {
        when {
            !partyConnected -> appText(R.string.player_party_reconnecting)
            it.finished -> appText(R.string.player_playback_finished)
            it.waitingForBuffer -> appText(R.string.player_party_waiting_for_buffer)
            it.playing -> appText(R.string.player_watch_party)
            it.pausedByYou -> appText(R.string.player_party_paused_by_you)
            it.pausedBy.isNotBlank() -> appText(R.string.player_party_paused_by, it.pausedBy)
            else -> appText(R.string.player_party_paused)
        }
    }

    private fun startParty(api: ManagedApi, state: PartyState) {
        partyState = state
        tvSessionPlayer?.episodeChanged()
        val connection = PartyPlayback(api, player, state, { next, connected ->
            if ((!next.playing && partyState?.playing == true) || partyConnected != connected) {
                controlsVisible = true
                mediaInteraction++
            }
            partyState = next
            partyConnected = connected
        }, { showPartyEnded(intent.hasExtra(PARTY_EXTRA)) },
            canWatchBuffer = { !released && !terminalError && recoveryJob?.isActive != true },
            stalled = ::recoverPartyBuffer,
        )
        party = connection
        partyJob = connection.start(scope)
    }

    private fun leaveParty(notifyServer: Boolean = true) {
        partyJob?.cancel()
        partyJob = null
        val connection = party
        if (connection != null && !released) {
            val nominalSpeed = partyState?.speed
            if (nominalSpeed != null) connection.applyLocally { player.setPlaybackSpeed(nominalSpeed) }
        }
        party = null
        partyState = null
        partyConnected = true
        if (connection != null && notifyServer) leavingParty = scope.launch {
            withTimeoutOrNull(2_000) {
                try { connection.leave() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
        }
    }

    private fun showPartyEnded(guest: Boolean) {
        val connection = party
        if (connection != null) {
            val nominalSpeed = partyState?.speed
            connection.applyLocally {
                player.pause()
                if (nominalSpeed != null) player.setPlaybackSpeed(nominalSpeed)
            }
        } else player.pause()
        party = null
        partyJob = null
        partyState = null
        partyConnected = true
        tvSessionPlayer?.episodeChanged()
        panel?.dismiss()
        showPlaybackMenu(appText(R.string.player_watch_party), listOf(
            PlaybackMenuRow(appText(if (guest) R.string.player_party_return_home else R.string.player_close))
        ), subtitle=appText(if (guest) R.string.player_party_ended else R.string.player_party_host_ended),
            parent=if (guest) ::exitPlayback else null) { _, _ -> if (guest) exitPlayback() }
    }

    private fun showPartyMenu(problem: String? = null) {
        val api = partyApi ?: return
        val current = partyState
        val guest = intent.hasExtra(PARTY_EXTRA)
        val title = appText(R.string.player_watch_party)
        if (current == null && !guest) {
            showPlaybackMenu(title, listOf(PlaybackMenuRow(appText(R.string.player_party_create), Icons.Outlined.GroupAdd, opensMenu=true)),
                subtitle=problem ?: appText(R.string.player_party_create_hint), parent={ videoSettings() }) { _, _ ->
                if (creatingParty?.isActive == true) return@showPlaybackMenu
                if (!firstFrameSeen) {
                    showPartyMenu(appText(R.string.player_party_wait_for_video))
                    return@showPlaybackMenu
                }
                val handle = intent.getStringExtra("torrentHandle") ?: return@showPlaybackMenu
                val input = org.json.JSONObject().put("handle", handle).put("file", fileId)
                    .put("title", intent.getStringExtra("title") ?: path).put("filename", path.substringAfterLast('/'))
                    .put("positionMs", player.currentPosition.coerceAtLeast(0))
                    .put("durationMs", player.duration.coerceAtLeast(0))
                    .put("playing", player.playWhenReady).put("speed", player.playbackParameters.speed.toDouble())
                val menu = panel
                creatingParty = scope.launch {
                    try {
                        val state = withContext(Dispatchers.IO) { PartyState.read(api.authorized("watch-party", "POST", input)) }
                        if (released) return@launch
                        startParty(api, state)
                        if (panel === menu) showPartyMenu()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (panel === menu) showPartyMenu(appText(R.string.player_party_create_failed)) }
                }
            }
        } else if (current != null) {
            val code = current.code.chunked(4).joinToString(" ")
            val hint = if (!partyConnected) appText(R.string.player_party_reconnecting)
                else title
            val mobile = intent.getBooleanExtra("mobile", true)
            val link = playbackConfig?.let {
                runCatching { watchPartyInvitationLink(it.serverId, current.code) }.getOrNull()
            }
            val actions = mutableListOf<Pair<PlaybackMenuRow, () -> Unit>>()
            fun copy(value: String, label: String, feedback: Int) {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText(label, value))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, appText(feedback), Toast.LENGTH_SHORT).show()
            }
            if (link != null) {
                val label = appText(if (mobile) R.string.player_party_share_link else R.string.player_party_copy_link)
                actions += PlaybackMenuRow(label, if (mobile) Icons.Outlined.Share else Icons.Outlined.ContentCopy) to {
                    if (mobile) {
                        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                        startActivity(Intent.createChooser(share, label))
                    } else copy(link, label, R.string.player_party_link_copied)
                }
            }
            actions += PlaybackMenuRow(appText(R.string.player_party_copy_code), Icons.Outlined.ContentCopy) to {
                copy(current.code, title, R.string.player_party_code_copied)
            }
            val leave = if (current.host) R.string.player_party_end else R.string.player_party_leave
            actions += PlaybackMenuRow(appText(leave), Icons.Outlined.ExitToApp) to {
                leaveParty()
                if (guest) exitPlayback() else tvSessionPlayer?.episodeChanged()
            }
            showPlaybackMenu(appText(R.string.player_party_room_hint, code), actions.map { it.first },
                subtitle=hint, parent={videoSettings()}) { index, _ -> actions[index].second() }
        } else showPartyEnded(guest = true)
    }

    private fun showSkipSettings(preferences:android.content.SharedPreferences, selection: Int = 0) {
        val kinds=SegmentKind.entries
        val icons=listOf(Icons.Outlined.Movie,Icons.Outlined.History,Icons.Outlined.Subtitles,Icons.Outlined.SkipNext)
        val timing=preferences.autoSkip()
        val startTitle=appText(R.string.player_auto_skip_start)
        val durationTitle=appText(R.string.player_auto_skip_countdown)
        val options=listOf(
            PlaybackMenuRow(startTitle,Icons.Outlined.Timer,value=timing.start.label,opensMenu=true),
            PlaybackMenuRow(durationTitle,Icons.Outlined.Timer,value=autoSkipDurationLabel(timing.seconds),opensMenu=true),
        )+
            kinds.mapIndexed {index,kind->PlaybackMenuRow(kind.label,icons[index],selected=preferences.segmentEnabled(kind))}
        showPlaybackMenu(appText(R.string.player_skip_segments),options,toggleRows=true,selection=selection,parent={videoSettings(if (partyMenuAvailable() || anime) 4 else 3)},onCredits={
            runCatching {startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://skipdb.tv/license")))}
        }) {index,checked->
            when(index) {
                0 -> showPlaybackMenu(startTitle,AutoSkipStart.entries.map {
                    PlaybackMenuRow(it.label,selected=it==timing.start)
                }, parent={showSkipSettings(preferences, 0)}) {selection,_->
                    preferences.edit().putString(AUTO_SKIP_START,AutoSkipStart.entries[selection].name).apply()
                    showSkipSettings(preferences, 0)
                }
                1 -> showPlaybackMenu(durationTitle,AUTO_SKIP_DURATIONS.map {
                    PlaybackMenuRow(autoSkipDurationLabel(it),selected=it==timing.seconds)
                }, parent={showSkipSettings(preferences, 1)}) {selection,_->
                    preferences.edit().putInt(AUTO_SKIP_SECONDS,AUTO_SKIP_DURATIONS[selection]).apply()
                    showSkipSettings(preferences, 1)
                }
                else -> preferences.edit().putBoolean(kinds[index-2].preferenceKey(),checked).apply()
            }
        }
    }

    private fun showPlaybackMenu(
        title: String,
        rows: List<PlaybackMenuRow>,
        subtitle: String? = null,
        toggleRows: Boolean = false,
        onCredits: (() -> Unit)? = null,
        selection: Int = 0,
        parent: (() -> Unit)? = null,
        appearanceAction: Pair<String, () -> Unit>? = null,
        focusAppearance: Boolean = false,
        preview: SubtitleAppearancePreview? = null,
        choose: (Int, Boolean) -> Unit,
    ) {
        val mobile = intent.getBooleanExtra("mobile", true)
        val previous = panel
        val dialog = createPlaybackMenu(this, title, rows, !mobile, subtitle, toggleRows, onCredits,
            selection, preview, animate = previous == null, nested = parent != null, appearanceAction = appearanceAction,
            focusAppearance = focusAppearance, back = ::handlePanelBack, choose = choose)
        displayPlaybackPanel(dialog, parent, preview != null)
    }

    private fun setSubtitlePreviewVisible(visible: Boolean) {
        val subtitleView = view.subtitleView ?: return
        val presentation = subtitlePresentation ?: SubtitlePresentation(player, subtitleView).also {
            subtitlePresentation = it
        }
        presentation.setPreviewVisible(visible)
    }

    private fun displayPlaybackPanel(
        dialog: android.app.AlertDialog,
        parent: (() -> Unit)?,
        preview: Boolean = false,
        tvShadeColor: Int = 0x52080910,
    ) {
        val mobile = intent.getBooleanExtra("mobile", true)
        val previous = panel
        tvPanelShade?.apply {
            animate().cancel()
            setBackgroundColor(tvShadeColor)
            alpha = 1f
            visibility = View.VISIBLE
        }
        panel = dialog
        panelBack = parent
        panelOpen = true
        setSubtitlePreviewVisible(preview)
        dialog.setOnCancelListener { if (panel === dialog) parent?.invoke() }
        dialog.setOnDismissListener {
            if (panel === dialog) {
                panel = null
                panelBack = null
                panelOpen = false
                tvPanelShade?.apply {
                    // Match playback_panel_exit. Replacing a nested menu keeps the shade up.
                    animate().alpha(0f).setDuration(130L)
                        .setInterpolator(android.view.animation.AccelerateInterpolator())
                        .withEndAction { visibility = View.INVISIBLE }.start()
                }
                setSubtitlePreviewVisible(false)
                if (mobile) overlay.requestFocus()
            }
        }
        previous?.window?.setWindowAnimations(0)
        previous?.dismiss()
        dialog.show()
    }

    private fun handlePanelBack() {
        val returnToParent = panelBack
        if (returnToParent != null) returnToParent() else panel?.dismiss()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::player.isInitialized && !released) {
            outState.putLong("position", playbackPosition())
            outState.putBoolean("playing", player.playWhenReady)
            outState.putFloat("speed", player.playbackParameters.speed)
            outState.putInt("resize-mode", view.resizeMode)
        }
        partyState?.let { outState.putString("party-code", it.code) }
        animeSelection?.let {
            outState.putInt("anime-tid", it.tid)
            outState.putInt("anime-quality", it.quality)
        }
        super.onSaveInstanceState(outState)
    }
    override fun onStart() {
        super.onStart()
        party?.suspendPlayback(false)
    }
    override fun onStop() {
        if (::player.isInitialized && !released && !isInPictureInPictureMode) {
            party?.suspendPlayback(true) ?: player.pause()
            save()
        }
        super.onStop()
    }
    override fun onPictureInPictureModeChanged(inPictureInPictureMode:Boolean,newConfig:Configuration) { super.onPictureInPictureModeChanged(inPictureInPictureMode,newConfig); inPip=inPictureInPictureMode; if(inPictureInPictureMode){panel?.dismiss()}; overlay.visibility=if(inPictureInPictureMode) android.view.View.GONE else android.view.View.VISIBLE }
    private fun releasePlayer(leaveRoom:Boolean=true) {if(!released) {released=true;leaveParty(leaveRoom);creatingParty?.cancel();startupJob?.cancel();episodeLoad?.cancel();animeOptionsJob?.cancel();animeVoiceJob?.cancel();segmentLookup?.cancel();recoveryJob?.cancel();stablePlayback?.cancel();session?.release();subtitlePresentation?.close();if(::player.isInitialized) player.release()}}
    override fun onDestroy() {
        revokeExternalVideo()
        panel?.dismiss()
        artworkJob?.cancel()
        artwork?.loader?.shutdown()
        save()
        val pending=lastProgressWrite; handler.removeCallbacksAndMessages(null); releasePlayer(!isChangingConfigurations)
        val finished=isFinishing
        if(active?.get()===this) active=null
        // Let the final playback write finish before cancelling the activity scope.
        scope.launch {
            pending?.join()
            leavingParty?.join()
            startupJob?.join()
            recoveryJob?.join()
            progressSync?.join()
            if(finished)withContext(Dispatchers.IO) {queue?.delete()}
            scope.cancel()
        }
        super.onDestroy()
    }
    private fun handleMediaKey(event:KeyEvent):Boolean {
        if(!::player.isInitialized||released)return false
        if(event.keyCode !in listOf(KeyEvent.KEYCODE_MEDIA_NEXT,KeyEvent.KEYCODE_MEDIA_PREVIOUS,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_MEDIA_PLAY,KeyEvent.KEYCODE_MEDIA_PAUSE,KeyEvent.KEYCODE_MEDIA_REWIND,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))return false
        if(event.action==KeyEvent.ACTION_DOWN&&event.repeatCount==0) {
            mediaInteraction++
            when(event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT -> switchEpisode(episodeIndex+1)
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> switchEpisode(episodeIndex-1)
                KeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
                KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if(player.playWhenReady)player.pause() else player.play()
                KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekBack()
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekForward()
            }
        }
        return true
    }
    // AndroidX exposes the platform Activity override through a restricted bridge.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if(handleMediaKey(event))return true
        if(!intent.getBooleanExtra("mobile",true)&&event.keyCode==KeyEvent.KEYCODE_BACK) {
            if(event.action==KeyEvent.ACTION_UP&&!event.isCanceled) {
                handlePlaybackBack()
            }
            return true
        }
        if(intent.getBooleanExtra("mobile",true)&&::player.isInitialized&&!released&&event.action==KeyEvent.ACTION_DOWN&&!controlsVisible) when(event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {player.seekBack();controlsVisible=true;return true}
            KeyEvent.KEYCODE_DPAD_RIGHT -> {player.seekForward();controlsVisible=true;return true}
            KeyEvent.KEYCODE_DPAD_CENTER -> {if(player.playWhenReady)player.pause() else player.play();controlsVisible=true;return true}
        }
        return super.dispatchKeyEvent(event)
    }
}

private fun Tracks.playbackTracks():Sequence<Pair<Tracks.Group,Int>> = groups.asSequence()
    .filter {it.type==C.TRACK_TYPE_AUDIO||it.type==C.TRACK_TYPE_TEXT}
    .flatMap {group->(0 until group.length).asSequence().filter(group::isTrackSupported).map {group to it}}

@androidx.annotation.OptIn(UnstableApi::class)
private data class RememberedAudio(val language:String?,val label:String?,val ordinal:Int) {
    fun matches(format:Format):Boolean =
        languageKey(language)==languageKey(format.language)&&label.orEmpty().trim().equals(format.label.orEmpty().trim(),ignoreCase=true)

    fun encode():String = org.json.JSONObject().put("language",language).put("label",label).put("ordinal",ordinal).toString()

    companion object {
        private fun languageKey(language:String?):String =
            language?.let(androidx.media3.common.util.Util::normalizeLanguageCode).orEmpty().takeUnless {it=="und"}.orEmpty()

        fun decode(raw:String?):RememberedAudio? = raw?.let {
            runCatching {
                val value=org.json.JSONObject(it)
                RememberedAudio(value.optString("language","").ifBlank {null},value.optString("label","").ifBlank {null},
                    value.getInt("ordinal").also {ordinal->require(ordinal>=0)})
            }.getOrNull()
        }
    }
}

private fun displayTrackLanguage(language: String?, locale: java.util.Locale): String? =
    language?.trim()?.takeUnless { it.isEmpty() || it.equals("und", ignoreCase = true) }
        ?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(locale) }
        ?.takeIf(String::isNotBlank)
