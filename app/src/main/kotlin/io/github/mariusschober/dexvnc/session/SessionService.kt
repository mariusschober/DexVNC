package io.github.mariusschober.dexvnc.session

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Foreground service keeping the session alive in DeX. OWNER: coordinator. (Skeleton.) */
class SessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
