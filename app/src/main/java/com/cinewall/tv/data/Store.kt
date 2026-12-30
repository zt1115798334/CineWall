package com.cinewall.tv.data

import android.content.Context

/** 只有两个地址要持久化，用 SharedPreferences 足够，不必上 DataStore。 */
object Store {
    private const val FILE = "cinewall"
    private const val KEY_CONFIG = "config_url"
    private const val KEY_SERVER = "server_url"

    private fun sp(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun configUrl(context: Context): String = sp(context).getString(KEY_CONFIG, "").orEmpty()

    fun saveConfigUrl(context: Context, url: String) {
        sp(context).edit().putString(KEY_CONFIG, url).apply()
    }

    fun serverUrl(context: Context): String = sp(context).getString(KEY_SERVER, "").orEmpty()

    fun saveServerUrl(context: Context, url: String) {
        sp(context).edit().putString(KEY_SERVER, url).apply()
    }
}
