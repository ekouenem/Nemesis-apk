package com.nemesis.apk

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only encrypted key material is persisted. Nothing here is exported to a WebView or workspace. */
internal object InferenceStore {
    const val NEM="nemapi"; const val TH="tokenharbor"; const val OFF="off"
    private const val ALIAS="nemesis.tokenharbor.aes.v1"
    private fun prefs(c:Context)=c.getSharedPreferences("inference_v1", Context.MODE_PRIVATE)
    fun engine(c:Context)=prefs(c).getString("engine",NEM) ?: NEM
    fun title(c:Context)=when(engine(c)){ NEM->"NemApi"; TH->"TokenHarbor"; else->"Aucun moteur" }
    fun hasKey(c:Context)=prefs(c).contains("sealed")
    fun selected(c:Context)=prefs(c).getString("model","").orEmpty()
    fun revision(c:Context)=prefs(c).getLong("revision",0L)
    fun models(c:Context)=JSONArray(prefs(c).getString("catalog","[]"))
    fun model(c:Context,id:String=selected(c)):JSONObject? {
        val a=models(c);return (0 until a.length()).mapNotNull{a.optJSONObject(it)}.firstOrNull{it.optString("id")==id}
    }
    fun tuning(c:Context,id:String=selected(c))=JSONObject(prefs(c).getString("cfg:$id","{}"))
    private fun aes():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized fun saveKey(c:Context,value:String) {
        val v=value.trim();require(Regex("[!-~]{8,512}").matches(v)){"Clé invalide : vérifiez le collage."}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE,aes()) }
        val sealed=Base64.encodeToString(cipher.iv+cipher.doFinal(v.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
        val keep=if(engine(c)==TH) OFF else engine(c);val rev=revision(c)+1
        check(prefs(c).edit().clear().putString("sealed",sealed).putString("engine",keep).putLong("revision",rev).commit())
    }
    @Synchronized fun forget(c:Context){
        val keep=if(engine(c)==TH) OFF else engine(c);val rev=revision(c)+1
        check(prefs(c).edit().clear().putString("engine",keep).putLong("revision",rev).commit())
    }
    @Synchronized fun readKey(c:Context,expected:Long):String {
        check(expected==revision(c)){"La clé a changé."};val encoded=prefs(c).getString("sealed",null) ?: error("Clé non configurée.")
        val raw=Base64.decode(encoded,Base64.NO_WRAP);val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,aes(),GCMParameterSpec(128,raw.copyOfRange(0,12)))
        return String(cipher.doFinal(raw.copyOfRange(12,raw.size)),Charsets.UTF_8)
    }
    @Synchronized fun cache(c:Context,rev:Long,a:JSONArray):Boolean {
        if(rev!=revision(c)||!hasKey(c))return false
        val e=prefs(c).edit().putString("catalog",a.toString());val id=selected(c)
        if(id.isNotBlank() && (0 until a.length()).none{a.getJSONObject(it).optString("id")==id}){
            e.remove("model");if(engine(c)==TH)e.putString("engine",OFF)
        }
        return e.commit()
    }
    @Synchronized fun choose(c:Context,id:String){check(model(c,id)!=null);prefs(c).edit().putString("model",id).apply()}
    @Synchronized fun update(c:Context,id:String,cfg:JSONObject){require(id==selected(c)&&model(c,id)!=null);prefs(c).edit().putString("cfg:$id",cfg.toString()).apply()}
    @Synchronized fun select(c:Context,id:String):Boolean {
        if(id !in setOf(NEM,TH,OFF) || (id==TH && (!hasKey(c)||model(c)==null)))return false
        prefs(c).edit().putString("engine",id).apply();RuntimeUse.selectionChanged(c.applicationContext);return true
    }
    data class Route(val engine:String,val settings:String,val rev:Long)
    @Synchronized fun route(c:Context):Route {
        val id=engine(c);val opts=if(id==TH)tuning(c).put("model",model(c)?:JSONObject()).toString() else "{}"
        return Route(id,opts,revision(c))
    }
}
