package com.trm.sightline.core.data

import com.trm.sightline.core.model.Place
import com.trm.sightline.core.model.PlaceCategory
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class PlacesNetworkRepositoryTest {
  @Test
  fun `fetchPlaces expands every category osm tag and converts the radius to kilometres`() =
    runTest {
      val (repository, requests) =
        repository("""{"type":"FeatureCollection","features":[]}""")

      repository.fetchPlaces(
        category = PlaceCategory.Health,
        latitude = 52.525083,
        longitude = 13.369402,
        radiusMeters = 1_500f,
      )

      val url = requests.single()
      assertEquals("/reverse", url.encodedPath)
      assertEquals("52.525083", url.parameters["lat"])
      assertEquals("13.369402", url.parameters["lon"])
      assertEquals("1.5", url.parameters["radius"])
      assertEquals("100", url.parameters["limit"])
      assertEquals(
        listOf("amenity:pharmacy", "amenity:hospital", "amenity:clinic"),
        url.parameters.getAll("osm_tag"),
      )
    }

  @Test
  fun `fetchPlaces maps every point feature and deduplicates shared place ids`() = runTest {
    val (repository, _) =
      repository(
        """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "properties": { "name": "Cafe A", "osm_type": "N", "osm_id": 1 },
              "geometry": { "type": "Point", "coordinates": [13.4, 52.5] }
            },
            {
              "type": "Feature",
              "properties": { "name": "Cafe A duplicate", "osm_type": "N", "osm_id": 1 },
              "geometry": { "type": "Point", "coordinates": [13.4, 52.5] }
            },
            {
              "type": "Feature",
              "properties": { "name": "Cafe B", "osm_type": "W", "osm_id": 2 },
              "geometry": { "type": "Point", "coordinates": [13.5, 52.6] }
            },
            {
              "type": "Feature",
              "properties": { "name": "Missing identity" },
              "geometry": { "type": "Point", "coordinates": [13.6, 52.7] }
            },
            {
              "type": "Feature",
              "properties": { "name": "Area without a point", "osm_type": "W", "osm_id": 3 },
              "geometry": { "type": "Polygon", "coordinates": [] }
            }
          ]
        }
        """,
      )

    val places =
      repository.fetchPlaces(
        category = PlaceCategory.FoodDrink,
        latitude = 52.5,
        longitude = 13.4,
        radiusMeters = 500f,
      )

    assertEquals(
      listOf(
        Place(
          id = "N:1",
          name = "Cafe A",
          latitude = 52.5,
          longitude = 13.4,
          category = PlaceCategory.FoodDrink,
        ),
        Place(
          id = "W:2",
          name = "Cafe B",
          latitude = 52.6,
          longitude = 13.5,
          category = PlaceCategory.FoodDrink,
        ),
      ),
      places,
    )
  }

  @Test
  fun `fetchPlaces returns an empty list for an empty feature collection`() = runTest {
    val (repository, _) = repository("""{"type":"FeatureCollection","features":[]}""")

    assertEquals(
      emptyList(),
      repository.fetchPlaces(
        category = PlaceCategory.Library,
        latitude = 0.0,
        longitude = 0.0,
        radiusMeters = 1_000f,
      ),
    )
  }

  private fun repository(body: String): Pair<PlacesNetworkRepository, List<Url>> {
    val requests = mutableListOf<Url>()
    val engine = MockEngine { request ->
      requests += request.url
      respond(
        content = body,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
      )
    }
    val client =
      HttpClient(engine) {
        install(ContentNegotiation) {
          json(
            Json {
              ignoreUnknownKeys = true
              explicitNulls = false
            },
          )
        }
      }
    return PlacesNetworkRepository(client) to requests
  }
}
