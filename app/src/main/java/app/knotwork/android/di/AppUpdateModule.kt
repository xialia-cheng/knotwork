package app.knotwork.android.di

import app.knotwork.android.data.repositories.AppUpdateRepositoryImpl
import app.knotwork.android.data.update.AppUpdateCoordinatorImpl
import app.knotwork.android.domain.repositories.AppUpdateRepository
import app.knotwork.android.domain.services.AppUpdateCoordinator
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt module binding in-app update checking and coordination interfaces to their
 * singletons.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class AppUpdateModule {

    /** Binds [AppUpdateRepositoryImpl] to [AppUpdateRepository]. */
    @Binds
    @Singleton
    abstract fun bindAppUpdateRepository(impl: AppUpdateRepositoryImpl): AppUpdateRepository

    /** Binds [AppUpdateCoordinatorImpl] to [AppUpdateCoordinator]. */
    @Binds
    @Singleton
    abstract fun bindAppUpdateCoordinator(impl: AppUpdateCoordinatorImpl): AppUpdateCoordinator
}
