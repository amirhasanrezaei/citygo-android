package com.citygo.app

import android.app.Application
import androidx.room.Room
import com.citygo.app.data.*
import com.citygo.app.domain.CityGoRepository
import com.citygo.app.domain.SaveFood
import com.citygo.app.ui.CityGoViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.core.context.startKoin
import org.koin.dsl.module
import java.util.concurrent.TimeUnit

class CityGoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@CityGoApplication)
            modules(module {
                single { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).retryOnConnectionFailure(false)
                    .followRedirects(false).followSslRedirects(false).build() }
                single { Api(get()) }
                single { LocalSettings(androidContext()) }
                single { Room.databaseBuilder(androidContext(), CityGoDatabase::class.java, "citygo.db").build() }
                single { get<CityGoDatabase>().history() }
                single { TestNotifications(androidContext()) }
                single<CityGoRepository> { AndroidRepository(get(), get(), get(), get(), androidContext()) }
                factory { SaveFood(get()) }
                viewModel { CityGoViewModel(get(), get()) }
            })
        }
        val appId = getString(R.string.fcm_app_id)
        if (appId.isNotBlank()) {
            FirebaseApp.initializeApp(this, FirebaseOptions.Builder().setApplicationId(appId)
                .setApiKey(getString(R.string.fcm_api_key)).setProjectId(getString(R.string.fcm_project_id))
                .setGcmSenderId(getString(R.string.fcm_sender_id)).build())
        }
    }
}
