package mihon.sync.di

import android.content.Context
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.json.Json
import mihon.sync.db.SyncStateDatabase
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class SyncHttpClient

@ContributesTo(AppScope::class)
@BindingContainer
object SyncBindings {

    @Provides
    @SingleIn(AppScope::class)
    @SyncHttpClient
    fun providesSyncHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Provides
    @SingleIn(AppScope::class)
    fun providesSyncStateDatabase(
        context: Context,
        json: Json,
    ): SyncStateDatabase {
        val dbPath = context.getDatabasePath(SyncStateDatabase.DB_NAME).apply {
            parentFile?.mkdirs()
        }.absolutePath
        return SyncStateDatabase(
            driver = BundledSQLiteDriver(),
            path = dbPath,
            json = json,
        )
    }
}
