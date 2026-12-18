package dk.betterlectio.android.core.remoteconfig

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.feature.supabase.SupabaseConfig
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RemoteConfigModule {

    @Provides
    @Singleton
    fun provideRemoteKillSwitch(
        @ApplicationContext context: Context,
        supabaseConfig: SupabaseConfig,
    ): RemoteKillSwitch {
        val source = if (supabaseConfig.isConfigured) {
            SupabaseRemoteConfigSource(supabaseConfig.url, supabaseConfig.publishableKey)
        } else {
            RemoteConfigSource { _, _ -> FetchResult.Failed("not_configured") }
        }
        return RemoteKillSwitch(
            source = source,
            persistence = SharedPrefsRemoteConfigPersistence(context),
            appVersionName = BuildConfig.VERSION_NAME,
        )
    }

    @Provides
    @Singleton
    fun provideRemoteFallbackReporter(): RemoteFallbackReporter = RemoteFallbackReporter()
}
