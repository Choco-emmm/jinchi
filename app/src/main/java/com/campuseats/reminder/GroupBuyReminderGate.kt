package com.campuseats.reminder

import com.campuseats.storage.UserPreferences

object GroupBuyReminderGate {
    fun canNotify(prefs: UserPreferences): Boolean = prefs.groupBuyRemindersMasterEnabled
}
