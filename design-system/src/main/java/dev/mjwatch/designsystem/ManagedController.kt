@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.mjwatch.designsystem
import dev.mjwatch.core.*
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import kotlinx.coroutines.channels.Channel
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

enum class ServerMoveStatus { CHECKING, RETRY, CONNECTED }

data class ManagedState(val statusCheckedAt:Long=0,val scope:String="",val busy:Boolean=false,val message:String="",val syncMessage:String="",val me:JSONObject?=null,val data:JSONObject?=null,val pairing:JSONObject?=null,val pairingSetup:ManagedTvSetup?=null,val pending:List<OutboxEntry> = emptyList(),val syncedAt:Long=0,val moveStatus:ServerMoveStatus?=null,val reauthRequired:Boolean=false,val syncFailed:Boolean=false)
class ManagedController(private val context:android.content.Context,private val scope:CoroutineScope,private val settings:Settings,private val secrets:SecretStore,private val db:WatchDatabase,private val updates:UpdateManager,private val accountLogin:()->AccountLogin?,private val config:()->Config) {
 private val mutable=MutableStateFlow(ManagedState());val state=mutable.asStateFlow()
 val accounts = settings.accounts.stateIn(scope, SharingStarted.Eagerly, emptyList())
 private val signIns = MutableSharedFlow<Unit>()
 val signedIn = signIns.asSharedFlow()
 val users=UsersController(scope,secrets,config)
 val qr=TvQrController(scope,secrets,config,this)
 fun storePreferences(c:Config){val prefs=context.getSharedPreferences("playback-preferences",0);val row=JSONObject().put("quality",prefs.getString("quality","Все")).put("audioLanguage",prefs.getString("audio-language",null)).put("subtitleLanguage",if(prefs.getBoolean("subtitles-off",false))"off" else prefs.getString("subtitle-language",null));context.getSharedPreferences("profile-playback-preferences",0).edit().putString(c.scope.ifBlank { c.profileKey },row.toString()).apply()}
 private suspend fun restorePreferences(c: Config) {
    val server = if (c.historyEnabled) db.syncDao().entity(c.scope, "preferences", "profile")
        ?.takeUnless { it.deleted }?.json else null
    val saved = server ?: context.getSharedPreferences("profile-playback-preferences", 0)
        .getString(c.scope.ifBlank { c.profileKey }, null)
    if (saved == null && !c.historyEnabled) return

    val value = JSONObject(saved ?: "{}")
    // Auto omits subtitleLanguage. Only a new managed profile defaults to Off.
    val subtitles = if (saved == null) "off" else value.optString("subtitleLanguage")
    context.getSharedPreferences("playback-preferences", 0).edit()
        .putString("quality", value.optString("quality", "Все"))
        .putString("audio-language", value.optString("audioLanguage").takeIf { it.isNotBlank() && it != "null" })
        .putString("subtitle-language", subtitles.takeIf { it.isNotBlank() && it != "null" && it != "off" })
        .putBoolean("subtitles-off", subtitles == "off")
        .apply()
 }
 private val syncMutex=Mutex()
 private val ratings=TitleRatings(context)
 private val deviceProfileReporter = DeviceProfileReporter()
 private var syncJob:Job?=null;private var observer:Job?=null
 init {scope.launch {var previous:Config?=null;settings.config.distinctUntilChangedBy { it.connectionKey }.collectLatest {c->if(previous?.profileKey!=c.profileKey){previous?.let{storePreferences(it)};restorePreferences(c)};if(previous?.scope!=c.scope||previous?.managedUrl!=c.managedUrl)qr.cancelPhone();val moved=previous?.scope==c.scope&&previous?.managedUrl!=c.managedUrl
   val old=mutable.value
   val reauth=old.reauthRequired&&previous?.scope==c.scope&&previous?.managedUrl==c.managedUrl
   previous=c;users.reset(c.scope);syncJob?.cancel();observer?.cancel()
   mutable.value=ManagedState(scope=c.scope,me=old.me.takeIf {moved||reauth},moveStatus=old.moveStatus.takeIf {moved},reauthRequired=reauth)
   if(c.historyEnabled) {
   observer=launch {db.syncDao().observePending(c.scope).collect {rows->if(config().scope==c.scope)mutable.update {it.copy(pending=rows)}}}
   syncJob=launch(Dispatchers.IO) {
    val connection = api(c)
    val wake=Channel<Unit>(Channel.CONFLATED)
    val connectivity=context.getSystemService(ConnectivityManager::class.java)
    val callback=object:ConnectivityManager.NetworkCallback(){
     private var ready:Network?=null
     override fun onLost(network:Network){if(ready==network)ready=null}
     override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){
      // Reachability is only a wake-up hint: local/VPN servers need no public-internet validation.
      if(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)&&ready!=network){ready=network;wake.trySend(Unit)}
     }
    }
    var registered=false
    try {
     try {connectivity.registerDefaultNetworkCallback(callback);registered=true}catch(_:RuntimeException){}
     var failures=0
     while(isActive) {
      val success = sync(c, connection)
      // The initial network callback often arrives while the first sync is running.
      if (success) wake.tryReceive()
      failures=if(success)0 else (failures+1).coerceAtMost(4)
      val pause=syncPauseMillis(failures)
      withTimeoutOrNull(pause+kotlin.random.Random.nextLong(0,3001)){wake.receive()}
     }
    }finally {if(registered)runCatching{connectivity.unregisterNetworkCallback(callback)};wake.close()}
   }
 }}}}
 private fun api(c:Config=config())=ManagedApi(c,secrets)
 internal fun requireReauth(error:ManagedSessionExpired) {
  val current=config()
  if(current.historyEnabled&&current.scope==error.scope&&current.managedUrl==error.url) mutable.update {
   if(it.scope==error.scope) it.copy(reauthRequired=true,syncMessage=safeError(error)) else it
  }
 }
 fun run(action:suspend ()->Unit) {
  if(state.value.busy)return
  mutable.update {it.copy(busy=true,message="")}
  scope.launch {
   try {withContext(Dispatchers.IO){action()}}
   catch(e:CancellationException){throw e}
   catch(e:Exception){
    Diagnostics.get(context).failure(Diagnostics.Event.SERVER_ACTION,e)
    if(e is ManagedSessionExpired) requireReauth(e)
    else mutable.update {it.copy(message=safeError(e))}
   } finally {mutable.update {it.copy(busy=false)}}
  }
 }
 fun login(url:String,name:String,password:String,invite:String="")=run {
  check(!PlaybackActivity.hasActivePlayback()) {appText(R.string.management_stop_playback_before_switching_accounts)}
  val c=config().copy(managedUrl=url.trim(),demo=false,serverId="",userId="")
  val api=api(c);val result=if(invite.isBlank()) api.request("auth/login","POST",JSONObject().put("name",name).put("password",password).put("device",android.os.Build.MODEL)) else api.request("auth/accept-invite","POST",JSONObject().put("invite",invite).put("password",password).put("device",android.os.Build.MODEL))
  connected(c,result)
 }
 suspend fun connected(c:Config,result:JSONObject,expectedServerId:String="",expectedUserId:String="",expectedName:String="",caOverride:String?=null) {
  check(!PlaybackActivity.hasActivePlayback()){ appText(R.string.management_stop_playback_before_changing_the_connection) }
  val api=ManagedApi(c,secrets,caOverride)
  val me=api.request("me",headers=mapOf("Authorization" to "Bearer ${result.getString("accessToken")}"))
  if((expectedServerId.isNotBlank()&&me.getString("serverId")!=expectedServerId)||(expectedUserId.isNotBlank()&&me.getString("userId")!=expectedUserId)||(expectedName.isNotBlank()&&me.getString("name")!=expectedName))throw java.io.IOException(appText(R.string.management_the_phone_confirmed_a_different_account))
  val current=config()
  val login = accountLogin()
  val target = login?.target
  val required = target?.applyTo(current)
   ?: current.takeIf { login==null && state.value.reauthRequired && it.historyEnabled }
  if (required != null) {
   check(me.getString("serverId")==required.serverId && me.getString("userId")==required.userId) {
    appText(R.string.management_sign_in_to_the_same_account)
   }
  }
  val saved=c.copy(serverId=me.getString("serverId"),userId=me.getString("userId"))
  // Snapshot establishes epochs before any local writes; old local history is imported only explicitly.
  val savedApi=ManagedApi(saved,secrets,caOverride)
  savedApi.saveTokens(result)
  if (c.scope.isBlank()) api.clearSession()
  SyncEngine(savedApi,db.syncDao()).connect()
  if(caOverride!=null)secrets.put("ca:${api.base.origin()}",caOverride)
  settings.activateAccount(current, saved, me.optString("name"))
  mutable.update {
   if (it.scope == saved.scope) it.copy(me=me,data=null,message=appText(R.string.management_connection_verified),reauthRequired=false)
   else ManagedState(scope=saved.scope,me=me)
  }
  signIns.emit(Unit)
 }

 /** A saved session must still belong to the chosen server and user before any UI or history changes. */
 suspend fun switchAccount(account: SavedAccount): Boolean = withContext(Dispatchers.IO) {
  val current = config()
  check(!PlaybackActivity.hasActivePlayback()) { appText(R.string.management_stop_playback_before_switching_accounts) }
  check(account in settings.accounts.first() && account.scope != current.scope)
  val next = account.applyTo(current)
  val connection = api(next)
  if (connection.sessionTokens().optString("accessToken").isBlank()) return@withContext false
  val me = try {
   connection.authorized("me")
  } catch (_: ManagedSessionExpired) {
   return@withContext false
  } catch (e: HttpFailure) {
   if (e.status == 401) return@withContext false
   throw e
  }
  ensureActive()
  check(!PlaybackActivity.hasActivePlayback()) { appText(R.string.management_stop_playback_before_switching_accounts) }
  settings.activateAccount(current, next, me.optString("name"))
  true
 }
 fun load(path:String)=run {
  val api=api();val me=api.authorized("me")
  if (config().connectionKey != api.config.connectionKey) throw CancellationException("Account changed")
  val data=api.authorized(path)
  if (config().connectionKey != api.config.connectionKey) throw CancellationException("Account changed")
  mutable.update {it.copy(me=me,data=data,statusCheckedAt=if(path=="admin/status")System.currentTimeMillis() else it.statusCheckedAt)}
 }
 fun action(path:String,method:String,body:JSONObject=JSONObject(),revision:String?=null,reload:String?=null)=run {
  val api=api()
  val data=if(path=="history"&&method=="DELETE") SyncEngine(api,db.syncDao()).clearHistory()
   else api.authorized(path,method,body,revision)
  if (config().connectionKey != api.config.connectionKey) throw CancellationException("Account changed")
  mutable.update {it.copy(data=data,message=appText(R.string.management_operation_confirmed_by_the_server))}
  if (reload != null) {
   val fresh = api.authorized(reload)
   if (config().connectionKey != api.config.connectionKey) throw CancellationException("Account changed")
   mutable.update { it.copy(data = fresh) }
  }
 }
 fun logout(clearCache:Boolean,onComplete:()->Unit={})=run {
  check(!PlaybackActivity.hasActivePlayback()) {appText(R.string.management_stop_playback_before_signing_out)}
  val c = config()
  syncJob?.cancel()
  observer?.cancel()
  val api = api(c)
  try { api.authorized("auth/logout","POST") }
  catch (e: CancellationException) { throw e }
  catch (_: Exception) { /* Local logout must work offline. */ }
  api.clearSession()
  if(clearCache) SyncEngine(api,db.syncDao()).clearCache()
  settings.signOut(c);mutable.value=ManagedState(message=appText(R.string.management_you_signed_out))
  withContext(Dispatchers.Main.immediate) {onComplete()}
 }
 suspend fun record(c:Config,kind:String,key:String,json:JSONObject,operation:String="put") {
  if(!c.historyEnabled||config().scope!=c.scope)return
  try {SyncEngine(api(c),db.syncDao()).enqueue(kind,key,json,operation)}
  catch(e:CancellationException){throw e}
  catch(e:Exception){mutable.update {it.copy(message=safeError(e))}}
 }
 private fun installationId():String {val prefs=context.getSharedPreferences("device-installation",0);return prefs.getString("id",null) ?: java.util.UUID.randomUUID().toString().also {prefs.edit().putString("id",it).commit()}}
 private suspend fun sync(c:Config, connection:ManagedApi? = null):Boolean=syncMutex.withLock {
  if(!c.historyEnabled||settings.config.first().let {it.scope!=c.scope||it.managedUrl!=c.managedUrl})return@withLock false
  try {
   val api = connection ?: api(c)
   val me=api.authorized("me")
   if (accounts.value.firstOrNull { it.scope == c.scope }?.name != me.optString("name")) {
    settings.rememberAccount(c, me.optString("name"))
   }
   val type = when {
    context.packageName.endsWith(".tv") -> "tv"
    context.resources.configuration.smallestScreenWidthDp >= 600 -> "tablet"
    else -> "phone"
   }
   val profile = JSONObject().put("type", type)
   if(me.optBoolean("deviceInstallationIdentity")) profile.put("installationId", installationId())
   if(type != "tv" && me.optBoolean("deviceAppVersion")) {
    profile.put("appVersionName", updates.versionName).put("appVersionCode", updates.versionCode)
   }
   try {
    deviceProfileReporter.report(c, me, profile) { api.authorized("devices/self/profile", "PUT", profile) }
   } catch(e:CancellationException) { throw e }
   catch(e:ServerMove) { throw e }
   catch(e:ManagedSessionExpired) { throw e }
   catch(_:Exception) {} // Profile registration is retried on the next sync.
   val engine=SyncEngine(api,db.syncDao())
   engine.sync(me)
   if(settings.config.first().let {it.scope!=c.scope||it.managedUrl!=c.managedUrl})return@withLock false
   if(me.optBoolean("titleRatings")&&ratings.importLegacy(c,engine)) {
    engine.sync(me)
    if(settings.config.first().let {it.scope!=c.scope||it.managedUrl!=c.managedUrl})return@withLock false
   }
   restorePreferences(c)
   mutable.update {it.copy(me=me,syncedAt=System.currentTimeMillis(),syncFailed=false,syncMessage=if(it.pending.any {p->p.conflict.isNotBlank()}) appText(R.string.management_conflict_detected) else if(it.pending.isEmpty()) appText(R.string.management_synced) else appText(R.string.management_saved_on_this_device),moveStatus=it.moveStatus?.let {ServerMoveStatus.CONNECTED},reauthRequired=false)}
   true
  } catch(e:ServerMove) {
   mutable.update {it.copy(moveStatus=ServerMoveStatus.CHECKING,syncedAt=0,syncFailed=false,syncMessage="")}
   try {api(c).followMove(e,settings)}
   catch(cancelled:CancellationException){throw cancelled}
   catch(_:Exception){mutable.update {it.copy(moveStatus=ServerMoveStatus.RETRY)}}
   false
  } catch(e:CancellationException){throw e}
  catch(e:Exception){
   if(e is ManagedSessionExpired) requireReauth(e)
   else if(mutable.value.scope==c.scope)mutable.update {
    it.copy(syncFailed=true,syncMessage=safeError(e),moveStatus=if(it.moveStatus==ServerMoveStatus.CHECKING)ServerMoveStatus.RETRY else it.moveStatus)
   }
   false
  }
 }
 private fun deleteBackupDocument(uri:Uri):Boolean =
  runCatching {DocumentsContract.deleteDocument(context.contentResolver,uri)}.getOrDefault(false)
 fun downloadBackup(id:String,password:String,expectedSize:Long,uri:Uri) {
  if(state.value.busy) {
   scope.launch(Dispatchers.IO) {
    val deleted=deleteBackupDocument(uri)
    mutable.update {it.copy(message=if(deleted) appText(R.string.management_wait_for_the_operation_to_finish) else appText(R.string.management_the_download_did_not_start_delete))}
   }
   return
  }
  run {
   try {
    val out=context.contentResolver.openOutputStream(uri,"wt") ?: throw IOException(appText(R.string.management_could_not_open_the_backup_file))
    out.use {api().downloadBackup(id,password,expectedSize,it)}
   } catch(e:Exception) {
    val deleted=deleteBackupDocument(uri)
    if(e is CancellationException||deleted) throw e
    throw IOException(appText(R.string.management_delete_the_incomplete_backup_file, (safeError(e)).toString()),e)
   }
   mutable.update {it.copy(message=appText(R.string.management_encrypted_archive_downloaded))}
  }
 }
 fun syncNow()=run {sync(config())}
 fun resolve(p:OutboxEntry,useLocal:Boolean)=run {SyncEngine(api(),db.syncDao()).resolve(p,useLocal);sync(config())}
 fun importLegacy()=run {val c=config();require(c.historyEnabled);val engine=SyncEngine(api(c),db.syncDao());db.dao().library().first().filter {it.openedAt>0}.forEach {engine.enqueue("opening",it.id,it.syncJson())};db.dao().library().first().filter {it.bookmarked}.forEach {engine.enqueue("favorite",it.id,it.syncJson())};db.dao().progress().first().forEach {engine.enqueue("progress",it.key,it.syncJson())};engine.sync();mutable.update {it.copy(message=appText(R.string.management_import_complete))}}
 private var pairingJob:Job?=null
 private var pairingGeneration=0
 fun importTvSetup(uri:android.net.Uri) {
  if(state.value.busy)return
  cancelPairing()
  val generation=pairingGeneration
  mutable.update {it.copy(busy=true,message="",pairingSetup=null)}
  pairingJob=scope.launch(Dispatchers.IO) {try {
  val raw=context.contentResolver.openInputStream(uri)?.use {input->
   val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(4096)
   while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=65536){appText(R.string.management_file_is_too_large)};out.write(buffer,0,n)}
   out.toString("UTF-8")
  } ?: error(appText(R.string.management_could_not_open_the_settings_file))
  val setup=try{decodeManagedTvSetup(raw)}catch(e:Exception){throw java.io.IOException(appText(R.string.management_tv_settings_file_not_recognized_save))}
  ensureActive()
  mutable.update {it.copy(pairingSetup=setup)}
  }catch(e:CancellationException){throw e}
  catch(e:Exception){if(generation==pairingGeneration)mutable.update {it.copy(message=safeError(e))}}
  finally {if(generation==pairingGeneration)mutable.update {it.copy(busy=false)}}}
 }
 fun dismissTvSetup(){mutable.update {it.copy(pairingSetup=null)}}
 fun confirmTvSetup() {
  val setup=state.value.pairingSetup ?: return
  secrets.put("ca:${endpoint(setup.url).origin()}",setup.ca)
  dismissTvSetup();startPairing(setup.url)
 }
 fun exportTvSetup(uri:android.net.Uri)=run {
  val c=config();require(c.historyEnabled)
  val raw=encodeManagedTvSetup(c.managedUrl,secrets.get("ca:${endpoint(c.managedUrl).origin()}"))
  context.contentResolver.openOutputStream(uri)?.use {it.write(raw.toByteArray(Charsets.UTF_8))} ?: error(appText(R.string.management_could_not_save_the_file))
  mutable.update {it.copy(message=appText(R.string.management_tv_settings_saved_transfer_the_file))}
 }
 fun startPairing(url:String,expectedServerId:String="",expectedUserId:String="",expectedName:String="") {
  if(state.value.busy)return
  cancelPairing()
  val generation=pairingGeneration
  mutable.update {it.copy(busy=true,message="",pairing=null)}
  pairingJob=scope.launch(Dispatchers.IO) {
   try {
    check(!PlaybackActivity.hasActivePlayback()) {appText(R.string.management_stop_playback_before_changing_the_connection)}
    val c=config().copy(managedUrl=url.trim(),demo=false,serverId="",userId="")
    val api=api(c)
    val result=api.request("pairing","POST",JSONObject().put("device",android.os.Build.MODEL))
    mutable.update {it.copy(pairing=result,busy=false)}
    val expires=android.os.SystemClock.elapsedRealtime()+result.getInt("expiresIn")*1000L
    while(isActive&&android.os.SystemClock.elapsedRealtime()<expires) {
     delay(minOf(3000L,(expires-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1)))
     if(android.os.SystemClock.elapsedRealtime()>=expires)break
     val response=api.request("pairing/${result.getString("id")}",headers=mapOf("X-Pairing-Secret" to result.getString("pollSecret")))
     if(response.has("accessToken")) {
      mutable.update {it.copy(busy=true)}
      connected(c,response,expectedServerId,expectedUserId,expectedName)
      return@launch
     }
    }
    mutable.update {it.copy(message=appText(R.string.management_the_code_expired_get_a_new))}
   }catch(e:CancellationException){throw e}
   catch(e:Exception){if(generation==pairingGeneration)mutable.update {it.copy(message=if(e.message?.contains("TLS")==true) appText(R.string.management_could_not_verify_the_server_certificate) else safeError(e))}}
   finally {if(generation==pairingGeneration)mutable.update {it.copy(pairing=null,busy=false)}}
  }
 }
 fun cancelPairing(clearMessage:Boolean=false){pairingGeneration++;pairingJob?.cancel();pairingJob=null;mutable.update {it.copy(pairing=null,busy=false,message=if(clearMessage)"" else it.message)}}
}
