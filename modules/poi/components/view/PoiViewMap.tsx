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

/** Read-only Leaflet map used in the POI detail view. Uses the standard
 *  OpenStreetMap raster tiles (widely reachable) instead of the Esri
 *  `arcgisonline.com` tiles used by MapPicker — that host is blocked/
 *  unreachable on some networks, which made tiles fail to load and show
 *  the browser's broken-image placeholder — and instead of the old
 *  `export/embed.html` iframe, which is often rate-limited and renders
 *  blank. */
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
        attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
        url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
        subdomains="abc"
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
