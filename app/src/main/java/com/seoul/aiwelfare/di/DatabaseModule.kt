package com.seoul.aiwelfare.di

import android.content.Context
import androidx.room.Room
import com.seoul.aiwelfare.data.local.AppDatabase
import com.seoul.aiwelfare.data.local.FillerCacheDao
import com.seoul.aiwelfare.data.local.SessionLogDao
import com.seoul.aiwelfare.data.local.SubjectCacheDao
import com.seoul.aiwelfare.data.local.TtsAudioCacheDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides @Singleton
    fun provideDb(@ApplicationContext ctx: Context): AppDatabase =
        Room.databaseBuilder(ctx, AppDatabase::class.java, "seoul_care.db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides fun provideFillerDao(db: AppDatabase): FillerCacheDao = db.fillerCacheDao()
    @Provides fun provideSessionLogDao(db: AppDatabase): SessionLogDao = db.sessionLogDao()
    @Provides fun provideSubjectCacheDao(db: AppDatabase): SubjectCacheDao = db.subjectCacheDao()
    @Provides fun provideTtsAudioCacheDao(db: AppDatabase): TtsAudioCacheDao = db.ttsAudioCacheDao()
}
