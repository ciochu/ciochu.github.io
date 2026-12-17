package pl.ciochu.treadcoach.core.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.domain.model.live.TreadmillController

@Module
@InstallIn(SingletonComponent::class)
abstract class BleModule {
    @Binds
    abstract fun bindTreadmillController(manager: TreadmillManager): TreadmillController
}
