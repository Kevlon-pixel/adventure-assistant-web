package com.tripplanner

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.tripplanner.data.LocalStore
import com.tripplanner.data.RowKind
import com.tripplanner.data.routeKey
import com.tripplanner.db.AppDatabase
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.model.TravelProfile
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** База прежней версии обновляется без потерь. Исходная — снимок схемы, с которым работало старое приложение. */
class DatabaseMigrationTest {
    private val file = File.createTempFile("planner", ".db")

    @AfterTest
    fun deleteDatabase() {
        file.delete()
    }

    /** База, созданная приложением, когда версия схемы была [version]. */
    private fun snapshot(version: Int): JdbcSqliteDriver {
        File("src/commonMain/sqldelight/databases/$version.db").copyTo(file, overwrite = true)
        return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
    }

    private val points = listOf(GeoPoint(54.7220, 20.5226), GeoPoint(54.7141, 20.5336))

    /** Наполняет старую базу так, как это делало старое приложение, и обновляет её. */
    private fun upgraded(vararg extra: String): LocalStore {
        val driver = snapshot(1)
        val rows = listOf(
            """INSERT INTO place(id, json) VALUES ('place-1', '{"id":"place-1","name":"Музей янтаря","category":"museum",
                "lat":54.722,"lon":20.5226,"visit_duration_min":90,"popularity":0.8}')""",
            """INSERT INTO trip VALUES ('sent', 'Калининград', 'Описание', '2027-05-01', '2027-05-03', '/media/c.jpg',
                '2027-04-01T10:00:00Z', NULL, 0)""",
            """INSERT INTO trip VALUES ('edited', 'Светлогорск', NULL, '2027-06-01', '2027-06-01', NULL,
                '2027-04-02T10:00:00Z', NULL, 1)""",
            """INSERT INTO trip VALUES ('deleted', 'Зеленоградск', NULL, '2027-07-01', '2027-07-01', NULL,
                '2027-04-03T10:00:00Z', '2027-04-03T10:00:00Z', 1)""",
            """INSERT INTO trip_item VALUES ('item-1', 'sent', 'place-1', NULL, NULL, NULL, 2, 5, '10:30', 90,
                '2027-04-01T11:00:00Z', NULL, 1)""",
            """INSERT INTO trip_item VALUES ('item-2', 'sent', NULL, 'Обед', 54.7, 20.5, 0, 0, NULL, NULL,
                '2027-04-01T11:00:00Z', NULL, 0)""",
            """INSERT INTO trip_note VALUES ('note-1', 'edited', NULL, 'Билеты', '["local:1.jpg"]',
                '2027-04-01T12:00:00Z', '2027-04-01T12:30:00Z', NULL, 1)""",
            """INSERT INTO route_cache(key, json) VALUES ('${routeKey(TravelProfile.Foot, points)}',
                '{"profile":"foot","distance_m":1.0,"duration_s":1.0,"geometry":{"type":"LineString",
                "coordinates":[]},"legs":[],"approximate":false}')""",
            "INSERT INTO kv VALUES ('categories', '[]')",
        )
        for (sql in rows + extra) driver.execute(null, sql, 0)
        AppDatabase.Schema.migrate(driver, 1, AppDatabase.Schema.version)
        return LocalStore(driver)
    }

    @Test
    fun nothingIsLostOnUpgrade() = runTest {
        val store = upgraded("INSERT INTO kv VALUES ('sync_cursor', '42')")

        val sent = assertNotNull(store.trip("sent"))
        assertEquals(
            listOf("Калининград", "Описание", "/media/c.jpg", "2027-04-01T10:00:00Z"),
            listOf(sent.title, sent.description, sent.coverUrl, sent.updatedAt),
        )
        assertEquals(LocalDate(2027, 5, 1) to LocalDate(2027, 5, 3), sent.startDate to sent.endDate)
        assertNull(sent.destinations)
        assertNull(sent.travelProfile)
        assertEquals(listOf("edited", "sent"), store.observeTrips().first().map { it.trip.id })

        val items = store.observeItems("sent").first()
        assertEquals(listOf("Обед", "Музей янтаря"), items.map { it.title })
        assertEquals(LocalTime(10, 30), items.last().item.startTime)
        assertEquals(listOf("local:1.jpg"), store.notes("edited").single().photos)

        // Неотправленные правки, включая удаление, по-прежнему ждут отправки с тем же временем.
        assertEquals(setOf("edited", "deleted"), store.dirtyTrips(10).map { it.id }.toSet())
        assertEquals("2027-04-03T10:00:00Z", store.trip("deleted")?.deletedAt)
        assertEquals("2027-04-01T11:00:00Z", store.pendingStamp(RowKind.Item, "item-1"))
        assertEquals("2027-04-01T12:30:00Z", store.pendingStamp(RowKind.Note, "note-1"))
        assertNull(store.pendingStamp(RowKind.Trip, "sent"))

        assertEquals("42", store.value("sync_cursor"))
        assertEquals("[]", store.value("categories"))
        assertEquals("1", store.value("refetch_trips"))
    }

    @Test
    fun tripsOfVersionTwoStayAndTheirArchiveMarkIsUnknown() = runTest {
        val driver = snapshot(2)
        val rows = listOf(
            """INSERT INTO trip VALUES ('sent', 'Токио', 'Описание', '2026-11-30', '2026-12-01', NULL, '2026-11-01T10:00:00Z',
                NULL, 0, '[{"name":"Токио","lat":35.7,"lon":139.7,"radius_km":15.0,"days":2}]', 'car')""",
            """INSERT INTO trip VALUES ('edited', 'Париж', NULL, '2027-06-01', '2027-06-01', NULL, '2026-11-02T10:00:00Z',
                NULL, 1, NULL, NULL)""",
            """INSERT INTO trip_item(id, trip_id, custom_title, day_index, position, updated_at)
                VALUES ('item', 'sent', 'Обед', 0, 0, '2026-11-01T11:00:00Z')""",
            "INSERT INTO kv VALUES ('sync_cursor', '42')",
        )
        for (sql in rows) driver.execute(null, sql, 0)
        AppDatabase.Schema.migrate(driver, 2, AppDatabase.Schema.version)
        val store = LocalStore(driver)

        val trips = store.observeTrips().first()
        assertEquals(listOf("edited", "sent"), trips.map { it.trip.id })
        assertEquals(listOf(null, null), trips.map { it.trip.archived })
        val sent = trips.last()
        assertEquals("Токио" to TravelProfile.Car, sent.trip.destinations?.single()?.name to sent.trip.travelProfile)
        assertEquals(1, sent.itemsCount)
        assertEquals(listOf("edited"), store.dirtyTrips(10).map { it.id })
        assertEquals("42", store.value("sync_cursor"))
        assertEquals("1", store.value("refetch_trips"))

        store.upsert(sent.trip.copy(archived = true), dirty = true)
        assertEquals(true, store.trip("sent")?.archived)
    }

    @Test
    fun oldRoutesAreDroppedOnUpgrade() {
        assertNull(upgraded().route(routeKey(TravelProfile.Foot, points)))
    }

    @Test
    fun tripsAreNotRefetchedIfThereWasNoSyncBefore() {
        assertNull(upgraded().value("refetch_trips"))
    }

    @Test
    fun upgradedDatabaseAcceptsNewRows() {
        val store = upgraded()
        val place = Place("place-2", "Ворота", category = "gate", lat = 54.7, lon = 20.5, visitDurationMin = 20, popularity = 0.1)
        store.savePlaces(listOf(place))
        store.upsert(store.trip("sent")!!.copy(destinations = emptyList(), travelProfile = TravelProfile.Car), dirty = true)

        assertEquals(emptyList(), store.trip("sent")?.destinations)
        assertEquals(TravelProfile.Car, store.trip("sent")?.travelProfile)
        assertEquals("Ворота", store.place("place-2")?.name)
    }
}
