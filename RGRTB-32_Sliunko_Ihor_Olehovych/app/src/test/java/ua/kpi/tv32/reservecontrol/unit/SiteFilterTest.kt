package ua.kpi.tv32.reservecontrol.unit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.kpi.tv32.reservecontrol.domain.calc.SiteFilter
import ua.kpi.tv32.reservecontrol.domain.calc.SiteQuery
import ua.kpi.tv32.reservecontrol.domain.calc.SiteSort
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.testing.Fixtures

class SiteFilterTest {
    private val sites = listOf(
        Fixtures.site(Fixtures.facility("F-01", "Якір", total = 100.0, location = GeoPoint(50.45, 30.52))),
        Fixtures.site(Fixtures.facility("F-02", "Їжак", total = 60.0, status = PowerStatus.FAULT, type = FacilityType.WATER, location = GeoPoint(50.50, 30.52))),
        Fixtures.site(Fixtures.facility("F-03", "Єдність", total = 80.0, type = FacilityType.SHELTER, location = GeoPoint(50.46, 30.52)), genset = null),
    )
    private val items = SiteFilter.items(sites, GeoPoint(50.45, 30.52))

    private fun ids(q: SiteQuery) = SiteFilter.apply(items, q).map { it.site.id }

    @Test
    fun `sorting by name follows Ukrainian alphabet`() {
        assertEquals(listOf("F-03", "F-02", "F-01"), ids(SiteQuery()))
        assertEquals(listOf("F-01", "F-02", "F-03"), ids(SiteQuery(descending = true)))
    }

    @Test
    fun `sorting by distance power and autonomy`() {
        assertEquals(listOf("F-01", "F-03", "F-02"), ids(SiteQuery(sort = SiteSort.DISTANCE)))
        assertEquals(listOf("F-02", "F-03", "F-01"), ids(SiteQuery(sort = SiteSort.POWER)))
        assertEquals("F-01", ids(SiteQuery(sort = SiteSort.AUTONOMY)).last())
    }

    @Test
    fun `search checks name address and inventory`() {
        assertEquals(listOf("F-02"), ids(SiteQuery(text = "їжак")))
        assertEquals(3, ids(SiteQuery(text = "тестова")).size)
        assertEquals(listOf("F-02", "F-01"), ids(SiteQuery(text = "dgu-0001")))
        assertEquals(emptyList<String>(), ids(SiteQuery(text = "немає такого")))
    }

    @Test
    fun `filters combine with and`() {
        assertEquals(listOf("F-02"), ids(SiteQuery(statuses = setOf(PowerStatus.FAULT))))
        assertEquals(listOf("F-03"), ids(SiteQuery(types = setOf(FacilityType.SHELTER, FacilityType.WATER), statuses = setOf(PowerStatus.GRID))))
        assertEquals(listOf("F-01"), ids(SiteQuery(readiness = setOf(Readiness.LIMITED))))
    }

    @Test
    fun `distance uses haversine formula`() {
        // 0,05° широти ≈ 5,56 км
        assertEquals(5.56, SiteFilter.distanceKm(GeoPoint(50.45, 30.52), GeoPoint(50.50, 30.52)), 0.01)
        assertEquals(0.0, SiteFilter.distanceKm(GeoPoint(1.0, 1.0), GeoPoint(1.0, 1.0)), 1e-9)
        assertNull(SiteFilter.items(sites, null).first().distanceKm)
    }
}
