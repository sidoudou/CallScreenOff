package local.callscreenoff

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 1)
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
}
