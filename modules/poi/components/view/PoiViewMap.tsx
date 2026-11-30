"use client";

import { memo, useEffect } from "react";
import { MapContainer, TileLayer, Marker, Circle } from "react-leaflet";
import L from "leaflet";
import "leaflet/dist/leaflet.css";

// ── Fix Leaflet's broken default icon in webpack / Next.js ────────────────────

function useFixLeafletIcons() {
  useEffect(() => {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    delete (L.Icon.Default.prototype as any)._getIconUrl;
    L.Icon.Default.mergeOptions({
      iconUrl: "/marker-icon.png",
      iconRetinaUrl: "/marker-icon-2x.png",
      shadowUrl: "/marker-shadow.png",
    });
  }, []);
}

interface Props {
  lat: number;
  lng: number;
  radius: number;
  name: string;
}

/** Read-only Leaflet map used in the POI detail view — mirrors the tile
 *  source / icon fix used by MapPicker so it renders reliably instead of
 *  relying on the OpenStreetMap `export/embed.html` iframe, which is often
 *  blocked or rate-limited and renders blank. */
export default memo(function PoiViewMap({ lat, lng, radius, name }: Props) {
  useFixLeafletIcons();

  const position: [number, number] = [lat, lng];

  return (
    <MapContainer
      center={position}
      zoom={17}
      style={{ height: "100%", width: "100%" }}
      scrollWheelZoom={false}
      attributionControl={false}
    >
      <TileLayer
        attribution="Tiles &copy; Esri &mdash; Source: Esri, HERE, Garmin, OpenStreetMap contributors"
        url="https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/{z}/{y}/{x}"
      />
      <Marker position={position} />
      <Circle
        center={position}
        radius={radius}
        pathOptions={{
          color: "#ea580c",
          weight: 2,
          fillColor: "#fb923c",
          fillOpacity: 0.25,
        }}
        interactive={false}
      />
    </MapContainer>
  );
});
