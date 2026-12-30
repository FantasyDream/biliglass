package dev.biliglass.data.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider

internal fun testContext(): Context = ApplicationProvider.getApplicationContext()

internal fun createMemoryDatabase(): BiliDatabase =
    Room.inMemoryDatabaseBuilder(testContext(), BiliDatabase::class.java)
        .allowMainThreadQueries()
        .build()
