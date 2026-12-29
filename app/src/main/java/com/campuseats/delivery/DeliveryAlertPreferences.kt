package com.campuseats.delivery

import android.content.Context

class DeliveryAlertPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("delivery_alerts", Context.MODE_PRIVATE)

    var twoStage: Boolean
        get() = prefs.getBoolean("near_and_arrived", false)
        set(value) = prefs.edit().putBoolean("near_and_arrived", value).apply()
}
