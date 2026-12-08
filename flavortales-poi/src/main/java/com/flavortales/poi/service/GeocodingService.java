package com.flavortales.poi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flavortales.poi.dto.GeocodeResultDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Server-side proxy for the Nominatim/OpenStreetMap geocoding search API.
 *
 * <p>Calling Nominatim directly from the browser is unreliable for some
 * vendors (ISP-level DNS/network blocking of openstreetmap.org domains has
 * been observed in production), so the vendor create/edit POI map picker
 * calls this backend endpoint instead, which performs the lookup from the
 * server and forwards sanitized results.
 *
 * <p>Some ISPs (confirmed in production: VNPT) block DNS resolution of
 * {@code *.openstreetmap.org} specifically while leaving the rest of the
 * internet reachable — TLS connections to the correct IP succeed fine. When
 * the system resolver fails, this service falls back to resolving the host
 * via Cloudflare's DNS-over-HTTPS endpoint (itself reached by IP literal, so
 * it needs no DNS) and connects directly to the resolved IP while keeping
 * the real hostname for TLS SNI / certificate validation and the HTTP
 * {@code Host} header — equivalent to {@code curl --resolve}.
 */
@Service
@Slf4j
public class GeocodingService {

    private static final String NOMINATIM_HOST = "nominatim.openstreetmap.org";
    private static final String DOH_ENDPOINT = "https://1.1.1.1/dns-query";
    private static final String USER_AGENT = "FlavorTales/1.0 (POI address search)";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .build();
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Searches for addresses matching {@code query}, restricted to Vietnam.
     *
     * @param query free-text address/place query
     * @return up to 5 candidate results; empty list if nothing matches
     * @throws GeocodingUnavailableException if Nominatim cannot be reached or errors out
     */
    public List<GeocodeResultDto> search(String query) {
        String encodedQuery = java.net.URLEncoder.encode(query, StandardCharsets.UTF_8);
        String path = "/search?q=" + encodedQuery
                + "&format=json&limit=5&countrycodes=vn&accept-language=vi,en";

        try {
            return parseResults(fetchViaSystemDns("https://" + NOMINATIM_HOST + path));
        } catch (IOException e) {
            log.warn("System DNS/network call to {} failed ({}: {}), falling back to DNS-over-HTTPS",
                    NOMINATIM_HOST, e.getClass().getSimpleName(), e.getMessage());
            try {
                String ip = resolveViaDoH(NOMINATIM_HOST);
                return parseResults(fetchByIpWithSni(ip, NOMINATIM_HOST, path));
            } catch (IOException | InterruptedException fallbackEx) {
                if (fallbackEx instanceof InterruptedException) Thread.currentThread().interrupt();
                log.warn("DNS-over-HTTPS fallback failed for query '{}' ({}: {})",
                        query, fallbackEx.getClass().getSimpleName(), fallbackEx.getMessage());
                throw new GeocodingUnavailableException("Geocoding service unreachable: " + fallbackEx.getMessage());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeocodingUnavailableException("Geocoding request interrupted");
        }
    }

    /** Performs the request through the JVM's normal (system resolver) HTTP client. */
    private String fetchViaSystemDns(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(TIMEOUT)
                .header("Accept-Language", "vi,en")
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Nominatim returned HTTP " + response.statusCode());
        }
        return response.body();
    }

    /**
     * Resolves {@code host} to an IPv4 address using Cloudflare's DNS-over-HTTPS
     * endpoint (reached by IP literal, so it requires no DNS resolution itself).
     */
    private String resolveViaDoH(String host) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(DOH_ENDPOINT + "?name=" + host + "&type=A"))
                .timeout(TIMEOUT)
                .header("accept", "application/dns-json")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("DNS-over-HTTPS lookup failed: HTTP " + response.statusCode());
        }

        JsonNode root = objectMapper.readTree(response.body());
        for (JsonNode answer : root.path("Answer")) {
            if (answer.path("type").asInt() == 1) { // type 1 = A record
                return answer.path("data").asText();
            }
        }
        throw new IOException("No A record found for " + host);
    }

    /**
     * Opens a direct TLS connection to {@code ip}, presenting {@code host} as
     * the TLS SNI name / HTTP {@code Host} header (so certificate validation
     * and virtual-host routing on the server still work correctly).
     */
    private String fetchByIpWithSni(String ip, String host, String path) throws IOException {
        try (Socket plainSocket = new Socket()) {
            plainSocket.connect(new InetSocketAddress(ip, 443), (int) TIMEOUT.toMillis());
            plainSocket.setSoTimeout((int) TIMEOUT.toMillis());

            SSLSocketFactory sslFactory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (SSLSocket sslSocket = (SSLSocket) sslFactory.createSocket(plainSocket, host, 443, true)) {
                SSLParameters params = sslSocket.getSSLParameters();
                params.setServerNames(List.of(new SNIHostName(host)));
                params.setEndpointIdentificationAlgorithm("HTTPS");
                sslSocket.setSSLParameters(params);
                sslSocket.startHandshake();

                String httpRequest = "GET " + path + " HTTP/1.1\r\n"
                        + "Host: " + host + "\r\n"
                        + "User-Agent: " + USER_AGENT + "\r\n"
                        + "Accept-Language: vi,en\r\n"
                        + "Connection: close\r\n\r\n";
                sslSocket.getOutputStream().write(httpRequest.getBytes(StandardCharsets.UTF_8));
                sslSocket.getOutputStream().flush();

                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                InputStream in = sslSocket.getInputStream();
                byte[] chunk = new byte[4096];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    buffer.write(chunk, 0, n);
                }

                String raw = buffer.toString(StandardCharsets.UTF_8);
                int headerEnd = raw.indexOf("\r\n\r\n");
                if (headerEnd < 0) throw new IOException("Malformed HTTP response from " + host);

                String headers = raw.substring(0, headerEnd);
                String body = raw.substring(headerEnd + 4);
                String statusLine = headers.lines().findFirst().orElse("");
                if (!statusLine.contains(" 200 ")) {
                    throw new IOException("Unexpected HTTP status from " + host + ": " + statusLine);
                }
                if (headers.toLowerCase(Locale.ROOT).contains("transfer-encoding: chunked")) {
                    body = dechunk(body);
                }
                return body;
            }
        }
    }

    /** Minimal HTTP/1.1 chunked transfer-encoding decoder. */
    private String dechunk(String body) {
        StringBuilder out = new StringBuilder();
        int idx = 0;
        while (idx < body.length()) {
            int lineEnd = body.indexOf("\r\n", idx);
            if (lineEnd < 0) break;
            String sizeLine = body.substring(idx, lineEnd).trim();
            int semi = sizeLine.indexOf(';');
            String sizeHex = semi >= 0 ? sizeLine.substring(0, semi) : sizeLine;
            int size;
            try {
                size = Integer.parseInt(sizeHex.trim(), 16);
            } catch (NumberFormatException e) {
                break;
            }
            if (size == 0) break;
            int chunkStart = lineEnd + 2;
            int chunkEnd = Math.min(chunkStart + size, body.length());
            out.append(body, chunkStart, chunkEnd);
            idx = chunkEnd + 2; // skip the CRLF that terminates each chunk
        }
        return out.toString();
    }

    private List<GeocodeResultDto> parseResults(String body) throws IOException {
        List<GeocodeResultDto> results = new ArrayList<>();
        JsonNode root = objectMapper.readTree(body);
        if (root.isArray()) {
            for (JsonNode node : root) {
                String displayName = node.path("display_name").asText(null);
                String latStr = node.path("lat").asText(null);
                String lonStr = node.path("lon").asText(null);
                if (displayName == null || latStr == null || lonStr == null) {
                    continue;
                }
                try {
                    double lat = Double.parseDouble(latStr);
                    double lon = Double.parseDouble(lonStr);
                    results.add(new GeocodeResultDto(displayName, lat, lon));
                } catch (NumberFormatException ignored) {
                    // skip malformed entries rather than failing the whole request
                }
            }
        }
        return results;
    }

    /**
     * Thrown when the upstream Nominatim service cannot be reached or errors out.
     */
    public static class GeocodingUnavailableException extends RuntimeException {
        public GeocodingUnavailableException(String message) {
            super(message);
        }
    }
}
