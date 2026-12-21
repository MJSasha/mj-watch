package dev.mjwatch.playback

import dev.mjwatch.core.appText
import android.app.*
import android.content.*
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*
import android.util.Log
import dev.mjwatch.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/** A remote-only Android session. No local player or local audio fallback exists. */
class RemotePlaybackService:Service() {
    companion object {
        private val mutable=MutableStateFlow(RemotePlaybackState())
        val state=mutable.asStateFlow()
        private val mutableArtwork = MutableStateFlow<Pair<String, android.graphics.Bitmap>?>(null)
        val remoteArtwork = mutableArtwork.asStateFlow()
        private var current:RemotePlaybackService?=null
        private var connectionRequest = 0L
        fun connect(context: Context, id: String, name: String? = null, profileKey: String = "") {
            val before = state.value
            if (before.busy && !before.connected || before.connected && before.target?.id == id) return
            val target = before.target?.takeIf { it.id == id }
                ?: RemoteTarget(id, name ?: id.take(6), "", RemoteVideo())
            val pending = RemotePlaybackState(target = target, busy = true, profileKey = profileKey)
            if (!mutable.compareAndSet(before, pending)) return
            val request = ++connectionRequest
            try {
                context.startForegroundService(Intent(context, RemotePlaybackService::class.java)
                    .putExtra("target", id).putExtra("request", request))
            } catch (_: IllegalStateException) {
                mutable.compareAndSet(pending, pending.copy(busy = false, message = appText(R.string.player_tv_connection_lost)))
            } catch (_: SecurityException) {
                mutable.compareAndSet(pending, pending.copy(busy = false, message = appText(R.string.player_tv_connection_lost)))
            }
        }
        fun disconnect(context: Context) {
            connectionRequest++
            mutable.value = RemotePlaybackState()
            mutableArtwork.value = null
            context.stopService(Intent(context, RemotePlaybackService::class.java))
        }
        fun mediaController():android.media.session.MediaController?=current?.session?.controller?.takeIf {state.value.connected&&state.value.target?.video?.active==true}
        fun load(media:RemoteMedia) {current?.loadMedia(media)}
        fun confirm(replacement:RemoteReplacement) {current?.loadMedia(replacement.media,replacement)}
        fun dismissConflict() {mutable.update {it.copy(conflict=null)}}
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var polling:Job?=null
    private var watchdog:Job?=null
    private var sending:Job?=null
    private val queued=ArrayDeque<Pair<String,()->Unit>>()
    private var requestedVolume:Int?=null
    private lateinit var session:MediaSession
    private var api:ManagedApi?=null
    private var volumeSignature=""
    private var volumeProvider:VolumeProvider?=null
    private var epoch=0
    private var activeRequest = 0L
    private var artwork:android.graphics.Bitmap?=null
    private var artworkKey=""
    private var artworkJob:Job?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate() {
        super.onCreate();current=this
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("remote-video",appText(R.string.player_watch_on_tv),NotificationManager.IMPORTANCE_LOW))
        session=MediaSession(this,"MJWatch TV").apply {
            setCallback(object:MediaSession.Callback() {
                override fun onPlay() {command("play")}
                override fun onPause() {command("pause")}
                override fun onStop() {command("stop")}
                override fun onSeekTo(pos:Long) {command("seek",JSONObject().put("position",pos))}
                override fun onSkipToPrevious() {command("previous")}
                override fun onSkipToNext() {command("next")}
            },Handler(Looper.getMainLooper()))
        }
        startForeground(2601,notification(appText(R.string.player_connecting_to_tv)))
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        intent?.action?.takeIf {it in setOf("play","pause","stop","previous","next")}?.let {command(it);return START_NOT_STICKY}
        val id=intent?.getStringExtra("target") ?: return START_NOT_STICKY
        val request = intent.getLongExtra("request", 0L)
        if (request != connectionRequest || !state.value.busy || state.value.target?.id != id) {
            if (polling?.isActive != true) stopSelf(startId)
            return START_NOT_STICKY
        }
        activeRequest = request
        startForeground(2601,notification(appText(R.string.player_connecting_to_tv)))
        epoch++;val generation=epoch;queued.clear();requestedVolume=null;polling?.cancel();sending?.cancel();watchdog?.cancel();session.isActive=false
        watchdog=scope.launch {
            while(isActive&&epoch==generation) {
                delay(1000)
                if(state.value.connected&&System.nanoTime()-state.value.observedAt>=6_000_000_000L){lost(appText(R.string.player_tv_connection_lost));return@launch}
            }
        }
        polling=scope.launch {
            try {
                val config=Settings(applicationContext).config.first()
                check(config.historyEnabled && (state.value.profileKey.isEmpty() || state.value.profileKey == config.profileKey)) {
                    appText(R.string.player_tv_account_required)
                }
                mutable.update { it.copy(profileKey = config.profileKey) }
                val client=ManagedApi(config,SecretStore(applicationContext));api=client
                val connected=withContext(Dispatchers.IO){client.authorized("remote/$id/connect","POST")}
                if(epoch!=generation)return@launch
                mutable.value=RemotePlaybackState(target=RemoteTarget.parse(connected),connected=true,profileKey=config.profileKey,observedAt=System.nanoTime())
                // A connection switch invalidates the receiver lease.
                launch {Settings(applicationContext).config.collect {if(it.profileKey!=config.profileKey||it.managedUrl!=config.managedUrl){disconnect(applicationContext)}}}
                while(isActive&&epoch==generation) {
                    try {
                        publish()
                    } catch (error: RuntimeException) {
                        Log.w("MJWatchRemote", "Local media controls update failed: ${error.javaClass.simpleName}")
                    }
                    delay(1000)
                    val target = state.value.target ?: break
                    val fresh = observeRemoteTarget(
                        read = { readSnapshot(client, target) },
                        reattach = {
                            RemoteTarget.parse(withContext(Dispatchers.IO) {
                                client.authorized("remote/${target.id}/connect", "POST")
                            })
                        },
                    ) ?: continue
                    if (epoch != generation) return@launch
                    val receiverChanged = fresh.instance != target.instance
                    if (receiverChanged) {
                        queued.clear()
                        requestedVolume = null
                    }
                    mutable.update {
                        it.copy(target = fresh, observedAt = System.nanoTime(),
                            conflict = it.conflict?.takeUnless { receiverChanged })
                    }
                }
            } catch(e:CancellationException){throw e}
            catch (error: Exception) {
                if (epoch == generation) lost(appText(R.string.player_tv_connection_lost), error)
            }
        }
        return START_NOT_STICKY
    }
    private suspend fun readSnapshot(client: ManagedApi, target: RemoteTarget): RemoteTarget =
        RemoteTarget.parse(withContext(Dispatchers.IO) {
            client.authorized("remote/${target.id}?instance=${target.instance}")
        })

    private fun lost(message: String, error: Exception? = null) {
        val reason = when (error) {
            is HttpFailure -> "HTTP ${error.status}"
            null -> "receiver observation expired"
            else -> error.javaClass.simpleName
        }
        Log.w("MJWatchRemote", "TV connection lost: $reason")
        mutable.update {it.copy(connected=false,busy=false,conflict=null,message=message)}
        epoch++;queued.clear();requestedVolume=null;polling?.cancel();sending?.cancel();watchdog?.cancel();api?.client?.dispatcher?.cancelAll()
        session.isActive=false;stopForeground(STOP_FOREGROUND_REMOVE)
    }
    private fun loadMedia(media:RemoteMedia,replacement:RemoteReplacement?=null) {
        val target=state.value.target ?: return
        if(!state.value.canLaunch)return
        if(replacement!=null&&(target.id!=replacement.targetId||target.instance!=replacement.instance))return
        if(target.video.active&&target.video.contentId!=media.contentId&&replacement==null) {
            mutable.update {it.copy(conflict=RemoteReplacement(target.id,target.instance,target.video.session,target.name,target.video.title,media))};return
        }
        command("load",JSONObject().put("handle",media.handle).put("fileId",media.fileId).put("title",media.title).put("releaseId",media.releaseId).put("metadataId",media.metadataId).put("position",media.position),replacement?.session ?: target.video.session,media)
    }
    private fun command(action:String,body:JSONObject=JSONObject(),expectedSession:String?=null,media:RemoteMedia?=null) {
        val target=state.value.target ?: return;val client=api ?: return
        if(!state.value.connected)return
        val video = target.video
        if (action == "previous" && (!video.active || !video.previousEpisode)) return
        if (action == "next" && (!video.active || !video.nextEpisode)) return
        val generation=epoch
        if(sending?.isActive==true) {
            if(action=="load")return
            if(action in setOf("volume","seek"))queued.removeAll {it.first==action}
            if(queued.size>=32)queued.removeFirst()
            val session=expectedSession ?: target.video.session
            queued.addLast(action to {
                val current=state.value.target
                if(epoch==generation&&current?.id==target.id&&current.instance==target.instance&&current.video.session==session)command(action,body,session)
            })
            return
        }
        val payload=body.put("id",UUID.randomUUID().toString()).put("instance",target.instance).put("session",expectedSession ?: target.video.session).put("action",action)
        mutable.update {it.copy(busy=true,message=if(action=="load")appText(R.string.player_sending_to_tv) else "",conflict=null)}
        sending=scope.launch {
            try {
                withTimeout(8000) {
                    while(true) {
                        try {
                            withContext(Dispatchers.IO){
                                check(Settings(applicationContext).config.first().profileKey==client.config.profileKey){"Account changed"}
                                try {client.authorized("remote/${target.id}/commands","POST",payload)}
                                catch(e:java.io.IOException){if(e is HttpFailure)throw e;client.authorized("remote/${target.id}/commands","POST",payload)}
                            }
                            break
                        } catch(e:HttpFailure) {
                            if(runCatching {JSONObject(e.responseBody ?: "{}").optString("code")}.getOrNull()!="command_pending")throw e
                            delay(250)
                        }
                    }
                }
                // Wait for an actual receiver observation. The accepted load alone proves nothing.
                withTimeout(10000) {
                    while (isActive && epoch == generation && state.value.target?.instance == target.instance) {
                        val fresh = observeRemoteTarget(read = { readSnapshot(client, target) })
                        if (epoch != generation || state.value.target?.instance != target.instance) return@withTimeout
                        if (fresh != null) {
                            mutable.update { it.copy(target = fresh, observedAt = System.nanoTime()) }
                            if (fresh.pendingId != payload.getString("id") &&
                                (action != "load" || fresh.video.contentId == media?.contentId && fresh.video.active)) break
                        }
                        delay(500)
                    }
                }
                if(epoch==generation)mutable.update {it.copy(busy=false,message="")}
            } catch(e:CancellationException){if(e is TimeoutCancellationException&&epoch==generation)mutable.update {it.copy(busy=false,message=appText(R.string.player_tv_command_timeout))}else throw e}
            catch(e:HttpFailure) {
                if(epoch!=generation)return@launch
                val response=runCatching{JSONObject(e.responseBody ?: "{}")} .getOrNull()
                if(response?.optString("code")=="session_changed"&&media!=null) {
                    val video=response.optJSONObject("state")?.let {RemoteVideo.parse(it)}
                    if(video!=null)mutable.update {it.copy(busy=false,target=target.copy(video=video),conflict=RemoteReplacement(target.id,target.instance,video.session,target.name,video.title,media),message="")}
                    else mutable.update {it.copy(busy=false,message=appText(R.string.player_tv_playback_changed))}
                } else if(response?.optString("code")=="session_changed") {
                    val video = response.optJSONObject("state")?.let { RemoteVideo.parse(it) }
                    mutable.update {
                        if (video == null || it.target?.instance != target.instance) it.copy(busy = false)
                        else it.copy(busy = false, target = target.copy(video = video), observedAt = System.nanoTime(), message = "")
                    }
                } else if (response?.optString("code") == "command_pending") {
                    mutable.update { it.copy(busy = false, message = appText(R.string.player_tv_command_pending)) }
                } else if ((e.status == 400 || e.isTemporaryRemoteFailure())) {
                    mutable.update { it.copy(busy = false, message = appText(R.string.player_tv_retry_connection)) }
                } else lost(appText(R.string.player_tv_retry_connection), e)
            } catch (error: Exception) {
                if (epoch == generation) {
                    if (error is IOException && error.isTemporaryRemoteFailure()) {
                        mutable.update { it.copy(busy = false, message = appText(R.string.player_tv_command_timeout)) }
                    } else lost(appText(R.string.player_tv_connection_lost), error)
                }
            }
            finally {
                if(epoch==generation) {
                    sending=null
                    if(action=="volume"&&requestedVolume==body.optInt("volume"))requestedVolume=null
                    while(queued.isNotEmpty()&&sending?.isActive!=true)queued.removeFirst().second.invoke()
                }
            }
        }
    }
    // MediaStyle notifications with a session are exempt from POST_NOTIFICATIONS:
    // https://developer.android.com/develop/ui/views/notifications/notification-permission#exemptions
    private fun publish() {
        val target=state.value.target ?: return;val video=target.video
        val key=target.instance+":"+video.metadataId
        if(artworkKey!=key) {
            artworkKey=key;artwork=null;mutableArtwork.value=null;artworkJob?.cancel()
            if(video.metadataId.matches(Regex("tmdb:(movie|tv):[0-9]+")))artworkJob=scope.launch {
                val bitmap=withContext(Dispatchers.IO){runCatching {
                    val client=api ?: return@runCatching null
                    val poster=ManagedMetadata(client).details(video.metadataId)?.poster ?: return@runCatching null
                    val bytes=client.client.bytes(okhttp3.Request.Builder().url(poster).build(),4L*1024*1024)
                    val bounds=android.graphics.BitmapFactory.Options().apply {inJustDecodeBounds=true}
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                    val options=android.graphics.BitmapFactory.Options().apply {inSampleSize=(maxOf(bounds.outWidth,bounds.outHeight)/512).coerceAtLeast(1)}
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                }.getOrNull()}
                if (artworkKey == key) {
                    artwork = bitmap
                    mutableArtwork.value = bitmap?.let { video.metadataId to it }
                }
            }
        }
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP
        if (video.seek) actions = actions or PlaybackState.ACTION_SEEK_TO
        if (video.active && video.previousEpisode) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (video.active && video.nextEpisode) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        val status=when(video.status){"playing"->PlaybackState.STATE_PLAYING;"paused"->PlaybackState.STATE_PAUSED;"loading"->PlaybackState.STATE_BUFFERING;"error"->PlaybackState.STATE_ERROR;else->PlaybackState.STATE_STOPPED}
        session.setPlaybackState(PlaybackState.Builder().setActions(actions).setState(status,video.position,if(video.status=="playing")1f else 0f,SystemClock.elapsedRealtime()).build())
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,video.title).putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,target.name).putString(MediaMetadata.METADATA_KEY_ARTIST,target.name).putLong(MediaMetadata.METADATA_KEY_DURATION,video.duration).putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,artwork).build())
        val signature="${target.id}:${video.volumeMax}"
        if(volumeSignature!=signature) {
            volumeSignature=signature
            volumeProvider=object:VolumeProvider(if(video.volumeMax>0)VolumeProvider.VOLUME_CONTROL_ABSOLUTE else VolumeProvider.VOLUME_CONTROL_FIXED,video.volumeMax,video.volume) {
                override fun onSetVolumeTo(volume:Int){requestedVolume=volume.coerceIn(0,maxVolume);command("volume",JSONObject().put("volume",requestedVolume))}
                override fun onAdjustVolume(direction:Int){if(direction==android.media.AudioManager.ADJUST_RAISE||direction==android.media.AudioManager.ADJUST_LOWER)onSetVolumeTo((requestedVolume ?: state.value.target?.video?.volume ?: currentVolume)+direction)}
            }
            session.setPlaybackToRemote(volumeProvider!!)
        } else volumeProvider?.setCurrentVolume(video.volume)
        session.isActive=video.active
        getSystemService(NotificationManager::class.java).notify(2601,notification(if(video.active)video.title else appText(R.string.player_tv_connected, target.name)))
    }
    private fun notification(title:String):Notification {
        val launch=(packageManager.getLaunchIntentForPackage(packageName) ?: Intent()).putExtra("remoteReleaseId",state.value.target?.video?.releaseId).putExtra("remoteTitle",state.value.target?.video?.title).putExtra("remoteMetadataId",state.value.target?.video?.metadataId)
        val pending=PendingIntent.getActivity(this,26,launch,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session.setSessionActivity(pending)
        val video = state.value.target?.video
        val builder=Notification.Builder(this,"remote-video").setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(state.value.target?.name ?: "MJWatch").setContentIntent(pending).setOngoing(video?.active==true).setVisibility(Notification.VISIBILITY_PUBLIC)
        if (video?.active == true) {
            var buttonCount = 0
            fun addButton(action: String, title: String, icon: Int) {
                val intent = Intent(this, RemotePlaybackService::class.java).setAction(action)
                val transport = PendingIntent.getService(this, 27, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                builder.addAction(Notification.Action.Builder(icon, title, transport).build())
                buttonCount++
            }
            if (video.previousEpisode) addButton("previous", appText(R.string.player_previous_episode), android.R.drawable.ic_media_previous)
            if (video.status == "playing") addButton("pause", appText(R.string.player_pause), android.R.drawable.ic_media_pause)
            else addButton("play", appText(R.string.player_play), android.R.drawable.ic_media_play)
            if (video.nextEpisode) addButton("next", appText(R.string.player_next_episode), android.R.drawable.ic_media_next)
            builder.setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(*IntArray(buttonCount) { it }))
        }
        return builder.build()
    }
    override fun onDestroy() {
        epoch++
        scope.cancel()
        session.release()
        current = null
        mutableArtwork.value = null
        if (activeRequest == connectionRequest) {
            mutable.update { it.copy(connected = false, busy = false, conflict = null) }
        }
        super.onDestroy()
    }
}
