package chat.jericho.nearby

import android.app.Application
import chat.jericho.nearby.data.Store
import chat.jericho.nearby.net.LinkHolder

class NearbyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LinkHolder.get(this, Store(this))
    }
}
