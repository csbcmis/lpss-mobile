package org.lpss.mobile.core.di

import android.content.Context
import org.lpss.mobile.sync.SyncLog
import org.lpss.mobile.data.repository.QueryDataSource
import org.lpss.mobile.data.repository.QueryRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {
    @Provides fun queries(repository: QueryRepository): QueryDataSource = repository
    @Provides fun root(@ApplicationContext context: Context): File = context.noBackupFilesDir
    @Provides @Singleton fun syncLog(root: File) = SyncLog(File(root, "sync.log"))
}
