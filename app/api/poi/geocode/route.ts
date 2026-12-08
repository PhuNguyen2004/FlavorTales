import { NextRequest, NextResponse } from "next/server";
import { cookies } from "next/headers";

const API_BASE =
  process.env.INTERNAL_API_BASE_URL ??
  process.env.NEXT_PUBLIC_API_BASE_URL ??
  "http://localhost:8080";

/**
 * GET /api/poi/geocode?q=...  →  backend GET /api/poi/geocode?q=...
 * Proxies address search (Nominatim/OpenStreetMap) through the backend so the
 * browser never needs to reach openstreetmap.org directly — some vendor
 * networks/ISPs fail to resolve that domain, which silently broke the map
 * picker's address search.
 */
export async function GET(request: NextRequest) {
  const cookieStore = await cookies();
  const accessToken = cookieStore.get("access_token")?.value;

  if (!accessToken) {
    return NextResponse.json(
      { success: false, message: "Session expired" },
      { status: 401 }
    );
  }

  const query = request.nextUrl.searchParams.get("q") ?? "";

  const res = await fetch(
    `${API_BASE}/api/poi/geocode?q=${encodeURIComponent(query)}`,
    {
      method: "GET",
      headers: { Authorization: `Bearer ${accessToken}` },
    }
  );

  const json = await res.json();
  return NextResponse.json(json, { status: res.status });
}
