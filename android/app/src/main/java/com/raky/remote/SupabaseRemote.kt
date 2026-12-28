package com.raky.remote
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val PROJECT_URL="https://wgtckgkblzkafifdyqng.supabase.co"
private const val PUBLISHABLE_KEY="sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs"

class SecureTokenStore(context:Context) {
 private val prefs=context.getSharedPreferences("raky_remote_secure",Context.MODE_PRIVATE)
 private val alias="raky_remote_refresh_key"
 private fun key():SecretKey {
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(alias,null) as? SecretKey)?.let{return it}
  val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
  gen.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
  return gen.generateKey()
 }
 fun save(value:String){val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());prefs.edit().putString("refresh_token",Base64.encodeToString(c.iv+c.doFinal(value.toByteArray()),Base64.NO_WRAP)).apply()}
 fun read():String?=try{val b=Base64.decode(prefs.getString("refresh_token",null),Base64.NO_WRAP);val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.copyOfRange(0,12)));String(c.doFinal(b.copyOfRange(12,b.size)))}catch(_:Exception){null}
 fun clear(){prefs.edit().remove("refresh_token").apply()}
}
data class RemoteAuth(val accessToken:String,val refreshToken:String,val email:String)
data class PendingRemoteDevice(val id:String,val name:String,val status:String)
object SupabaseRemote {
 private fun req(path:String,method:String,token:String?=null,body:JSONObject?=null,prefer:String?=null):String{
  val c=URL(PROJECT_URL+path).openConnection() as HttpURLConnection
  c.requestMethod=method;c.connectTimeout=15000;c.readTimeout=15000;c.setRequestProperty("apikey",PUBLISHABLE_KEY);c.setRequestProperty("Accept","application/json")
  if(token!=null)c.setRequestProperty("Authorization","Bearer $token")
  if(prefer!=null)c.setRequestProperty("Prefer",prefer)
  if(body!=null){c.setRequestProperty("Content-Type","application/json");c.doOutput=true;c.outputStream.use{it.write(body.toString().toByteArray())}}
  val code=c.responseCode;val stream=if(code in 200..299)c.inputStream else c.errorStream;val out=stream?.bufferedReader()?.use{it.readText()}?: "";c.disconnect()
  if(code !in 200..299)throw IllegalStateException("Supabase ($code): "+try{JSONObject(out).optString("message",JSONObject(out).optString("msg",out))}catch(_:Exception){out})
  return out
 }
 fun signIn(email:String,password:String):RemoteAuth{val j=JSONObject(req("/auth/v1/token?grant_type=password","POST",body=JSONObject().put("email",email).put("password",password)));return RemoteAuth(j.getString("access_token"),j.getString("refresh_token"),j.getJSONObject("user").optString("email",email))}
 fun refresh(refresh:String):RemoteAuth{val j=JSONObject(req("/auth/v1/token?grant_type=refresh_token","POST",body=JSONObject().put("refresh_token",refresh)));return RemoteAuth(j.getString("access_token"),j.getString("refresh_token"),j.getJSONObject("user").optString("email",""))}
 fun devices(token:String):List<PendingRemoteDevice>{val a=JSONArray(req("/rest/v1/remote_devices?select=id,device_name,status&order=created_at.desc","GET",token));return (0 until a.length()).map{val j=a.getJSONObject(it);PendingRemoteDevice(j.getString("id"),j.getString("device_name"),j.optString("status","unknown"))}}
 fun pair(token:String,id:String){val out=req("/rest/v1/remote_devices?id=eq.$id&status=eq.pending","PATCH",token,JSONObject().put("status","paired").put("last_seen_at",java.time.Instant.now().toString()),"return=representation");if(JSONArray(out).length()==0)throw IllegalStateException("Dispositivo não está mais pendente. Atualize a lista.")}
 fun logout(token:String){req("/auth/v1/logout?scope=local","POST",token,JSONObject())}
}