package dev.biliglass.data.storage

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class BiliDatabaseMigrationTest {
    @Test
    fun migrationFromFirstSchemaPreservesPendingActionsAndAddsLastCheckedAt() = runBlocking {
        val context = testContext()
        val dbName = "migration_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)
        val schemaDir = File(
            checkNotNull(System.getProperty("roomSchemaDir")) { "roomSchemaDir system property missing" },
            "dev.biliglass.data.storage.BiliDatabase",
        )
        val schema1 = Json.parseToJsonElement(File(schemaDir, "1.json").readText()).jsonObject
        val schema2Text = File(schemaDir, "2.json").readText()
        val schema3Text = File(schemaDir, "3.json").readText()
        assertTrue(schema2Text.contains("feed_entries"))
        assertTrue(schema2Text.contains("index_feed_entries_contentId"))
        assertTrue(schema2Text.contains("watch_progress"))
        assertTrue(schema2Text.contains("pending_actions"))
        assertTrue(schema2Text.contains("download_tasks"))
        assertTrue(schema2Text.contains("download_tracks"))
        assertTrue(schema3Text.contains("coverUrl"))
        assertTrue(schema3Text.contains("isUserResult"))
        val databaseObj = schema1.getValue("database").jsonObject

        val raw = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        databaseObj.getValue("entities").jsonArray.forEach { entityElement ->
            val entity = entityElement.jsonObject
            val table = entity.getValue("tableName").jsonPrimitive.content
            raw.execSQL(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            entity["indices"]?.jsonArray?.forEach { indexElement ->
                raw.execSQL(
                    indexElement.jsonObject.getValue("createSql").jsonPrimitive.content
                        .replace("\${TABLE_NAME}", table),
                )
            }
        }
        databaseObj["setupQueries"]?.jsonArray?.forEach { queryElement ->
            raw.execSQL(queryElement.jsonPrimitive.content)
        }
        raw.execSQL(
            "INSERT INTO pending_actions (owner, operationId, target, intentType, payload, state, createdAt, updatedAt) " +
                "VALUES ('user:1001', 'op-1', 'target', 'favorite', '{}', 'pending', 10, 10)",
        )
        raw.version = 1
        raw.close()

        val database = Room.databaseBuilder(context, BiliDatabase::class.java, dbName)
            .addMigrations(*BiliDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = database.pendingActionDao().find("user:1001", "op-1")!!
            assertEquals("favorite", migrated.intentType)
            assertEquals("pending", migrated.state)
            assertEquals(10L, migrated.createdAt)
            assertEquals(0L, migrated.lastCheckedAt)

            database.pendingActionDao().upsert(migrated.copy(operationId = "op-2", lastCheckedAt = 123L))
            assertEquals(123L, database.pendingActionDao().find("user:1001", "op-2")!!.lastCheckedAt)

            val cursor = database.openHelper.readableDatabase.query("PRAGMA table_info(pending_actions)")
            var hasLastCheckedAt = false
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == "lastCheckedAt") hasLastCheckedAt = true
            }
            cursor.close()
            assertTrue(hasLastCheckedAt)
            assertEquals(3, database.openHelper.readableDatabase.version)
        } finally {
            database.close()
            context.deleteDatabase(dbName)
        }
    }
}
