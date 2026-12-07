package top.mcxiafeng.badger.di

import android.os.Build
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import top.mcxiafeng.badger.BuildConfig
import top.mcxiafeng.badger.domain.AppUpdateEnvironment
import javax.inject.Singleton

/**
 * 软件更新模块：把当前安装包的渠道 / versionCode / 设备 ABI 快照注入为可替换依赖，
 * 供 AppUpdateViewModel 与单测使用（den 测试变体下 BuildConfig.CHANNEL 固定为 den，
 * 单测通过自行构造环境覆盖 foxfire/trail/hearth 的判定路径）。
 */
@Module
@InstallIn(SingletonComponent::class)
object AppUpdateModule {

    @Provides
    @Singleton
    fun provideAppUpdateEnvironment(): AppUpdateEnvironment = AppUpdateEnvironment(
        channel = BuildConfig.CHANNEL,
        versionCode = BuildConfig.VERSION_CODE.toLong(),
        deviceAbis = Build.SUPPORTED_ABIS.toList(),
    )
}
