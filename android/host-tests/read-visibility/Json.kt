package org.json

// Host-only bridge to Gradle's bundled JSON parser. No dependency downloads.
import groovy.json.JsonOutput
import groovy.json.JsonSlurper

internal class JSONException(message:String):RuntimeException(message)

class JSONObject {
 companion object { val NULL:Any=object {} }
 private val values=linkedMapOf<String,Any?>()
 constructor()
 constructor(text:String){
  val parsed=JsonSlurper().parseText(text) as Map<*,*>
  parsed.forEach{(k,v)->values[k as String]=wrap(v)}
 }
 fun put(k:String,v:Any?):JSONObject {values[k]=if(v===NULL)null else v;return this}
 fun get(k:String):Any {check(values.containsKey(k)){"missing $k"};return values[k]?:NULL}
 fun opt(k:String):Any?=values[k]
 fun has(k:String)=values.containsKey(k)
 fun isNull(k:String)=values[k]==null
 fun getString(k:String)=get(k) as String
 fun optString(k:String,fallback:String="")=values[k]?.toString()?:fallback
 fun getLong(k:String)=(get(k) as Number).toLong()
 fun optLong(k:String,fallback:Long=0)=(values[k] as? Number)?.toLong()?:fallback
 fun getInt(k:String)=(get(k) as Number).toInt()
 fun optInt(k:String,fallback:Int=0)=(values[k] as? Number)?.toInt()?:fallback
 fun optBoolean(k:String,fallback:Boolean=false)=values[k] as? Boolean?:fallback
 fun getJSONObject(k:String)=get(k) as JSONObject
 fun getJSONArray(k:String)=get(k) as JSONArray
 fun optJSONArray(k:String)=values[k] as? JSONArray
 fun optJSONObject(k:String)=values[k] as? JSONObject
 fun getBoolean(k:String)=get(k) as Boolean
 fun remove(k:String):Any?=values.remove(k)
 fun keys()=values.keys.iterator()
 internal fun raw():Map<String,Any?> = values.mapValues{unwrap(it.value)}
 override fun toString():String=JsonOutput.toJson(raw())
}
class JSONArray {
 private val values=mutableListOf<Any?>()
 constructor()
 constructor(items:Collection<*>){items.forEach{values.add(wrap(it))}}
 fun put(v:Any?):JSONArray {values.add(v);return this}
 fun length()=values.size
 fun getJSONObject(i:Int)=values[i] as JSONObject
 fun getString(i:Int)=values[i] as String
 fun optString(i:Int)=values.getOrNull(i)?.toString().orEmpty()
 internal fun raw():List<Any?> =values.map(::unwrap)
 override fun toString():String=JsonOutput.toJson(raw())
}
private fun wrap(v:Any?):Any?=when(v){is Map<*,*>->JSONObject().also{j->v.forEach{(k,value)->j.put(k as String,wrap(value))}};is Collection<*>->JSONArray(v);else->v}
private fun unwrap(v:Any?):Any?=when(v){is JSONObject->v.raw();is JSONArray->v.raw();JSONObject.NULL->null;else->v}
