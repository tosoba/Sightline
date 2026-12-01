package com.trm.sightline.core.data

import com.trm.sightline.core.data.photon.PhotonApi
import com.trm.sightline.core.domain.AddressRepository
import com.trm.sightline.core.model.CustomLocation
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.ktor.client.HttpClient

@ContributesBinding(AppScope::class)
class AddressNetworkRepository @Inject constructor(client: HttpClient) : AddressRepository {
  private val photonApi = PhotonApi(client)

  override suspend fun getAddress(latitude: Double, longitude: Double): String? {
    val feature =
      photonApi.reverse(lat = latitude, lon = longitude).features.firstOrNull() ?: return null
    return FeatureMapper.toAddress(feature)
  }

  override suspend fun search(query: String, limit: Int): List<CustomLocation> =
    photonApi
      .search(query = query, limit = limit)
      .features
      .mapNotNull(FeatureMapper::toCustomLocation)
      .distinctBy(CustomLocation::address)
}
