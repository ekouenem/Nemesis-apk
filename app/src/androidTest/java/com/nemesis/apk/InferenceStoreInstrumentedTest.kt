package com.nemesis.apk

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Exercises the real device Keystore using a throwaway preferences file and synthetic catalog. No HTTP. */
@RunWith(AndroidJUnit4::class)
class InferenceStoreInstrumentedTest {
    @Test fun isolatedSettingsRoundTripAndSwitch(){
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        val namespace="inference_test_"+UUID.randomUUID().toString()
        val ctx=object:ContextWrapper(target){override fun getSharedPreferences(name:String,mode:Int):SharedPreferences=target.getSharedPreferences(namespace,mode)}
        val testKey="fixture-"+UUID.randomUUID();val mid="local-fixture-model";val other="second-fixture-model"
        try{
            assertEquals(InferenceStore.NEM,InferenceStore.engine(ctx));assertFalse(InferenceStore.select(ctx,InferenceStore.TH))
            InferenceStore.saveKey(ctx,testKey);val r=InferenceStore.revision(ctx);assertTrue(InferenceStore.hasKey(ctx));assertEquals(testKey,InferenceStore.readKey(ctx,r));assertFalse(ctx.getSharedPreferences("",0).all.values.any{it.toString().contains(testKey)})
            val list=JSONArray().put(JSONObject().put("id",mid).put("context",65536)).put(JSONObject().put("id",other))
            assertTrue(InferenceStore.cache(ctx,r,list));InferenceStore.choose(ctx,mid);InferenceStore.update(ctx,mid,JSONObject().put("context",8192).put("effort","low").put("images",true));assertTrue(InferenceStore.select(ctx,InferenceStore.TH));val snap=InferenceStore.route(ctx)
            InferenceStore.choose(ctx,other);assertFalse(InferenceStore.tuning(ctx).has("effort"));InferenceStore.choose(ctx,mid);assertEquals(8192,InferenceStore.tuning(ctx).getInt("context"))
            assertEquals(mid,JSONObject(snap.settings).getJSONObject("model").getString("id"));assertFalse(snap.settings.contains(testKey));assertTrue(InferenceStore.select(ctx,InferenceStore.NEM));assertEquals(InferenceStore.NEM,InferenceStore.engine(ctx));assertEquals(InferenceStore.TH,snap.engine)
            assertTrue(InferenceStore.select(ctx,InferenceStore.TH));InferenceStore.forget(ctx);assertFalse(InferenceStore.hasKey(ctx));assertFalse(InferenceStore.cache(ctx,r,list));assertEquals(InferenceStore.OFF,InferenceStore.engine(ctx));assertEquals(0,InferenceStore.models(ctx).length())
        }finally{target.deleteSharedPreferences(namespace)}
    }
}
