package com.ekincare.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.ekincare.R

class RootedDeviceWarningActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_rooted_device_warning)
        if (intent.getBooleanExtra("device_blocked", false)) {
            findViewById<android.widget.TextView>(R.id.text_rooted_device_label)
                .setText(R.string.installation_blocked_title)
            findViewById<android.widget.TextView>(R.id.text_rooted_device_desc)
                .setText(R.string.installation_blocked_message)
        } else if (intent.getBooleanExtra("unverified", false)) {
            findViewById<android.widget.TextView>(R.id.text_rooted_device_label)
                .setText(R.string.device_unverified_title)
            findViewById<android.widget.TextView>(R.id.text_rooted_device_desc)
                .setText(R.string.device_unverified_message)
        }
    }
}
