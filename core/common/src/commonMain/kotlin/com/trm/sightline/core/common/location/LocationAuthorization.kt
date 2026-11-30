package com.trm.sightline.core.common.location

enum class LocationAuthorization {
  NotDetermined,
  Granted,
  Denied,
  Restricted,
}

val LocationAuthorization.isDeniedOrRestricted: Boolean
  get() = this == LocationAuthorization.Denied || this == LocationAuthorization.Restricted
