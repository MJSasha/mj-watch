package dev.mjwatch.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val REPOSITORY="MJSasha/mj-watch"
private const val MAX_APK=150L*1024*1024
data class AppUpdate(val versionCode:Long,val versionName:String,val packageName:String,val apkUrl:String,val sha256:String,val size:Long,val releaseUrl:String,val manifest:String)

fun parseUpdate(raw:String,packageName:String,tag:String):AppUpdate {
    require(tag.matches(Regex("test-[1-9][0-9]*")))
    val j=JSONObject(raw)
    require(j.getInt("schemaVersion")==1&&j.getString("channel")=="testing")
    val platform=when(packageName) {"dev.mjwatch.mobile"->"mobile";"dev.mjwatch.tv"->"tv";else->error(appTextOr(R.string.core_unknown_package, "Неизвестный пакет"))}
    val a=j.getJSONObject("packages").getJSONObject(platform)
    val release="https://github.com/$REPOSITORY/releases/tag/$tag"
    val apk="https://github.com/$REPOSITORY/releases/download/$tag/MJWatch-$platform.apk"
    require(j.getString("releaseUrl")==release&&a.getString("url")==apk&&a.getString("packageName")==packageName)
    val size=a.getLong("size");val sha=a.getString("sha256")
    val code=j.getLong("versionCode");val name=j.getString("versionName")
    require(code in 1..Int.MAX_VALUE.toLong()&&name.length in 1..80&&size in 1..MAX_APK&&sha.matches(Regex("[0-9a-f]{64}")))
    return AppUpdate(code,name,packageName,apk,sha,size,release,raw)
}
fun verifyUpdateBytes(file:File,update:AppUpdate) {
    require(file.length()==update.size) {appTextOr(R.string.core_incomplete_update_file, "Неполный файл обновления")}
    val digest=MessageDigest.getInstance("SHA-256")
    file.inputStream().use {input->val buffer=ByteArray(32768);while(true) {val n=input.read(buffer);if(n<0) break;digest.update(buffer,0,n)}}
    val actual=digest.digest().joinToString("") {"%02x".format(it)}
    require(MessageDigest.isEqual(actual.toByteArray(),update.sha256.toByteArray())) {appTextOr(R.string.core_the_apk_checksum_does_not_match, "Контрольная сумма APK не совпала")}
}

/** Independent client: never uses Jackett/TorrServer credentials, cookies or their HTTP policy. */
class GitHubUpdates(client:OkHttpClient=OkHttpClient()) {
    private val http=client.newBuilder().followRedirects(false).followSslRedirects(false).connectTimeout(10,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).callTimeout(0,TimeUnit.SECONDS).build()
    private fun safeUrl(raw:String):HttpUrl=raw.toHttpUrl().also {
        require(it.scheme=="https"&&it.port==443&&it.username.isEmpty()&&it.password.isEmpty()&&it.fragment==null&&it.host in setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")) {appTextOr(R.string.core_unsafe_update_address, "Небезопасный адрес обновления")}
    }
    private suspend fun fetch(raw:String,limit:Long,file:File?=null,progress:(Long)->Unit={}):ByteArray {
        var url=safeUrl(raw)
        repeat(5) {
            val result=suspendCancellableCoroutine<Pair<String?,ByteArray>> {c->
                val call=http.newCall(Request.Builder().url(url).header("User-Agent","MJWatch-Updater/1").header("Accept","application/vnd.github+json, application/octet-stream").build())
                c.invokeOnCancellation {call.cancel()}
                call.enqueue(object:Callback {
                    override fun onFailure(call:Call,e:IOException) {if(c.isActive) c.resumeWithException(IOException(appTextOr(R.string.core_could_not_download_the_update_check_your, "Не удалось загрузить обновление. Проверьте интернет и повторите")))}
                    override fun onResponse(call:Call,response:Response) {
                        try {response.use {r->
                            if(r.code in 300..399) {
                                val location=r.header("Location") ?: error(appTextOr(R.string.core_redirect_target_is_empty, "Пустой redirect"))
                                val next=r.request.url.resolve(location) ?: error(appTextOr(R.string.core_invalid_redirect, "Некорректный redirect"))
                                safeUrl(next.toString())
                                if(c.isActive) c.resume(next.toString() to ByteArray(0));return
                            }
                            if(!r.isSuccessful) throw HttpFailure(r.code)
                            val body=r.body ?: error(appTextOr(R.string.core_empty_update_response, "Пустой ответ обновления"))
                            require(body.contentLength()<=limit) {appTextOr(R.string.core_the_update_exceeds_the_size_limit, "Обновление превышает лимит")}
                            val bytes=if(file==null) java.io.ByteArrayOutputStream() else null
                            (file?.outputStream() ?: bytes!!).use {out->body.byteStream().use {input->
                                val buffer=ByteArray(32768);var total=0L
                                while(c.isActive) {val n=input.read(buffer);if(n<0) break;total+=n;require(total<=limit);out.write(buffer,0,n);progress(total)}
                            }}
                            if(c.isActive) c.resume(null to (bytes?.toByteArray() ?: ByteArray(0)))
                        }} catch(e:Exception) {if(c.isActive) c.resumeWithException(e)}
                    }
                })
            }
            if(result.first==null) return result.second
            url=safeUrl(result.first!!)
        }
        error(appTextOr(R.string.core_too_many_redirects, "Слишком много перенаправлений"))
    }
    suspend fun latest(packageName:String):AppUpdate?=withTimeout(60_000) {
        val raw=String(fetch("https://github.com/$REPOSITORY/releases/latest/download/update.json",65536))
        val tag=JSONObject(raw).getString("releaseUrl").substringAfterLast('/')
        parseUpdate(raw,packageName,tag)
    }
    suspend fun download(update:AppUpdate,file:File,progress:(Long)->Unit) = withTimeout(300_000) {
        fetch(update.apkUrl,update.size,file,progress)
        withContext(Dispatchers.IO) {verifyUpdateBytes(file,update)}
    }
}

@Suppress("DEPRECATION")
fun verifyUpdatePackage(context:Context,file:File,update:AppUpdate) {
    val pm=context.packageManager
    val flags=if(Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed=pm.getPackageInfo(context.packageName,flags)
    val candidate=pm.getPackageArchiveInfo(file.absolutePath,flags) ?: error(appTextOr(R.string.core_the_apk_could_not_be_read, "Не удалось прочитать APK"))
    fun version(p:android.content.pm.PackageInfo)=if(Build.VERSION.SDK_INT>=28) p.longVersionCode else p.versionCode.toLong()
    fun signatures(p:android.content.pm.PackageInfo):Set<String> {
        val certs=if(Build.VERSION.SDK_INT>=28) p.signingInfo?.apkContentsSigners else p.signatures
        return certs.orEmpty().map {MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") {b->"%02x".format(b)}}.toSet()
    }
    require(candidate.packageName==context.packageName&&candidate.packageName==update.packageName) {appTextOr(R.string.core_the_apk_is_for_a_different_app, "APK предназначен для другого приложения")}
    require(version(candidate)==update.versionCode&&version(candidate)>version(installed)&&candidate.versionName==update.versionName) {appTextOr(R.string.core_the_apk_version_does_not_match_the, "Версия APK не соответствует обновлению")}
    val certs=signatures(installed)
    require(certs.isNotEmpty()&&certs==signatures(candidate)) {appTextOr(R.string.core_the_apk_signature_does_not_match_the, "Подпись APK отличается от установленного приложения")}
}
internal const val UPDATE_PREFS = "updates"
internal val updateWork = Mutex()

@Suppress("DEPRECATION")
internal fun android.content.pm.PackageInfo.appVersionCode(): Long =
    if(Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

private fun updateDirectory(context: Context) = File(context.cacheDir, "updates")

private val cachedApkName = Regex("update-([0-9]+)-[0-9a-f]{64}\\.apk")

internal fun removeInstalledUpdateApks(directory: File, installedVersion: Long) {
    directory.listFiles()?.forEach { file ->
        val version = cachedApkName.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
        if (file.isFile && version != null && version <= installedVersion) file.delete()
    }
}

class UpdateInstalledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                @Suppress("DEPRECATION")
                val installedVersion = context.packageManager.getPackageInfo(context.packageName, 0).appVersionCode()
                removeInstalledUpdateApks(updateDirectory(context), installedVersion)
            } finally {
                pending.finish()
            }
        }
    }
}

internal fun updateFile(context: Context, update: AppUpdate): File =
    File(updateDirectory(context), "update-${update.versionCode}-${update.sha256}.apk")

internal fun cachedUpdateFile(context: Context, update: AppUpdate): File? =
    updateFile(context, update).takeIf { it.isFile && it.length() == update.size }

// Call with updateWork held. Only publish a file after checksum and APK signature verification.
internal suspend fun downloadUpdate(
    context: Context, source: GitHubUpdates, update: AppUpdate, progress: (Long) -> Unit = {}
): File = withContext(Dispatchers.IO) {
    val apk = updateFile(context, update)
    val directory = requireNotNull(apk.parentFile)
    directory.mkdirs()
    directory.listFiles { file -> file.name.startsWith("download-") && file.extension == "part" }
        ?.forEach { it.delete() }
    val part = File.createTempFile("download-", ".part", directory)
    try {
        source.download(update, part, progress)
        verifyUpdatePackage(context, part, update)
        ensureActive()
        check(part.renameTo(apk)) { appTextOr(R.string.core_the_apk_could_not_be_saved, "Не удалось сохранить APK") }
        directory.listFiles { file -> file != apk && file.name.startsWith("update") && file.extension == "apk" }
            ?.forEach { it.delete() }
        apk
    } finally {
        part.delete()
    }
}

data class UpdateState(val automatic:Boolean=true,val checking:Boolean=false,val available:AppUpdate?=null,val downloading:Boolean=false,val downloaded:Long=0,val ready:File?=null,val message:String="",val promptInstall:Boolean=false,val startedInSettings:Boolean=false)
class UpdateManager(private val context:Context,private val scope:CoroutineScope) {
    private val prefs=context.getSharedPreferences(UPDATE_PREFS,Context.MODE_PRIVATE)
    private val source=GitHubUpdates()
    private var job:Job?=null
    private val mutable=MutableStateFlow(UpdateState(automatic=prefs.getBoolean("automatic",true)))
    val state=mutable.asStateFlow()
    @Suppress("DEPRECATION") val installed=context.packageManager.getPackageInfo(context.packageName,0)
    val versionCode=installed.appVersionCode()
    val versionName=installed.versionName ?: versionCode.toString()
    init {
        refreshCached()
        scope.launch(Dispatchers.IO) {
            removeInstalledUpdateApks(updateDirectory(context), versionCode)
        }
    }
    private fun readCachedUpdate(): AppUpdate? = runCatching {
        prefs.getString("manifest", null)?.let { raw ->
            val tag = JSONObject(raw).getString("releaseUrl").substringAfterLast('/')
            parseUpdate(raw, context.packageName, tag).takeIf { it.versionCode > versionCode }
        }
    }.getOrNull()

    suspend fun cachedDownloadBytes(): Long = withContext(Dispatchers.IO) {
        updateDirectory(context).listFiles().orEmpty().sumOf { it.length() }
    }

    suspend fun clearCachedDownloads(): Boolean = withContext(Dispatchers.IO) {
        if (!updateWork.tryLock()) return@withContext false
        try {
            if (state.value.downloading || state.value.checking) return@withContext false
            val directory = updateDirectory(context)
            val deleted = !directory.exists() || directory.deleteRecursively()
            refreshCached()
            if (!deleted) {
                throw IOException(appTextOr(R.string.core_the_update_files_could_not_be_deleted, "Не удалось удалить файлы обновления"))
            }
            BackgroundUpdateJob.dismissReadyNotification(context)
            true
        } finally {
            updateWork.unlock()
        }
    }

    fun refreshCached() {
        if(state.value.downloading || state.value.checking) return
        val update = readCachedUpdate()
        val file = update?.let { cachedUpdateFile(context, it) }
        mutable.update {
            val sameFile = file != null && it.ready == file
            it.copy(available=update, ready=file, promptInstall=sameFile && it.promptInstall,
                message=if(it.available == update && it.ready == file) it.message else "")
        }
    }
    fun automatic(enabled:Boolean) {
        prefs.edit().putBoolean("automatic",enabled).apply()
        mutable.update {it.copy(automatic=enabled)}
        BackgroundUpdateJob.schedule(context, enabled)
    }
    fun onResume() {
        refreshCached()
        BackgroundUpdateJob.schedule(context, state.value.automatic)
        check(automatic=true)
    }
    fun claimDailyOffer(version: Long): Boolean = synchronized(prefs) {
        val current = state.value
        if (!current.automatic || current.checking || current.downloading ||
            current.available?.versionCode != version || version <= versionCode
        ) return@synchronized false

        val now = System.currentTimeMillis()
        val lastOffer = prefs.getLong("lastDailyOffer", 0)
        if (lastOffer != 0L && now - lastOffer < 24 * 60 * 60 * 1000L) return@synchronized false
        prefs.edit().putLong("lastDailyOffer", now).commit()
    }
    fun check(automatic:Boolean=false) {
        if(state.value.checking||state.value.downloading) return
        if(automatic&&(!state.value.automatic||updateWork.isLocked||System.currentTimeMillis()-prefs.getLong("lastAttempt",0)<900_000)) return
        prefs.edit().putLong("lastAttempt",System.currentTimeMillis()).apply()
        mutable.update {it.copy(checking=true,message="")}
        job=scope.launch {try {
            updateWork.withLock {
                val found=source.latest(context.packageName)?.takeIf {it.versionCode>versionCode}
                prefs.edit().putString("manifest",found?.manifest).apply()
                val file = found?.let { cachedUpdateFile(context, it) }
                mutable.update {it.copy(checking=false,available=found,ready=file,
                    promptInstall=file != null && file == it.ready && it.promptInstall,
                    message=if(found==null) appTextOr(R.string.core_no_updates_available, "Обновлений нет") else appTextOr(R.string.core_update_check_complete, "Проверка завершена"))}
            }
        } catch(e:TimeoutCancellationException) {
            Diagnostics.get(context).failure(Diagnostics.Event.UPDATE_CHECK,e)
            mutable.update {it.copy(checking=false,message=appTextOr(R.string.core_the_update_check_timed_out_check_your, "Проверка обновления заняла слишком много времени. Проверьте интернет и повторите"))}
        }
        catch(e:CancellationException) {mutable.update {it.copy(checking=false)};throw e}
        catch(e:Exception) {
            Diagnostics.get(context).failure(Diagnostics.Event.UPDATE_CHECK,e)
            mutable.update {it.copy(checking=false,message=if(e is HttpFailure) appTextOr(R.string.core_could_not_check_for_updates_http_open, "Не удалось проверить обновление: HTTP ${e.status}. Откройте GitHub Releases или повторите позже", e.status) else appTextOr(R.string.core_could_not_check_for_updates_check_your, "Не удалось проверить обновление. Проверьте интернет или откройте GitHub Releases"))}
        }}
    }
    fun cancel() {job?.cancel();mutable.update {it.copy(message=appTextOr(R.string.core_download_canceled, "Загрузка отменена"))}}
    fun dismissInstall() { mutable.update { it.copy(promptInstall = false) } }

    fun download(fromSettings: Boolean = false) {
        val requested=state.value.available ?: return
        if(state.value.downloading||state.value.checking) return
        mutable.update {it.copy(downloading=true,downloaded=0,ready=null,promptInstall=false,message="",startedInSettings=fromSettings)}
        job=scope.launch {
            try {
                val (update, apk) = updateWork.withLock {
                    val newer = readCachedUpdate()?.takeIf { it.versionCode > requested.versionCode }
                    val update = newer ?: requested
                    mutable.update {it.copy(available=update)}
                    val file = newer?.let { cachedUpdateFile(context, it) }
                        ?: downloadUpdate(context, source, update) {bytes->mutable.update {it.copy(downloaded=bytes)}}
                    prefs.edit().putString("manifest",update.manifest).apply()
                    update to file
                }
                mutable.update {it.copy(downloading=false,available=update,ready=apk,promptInstall=true,message=appTextOr(R.string.core_apk_verified_confirm_the_installation_in_android, "APK проверен. Подтвердите установку в Android"))}
            } catch(e:TimeoutCancellationException) {
                Diagnostics.get(context).failure(Diagnostics.Event.UPDATE_DOWNLOAD,e)
                mutable.update {it.copy(message=appTextOr(R.string.core_the_download_timed_out_try_again_later, "Загрузка заняла слишком много времени. Повторите позже"))}
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {
                Diagnostics.get(context).failure(Diagnostics.Event.UPDATE_DOWNLOAD,e)
                mutable.update {it.copy(downloading=false,message=if(e is IllegalArgumentException||e is IllegalStateException) e.message?.take(150) ?: appTextOr(R.string.core_the_apk_failed_verification, "APK не прошёл проверку") else appTextOr(R.string.core_download_failed_try_again_later, "Загрузка не удалась. Повторите позже"))}
            }
            finally {mutable.update {it.copy(downloading=false)}}
        }
    }
    fun readyFile():File? {
        val update=state.value.available ?: return null
        val file=state.value.ready ?: return null
        return runCatching {verifyUpdateBytes(file,update);verifyUpdatePackage(context,file,update);file}.getOrNull()
    }
}
