package dev.mjwatch.core

import org.json.JSONObject

data class ManagedUser(val id:String,val name:String,val role:String,val blocked:Boolean) {
    val roleLabel get()=if(role=="admin")appTextOr(R.string.core_administrator, "Администратор") else appTextOr(R.string.core_user, "Пользователь")
}
data class ManagedDevice(val id:String,val name:String,val lastSeen:Long,val revoked:Boolean,val type:String="unknown",val remoteVideo:Boolean=false,val available:Boolean=false,val appVersionName:String="",val appVersionCode:Long=0,val remotePlaybackActive:Boolean=false) {
    val typeLabel get()=when(type){"tv"->appTextOr(R.string.core_tv, "Телевизор");"tablet"->appTextOr(R.string.core_tablet, "Планшет");"phone"->appTextOr(R.string.core_phone, "Телефон");"web"->appTextOr(R.string.core_web_browser, "Веб-браузер");else->appTextOr(R.string.core_device, "Устройство")}
    val shortId get()=id.take(6)
}
data class UserInvitation(val userId:String,val token:String,val expiresAt:Long)
fun managedUsers(json:JSONObject):List<ManagedUser> {
    val rows=json.getJSONArray("users")
    return (0 until rows.length()).map {rows.getJSONObject(it).let {v->ManagedUser(v.getString("id"),v.getString("name"),v.getString("role"),v.getBoolean("blocked"))}}
}
fun managedDevices(json:JSONObject):List<ManagedDevice> {
    val rows=json.getJSONArray("devices")
    return (0 until rows.length()).map { index ->
        val v = rows.getJSONObject(index)
        ManagedDevice(v.getString("id"), v.getString("name"), v.optLong("lastSeen"),
            v.optBoolean("revoked"), v.optString("type", "unknown"), v.optBoolean("remoteVideo"),
            v.optBoolean("available"), v.optString("appVersionName"), v.optLong("appVersionCode"), v.optBoolean("remotePlaybackActive"))
    }
}
fun isLastAdmin(user:ManagedUser,users:List<ManagedUser>)=user.role=="admin"&&!user.blocked&&users.count {it.role=="admin"&&!it.blocked}<=1
fun validManagedUserName(name:String)=name.trim().isNotEmpty()&&name.trim().toByteArray(Charsets.UTF_8).size<=100

fun validDeviceName(value:String):Boolean {val name=value.trim();return name.codePointCount(0,name.length) in 1..32&&name.codePoints().noneMatch {Character.isISOControl(it)}}

class DeviceProfileReporter {
    private data class Report(
        val scope: String,
        val url: String,
        val deviceId: String,
        val serverEpoch: String,
        val serverVersion: String,
        val profile: String,
    )

    private var acknowledged: Report? = null

    // Called from the serialized sync loop.
    suspend fun report(config: Config, me: JSONObject, profile: JSONObject, send: suspend () -> Unit) {
        val report = Report(config.scope, config.managedUrl, me.optString("deviceId", ""),
            me.optString("serverEpoch", ""), me.optString("serverVersion", ""), profile.toString())
        if (report == acknowledged) return
        acknowledged = null
        send()
        if (report.deviceId.isNotBlank() && report.serverEpoch.isNotBlank()) acknowledged = report
    }
}
