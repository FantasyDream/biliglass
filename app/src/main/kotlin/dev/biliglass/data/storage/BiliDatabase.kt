package dev.biliglass.data.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.biliglass.data.download.DownloadLocalDao
import dev.biliglass.data.download.DownloadTaskEntity
import dev.biliglass.data.download.DownloadTrackEntity
import dev.biliglass.data.feed.FeedEntryEntity
import dev.biliglass.data.feed.FeedLocalDao
import dev.biliglass.data.feed.FeedSnapshotEntity
import dev.biliglass.data.pending.PendingActionDao
import dev.biliglass.data.pending.PendingActionEntity
import dev.biliglass.data.watch.WatchProgressDao
import dev.biliglass.data.watch.WatchProgressEntity

@Database(
    entities = [
        FeedEntryEntity::class,
        FeedSnapshotEntity::class,
        WatchProgressEntity::class,
        PendingActionEntity::class,
        DownloadTaskEntity::class,
        DownloadTrackEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class BiliDatabase : RoomDatabase() {
    abstract fun feedLocalDao(): FeedLocalDao

    abstract fun watchProgressDao(): WatchProgressDao

    abstract fun pendingActionDao(): PendingActionDao

    abstract fun downloadDao(): DownloadLocalDao

    companion object {
        const val NAME = "biliglass.db"

        /** Sample migration retained from the first schema: adds pending action check timestamp. */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pending_actions ADD COLUMN lastCheckedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN coverUrl TEXT")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN avatarUrl TEXT")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN ownerMid INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN cid INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN publishedAtSec INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN likeCount INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN followed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN tname TEXT")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN seasonId INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN epId INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN roomId INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN cvid INTEGER")
                db.execSQL("ALTER TABLE feed_entries ADD COLUMN isUserResult INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)

        fun create(context: Context): BiliDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                BiliDatabase::class.java,
                NAME,
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
