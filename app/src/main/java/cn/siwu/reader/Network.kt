package cn.siwu.reader

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class Vault(ctx:Context) {
    private val prefs = ctx.getSharedPreferences("vault",Context.MODE_PRIVATE)
    private fun cipher(write:Boolean, iv:ByteArray?=null):Cipher = synchronized(Vault::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey("siwu",null) ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder("siwu",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (write) init(Cipher.ENCRYPT_MODE,key) else init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,iv))
        }
    }
    fun put(k:String, j:JSONObject?) {
        val data = j?.let { cipher(true).run {
            updateAAD(k.toByteArray())
            Base64.encodeToString(iv+doFinal(j.toString().toByteArray()),Base64.NO_WRAP)
        } }
        check(prefs.edit().putString(k,data).commit())
    }
    fun get(k:String):JSONObject? = prefs.getString(k,null)?.let {
        val data = Base64.decode(it,Base64.NO_WRAP)
        cipher(false,data.copyOf(12)).run {
            updateAAD(k.toByteArray())
            JSONObject(String(doFinal(data,12,data.size-12)))
        }
    }
}
class Failure(val code:Int):IOException(when(code){
    401 -> "登录已失效，请重新登录"
    403 -> "账号无访问权限"
    404 -> "服务器找不到资源"
    else -> "请求失败（$code）"
})
fun connect(url:String,method:String,auth:String?,body:JSONObject?=null,headers:Map<String,String> = emptyMap()) =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout=6000
        readTimeout=18000
        requestMethod=method
        instanceFollowRedirects=false
        useCaches=false
        setRequestProperty("Accept-Encoding","identity")
        if(auth!=null) setRequestProperty("Authorization",auth)
        headers.forEach { (k,v)->setRequestProperty(k,v) }
        if(body!=null) {
            doOutput=true
            setRequestProperty("Content-Type","application/json")
            outputStream.use { it.write(body.toString().toByteArray()) }
        }
    }
fun HttpURLConnection.json():JSONObject {
    if(responseCode !in 200..299) throw Failure(responseCode)
    return JSONObject(inputStream.bufferedReader().use { it.readText() }.ifBlank { "{}" })
}
class Api(private val vault:Vault, val account:String) {
    companion object {
        fun login(vault:Vault, host:String,user:String,password:String):String {
            val root=endpoint(host,BuildConfig.DEBUG)+"/api/v1"
            val id=(root+"\n"+user.trim()).digest()
            val auth=connect("$root/auth/login","POST",null,JSONObject().put("username",user.trim()).put("password",password))
            val tokens=try { auth.json() } finally { auth.disconnect() }
            require(tokens.getString("accessToken").isNotBlank())
            vault.put(id,JSONObject().put("root",root).put("user",user.trim())
                .put("accessToken",tokens.getString("accessToken")).put("refreshToken",tokens.getString("refreshToken")))
            return id
        }
    }
    fun <T> call(path:String, body:JSONObject?=null, headers:Map<String,String> = emptyMap(), use:(HttpURLConnection)->T):T {
        repeat(2) { attempt ->
            val s=vault.get(account) ?: throw Failure(401)
            val root=s.getString("root")
            val token=s.getString("accessToken")
            val conn=connect(root+path,if(body==null)"GET" else "POST","Bearer $token",body,headers)
            try {
                if(conn.responseCode!=401 || attempt==1) {
                    if(conn.responseCode !in 200..299) throw Failure(conn.responseCode)
                    return use(conn)
                }
            } finally { conn.disconnect() }
            synchronized(Api::class.java) {
                val current=vault.get(account) ?: throw Failure(401)
                if(current.str("accessToken")==token) {
                    val refresh=connect("$root/auth/refresh","POST",null,JSONObject().put("refreshToken",current.getString("refreshToken")))
                    val next=try { refresh.json() } finally { refresh.disconnect() }
                    current.put("accessToken",next.getString("accessToken"))
                    if(next.str("refreshToken").isNotBlank()) current.put("refreshToken",next.getString("refreshToken"))
                    vault.put(account,current)
                }
            }
        }
        throw Failure(401)
    }
    fun books():List<Book> {
        val all=mutableListOf<Book>()
        var n=0
        do {
            val data=call("/books/page?page=$n&size=40"){ it.json() }
            val page=data.getJSONObject("page")
            check(page.getInt("number")==n && n<10000)
            all+=data.getJSONArray("content").objects().map(::Book)
            n++
        } while(n<page.getInt("totalPages"))
        check(all.distinctBy { it.id }.size==all.size)
        return all
    }
    fun detail(id:Long)=call("/books/$id"){Book(it.json())}
}
