package com.trm.sightline.core.data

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
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class AddressNetworkRepositoryTest {
  @Test
  fun `getAddress joins the first feature's non-blank address parts`() = runTest {
    val (repository, requests) =
      repository(
        """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "properties": {
                "name": "Cafe Central",
                "district": "  ",
                "locality": "Mitte",
                "city": "Berlin",
                "country": "Germany"
              },
              "geometry": { "type": "Point", "coordinates": [13.4, 52.5] }
            },
            {
              "type": "Feature",
              "properties": { "name": "Ignored second feature" },
              "geometry": { "type": "Point", "coordinates": [13.5, 52.6] }
            }
          ]
        }
        """,
      )

    val address = repository.getAddress(latitude = 52.5, longitude = 13.4)

    assertEquals("Cafe Central, Mitte, Berlin, Germany", address)
    assertEquals("/reverse", requests.single().encodedPath)
  }

  @Test
  fun `getAddress returns null for an empty feature collection`() = runTest {
    val (repository, _) = repository("""{"type":"FeatureCollection","features":[]}""")

    assertNull(repository.getAddress(latitude = 52.5, longitude = 13.4))
  }

  @Test
  fun `getAddress returns null when the feature has no address parts`() = runTest {
    val (repository, _) =
      repository(
        """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "properties": { "name": "  ", "city": "" },
              "geometry": { "type": "Point", "coordinates": [13.4, 52.5] }
            }
          ]
        }
        """,
      )

    assertNull(repository.getAddress(latitude = 52.5, longitude = 13.4))
  }

  @Test
  fun `search maps features to custom locations and deduplicates by address`() = runTest {
    val (repository, requests) =
      repository(
        """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "properties": { "name": "Cafe Central", "city": "Berlin" },
              "geometry": { "type": "Point", "coordinates": [13.4, 52.5] }
            },
            {
              "type": "Feature",
              "properties": { "name": "Cafe Central", "city": "Berlin" },
              "geometry": { "type": "Point", "coordinates": [13.41, 52.51] }
            },
            {
              "type": "Feature",
              "properties": { "name": "Cafe Nord", "city": "Berlin" },
              "geometry": { "type": "Point", "coordinates": [13.5, 52.6] }
            },
            {
              "type": "Feature",
              "properties": { "name": "No geometry", "city": "Berlin" }
            },
            {
              "type": "Feature",
              "properties": { "name": "  " },
              "geometry": { "type": "Point", "coordinates": [13.6, 52.7] }
            }
          ]
        }
        """,
      )

    val results = repository.search(query = "cafe", limit = 3)

    assertEquals(listOf("Cafe Central, Berlin", "Cafe Nord, Berlin"), results.map { it.address })
    val url = requests.single()
    assertEquals("/api", url.encodedPath)
    assertEquals("cafe", url.parameters["q"])
    assertEquals("3", url.parameters["limit"])
  }

  private fun repository(body: String): Pair<AddressNetworkRepository, List<Url>> {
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
    return AddressNetworkRepository(client) to requests
  }
}
