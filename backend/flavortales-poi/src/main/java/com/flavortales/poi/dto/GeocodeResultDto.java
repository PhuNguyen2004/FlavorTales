package com.flavortales.poi.dto;

/**
 * A single geocoding candidate returned by the Nominatim proxy.
 */
public record GeocodeResultDto(String displayName, double lat, double lon) {
}
