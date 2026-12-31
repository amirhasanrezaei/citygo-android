package com.citygo.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.citygo.app.data.TestNotifications
import com.citygo.app.ui.CityGoApp
import com.citygo.app.ui.CityGoViewModel
import com.citygo.app.ui.Event
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {
    private val model: CityGoViewModel by viewModel()
    private val notifications: TestNotifications by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CityGoApp(model, notifications::canDisplay, notifications::wake, window) }
    }

    override fun onResume() {
        super.onResume()
        model.onEvent(Event.Refresh)
        notifications.schedule()
    }

    override fun onStop() {
        super.onStop()
        if (BuildConfig.DEBUG && !isChangingConfigurations && model.state.value.session != null) {
            notifications.scheduleBackgroundCheck()
        }
    }
}
