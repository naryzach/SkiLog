package com.naryzach.skilog.data

import com.naryzach.skilog.data.net.OverpassClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverpassClientTest {
    private val stevens = """
        {"version":0.6,"generator":"Overpass API","elements":[
          {"type":"way","id":1564558952,"center":{"lat":47.7355014,"lon":-121.0892872},"tags":{"landuse":"winter_sports","name":"Stevens Pass"}},
          {"type":"relation","id":99,"center":{"lat":47.80,"lon":-121.20},"tags":{"landuse":"winter_sports","name":"Far Away Nordic"}},
          {"type":"way","id":5,"center":{"lat":47.7451,"lon":-121.0895},"tags":{"landuse":"winter_sports"}}
        ]}
    """.trimIndent()

    @Test fun picksTheClosestNamedAreaAndKeepsAStableKey() {
        val m = OverpassClient.parse(stevens, 47.745, -121.089)!!
        assertEquals("Stevens Pass", m.name)
        assertEquals("osm:way/1564558952", m.key)
        assertEquals(47.7355, m.lat, 0.0001)
    }

    @Test fun nodesWithoutACenterAreUnderstood() {
        val m = OverpassClient.parse("""{"elements":[{"type":"node","id":7,"lat":46.9,"lon":-121.4,"tags":{"name":"Little Hill"}}]}""", 46.9, -121.4)
        assertEquals("Little Hill", m?.name)
    }

    @Test fun anythingUnusableMeansNoMountain() {
        assertNull(OverpassClient.parse("", 0.0, 0.0))
        assertNull(OverpassClient.parse("not json", 0.0, 0.0))
        assertNull(OverpassClient.parse("""{"elements":[]}""", 0.0, 0.0))
        assertNull(OverpassClient.parse("""{"remark":"runtime error: Query timed out"}""", 0.0, 0.0))
        assertNull(OverpassClient.parse("""{"elements":[{"type":"way","id":1,"tags":{"name":"No Position"}}]}""", 0.0, 0.0))
    }

    @Test fun theQueryIsABoundingBoxAroundARoundedPosition() {
        val q = OverpassClient.query(47.74512345, -121.08934567, 3000)
        assertTrue(q, q.contains("[bbox:"))
        assertTrue(q, q.contains("\"landuse\"=\"winter_sports\""))
        // the exact position never appears, only the rounded one inside the box
        assertTrue(q, !q.contains("47.74512") && !q.contains("121.08934"))
        val box = Regex("""\[bbox:([-\d.]+),([-\d.]+),([-\d.]+),([-\d.]+)\]""").find(q)!!.groupValues.drop(1).map { it.toDouble() }
        assertEquals(47.745, (box[0] + box[2]) / 2, 0.001)
        assertEquals(-121.089, (box[1] + box[3]) / 2, 0.001)
        assertTrue(box[2] - box[0] in 0.05..0.07)
        assertNotNull(q)
    }
}
