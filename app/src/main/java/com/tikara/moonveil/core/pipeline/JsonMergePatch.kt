package com.tikara.moonveil.core.pipeline

import org.json.JSONArray
import org.json.JSONObject

object JsonMergePatch {
    fun apply(source: JSONObject, patch: JSONObject): JSONObject {
        val result = JSONObject(source.toString())
        val keys = patch.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = patch.opt(key)
            if (value == JSONObject.NULL) {
                result.remove(key)
            } else if (value is JSONObject) {
                val current = result.optJSONObject(key) ?: JSONObject()
                result.put(key, apply(current, value))
            } else if (value is JSONArray) {
                result.put(key, JSONArray(value.toString()))
            } else {
                result.put(key, value)
            }
        }
        return result
    }
}
