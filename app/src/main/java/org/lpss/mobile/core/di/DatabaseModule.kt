package org.lpss.mobile.core.di

import android.content.Context
import androidx.room.Room
import org.lpss.mobile.core.database.DatabaseKeyManager
import org.lpss.mobile.core.database.LpssDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): LpssDatabase {
        System.loadLibrary("sqlcipher")
        val name = "lpss.db"
        return Room.databaseBuilder(context, LpssDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(DatabaseKeyManager.password(context, name)))
            .build()
    }
}
