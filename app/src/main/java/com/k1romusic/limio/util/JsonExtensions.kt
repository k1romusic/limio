package com.k1romusic.limio.util

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads a trimmed string from [JSONObject], returning [fallback] when missing, JSON `null`,
 * literal `"null"`, or blank.
 */
internal fun JSONObject.optCleanString(key: String, fallback: String = ""): String {
    if (isNull(key)) return fallback
    val v = optString(key, fallback).trim()
    return if (v.isEmpty() || v.equals("null", ignoreCase = true)) fallback else v
}

/**
 * Reads a trimmed string from [JSONArray], returning [fallback] when missing, JSON `null`,
 * literal `"null"`, or blank.
 */
internal fun JSONArray.optCleanString(index: Int, fallback: String = ""): String {
    if (isNull(index)) return fallback
    val v = optString(index, fallback).trim()
    return if (v.isEmpty() || v.equals("null", ignoreCase = true)) fallback else v
}
