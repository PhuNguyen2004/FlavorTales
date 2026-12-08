package com.flavortales.poi.controller;

import com.flavortales.common.dto.ApiResponse;
import com.flavortales.poi.dto.CreatePoiRequest;
import com.flavortales.poi.dto.GeocodeResultDto;
import com.flavortales.poi.dto.PoiResponse;
import com.flavortales.poi.dto.UpdatePoiRequest;
import com.flavortales.poi.entity.PoiStatus;
import com.flavortales.poi.service.GeocodingService;
import com.flavortales.poi.service.PoiService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * FR-PM-001: POI Management endpoints.
 *
 * <p>All routes require a valid JWT (enforced globally by SecurityConfig).
 * Vendor-only actions additionally verify the {@code ROLE_vendor} authority
 * carried in the JWT.
 */
@RestController
@RequestMapping("/api/poi")
@RequiredArgsConstructor
public class PoiController {

    private final PoiService poiService;
    private final GeocodingService geocodingService;

    /**
     * POST /api/poi
     * Atomically creates a new POI + shop profile for the authenticated vendor.
     * Both are saved with status=pending and admin is notified for review.
     */
    @PostMapping
    public ResponseEntity<ApiResponse<PoiResponse>> createPoi(
            @Valid @RequestBody CreatePoiRequest request,
            Authentication authentication) {

        if (!hasRole(authentication, "ROLE_vendor")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Only vendors can create POIs"));
        }

        String vendorEmail = authentication.getName();
        PoiResponse response = poiService.createPoi(request, vendorEmail);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Tạo gian hàng thành công, đang chờ duyệt", response));
    }

    /**
     * GET /api/poi/my
     * Returns only the POIs that belong to the authenticated vendor's shops.
     */
    @GetMapping("/my")
    public ResponseEntity<ApiResponse<List<PoiResponse>>> getMyPois(
            Authentication authentication) {

        if (!hasRole(authentication, "ROLE_vendor")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Only vendors can access this resource"));
        }

        String vendorEmail = authentication.getName();
        List<PoiResponse> pois = poiService.getMyPois(vendorEmail);
        return ResponseEntity.ok(ApiResponse.success("Your POIs retrieved", pois));
    }

    /**
     * GET /api/poi/{poiId}
     * Returns a single POI belonging to the authenticated vendor.
     * Used by the edit form to pre-populate current values.
     */
    @GetMapping("/{poiId}")
    public ResponseEntity<ApiResponse<PoiResponse>> getPoiById(
            @PathVariable Integer poiId,
            Authentication authentication) {

        if (!hasRole(authentication, "ROLE_vendor")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Only vendors can access this resource"));
        }

        String vendorEmail = authentication.getName();
        PoiResponse response = poiService.getPoiById(poiId, vendorEmail);
        return ResponseEntity.ok(ApiResponse.success("POI retrieved", response));
    }

    /**
     * PUT /api/poi/{poiId}
     * Updates the POI owned by the authenticated vendor (FR-PM-004).
     * All request fields are optional; omitted fields retain their current value.
     */
    @PutMapping("/{poiId}")
    public ResponseEntity<ApiResponse<PoiResponse>> updatePoi(
            @PathVariable Integer poiId,
            @Valid @RequestBody UpdatePoiRequest request,
            Authentication authentication) {

        if (!hasRole(authentication, "ROLE_vendor")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Only vendors can update POIs"));
        }

        String vendorEmail = authentication.getName();
        PoiResponse response = poiService.updatePoi(poiId, request, vendorEmail);
        return ResponseEntity.ok(ApiResponse.success("POI updated successfully", response));
    }

    /**
     * GET /api/poi
     * Returns all active POIs (Redis read-through to slave DB).
     */
    @GetMapping
    public ResponseEntity<ApiResponse<List<PoiResponse>>> getActivePois() {
        List<PoiResponse> pois = poiService.getActivePois();
        return ResponseEntity.ok(ApiResponse.success("Active POIs retrieved", pois));
    }

    /**
     * DELETE /api/poi/{poiId}?hard=false
     * Soft-deletes (default) or hard-deletes the POI owned by the authenticated vendor.
     * Soft delete: sets status=deleted and deleted_at timestamp (recoverable within 30 days).
     * Hard delete: permanently removes the POI row.
     */
    @DeleteMapping("/{poiId}")
    public ResponseEntity<ApiResponse<Void>> deletePoi(
            @PathVariable Integer poiId,
            @RequestParam(name = "hard", defaultValue = "false") boolean hardDelete,
            Authentication authentication) {

        if (!hasRole(authentication, "ROLE_vendor")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Only vendors can delete POIs"));
        }

        String vendorEmail = authentication.getName();
        poiService.deletePoi(poiId, vendorEmail, hardDelete);

        String message = hardDelete
                ? "POI permanently deleted"
                : "POI deleted successfully";
        return ResponseEntity.ok(ApiResponse.success(message, null));
    }

    /**
     * POST /api/poi/{poiId}/like
     * Increments likes_count for the POI (idempotent per session).
     * Public endpoint — no JWT required; session identified via X-Session-Id header.
     */
    @PostMapping("/{poiId}/like")
    public ResponseEntity<ApiResponse<Integer>> likePoi(
            @PathVariable Integer poiId,
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId) {

        if (sessionId == null || sessionId.isBlank()) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Session ID required"));
        }
        int likesCount = poiService.likePoi(poiId, sessionId);
        return ResponseEntity.ok(ApiResponse.success("Liked", likesCount));
    }

    /**
     * DELETE /api/poi/{poiId}/like
     * Decrements likes_count for the POI (idempotent).
     * Public endpoint — no JWT required; session identified via X-Session-Id header.
     */
    @DeleteMapping("/{poiId}/like")
    public ResponseEntity<ApiResponse<Integer>> unlikePoi(
            @PathVariable Integer poiId,
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId) {

        if (sessionId == null || sessionId.isBlank()) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Session ID required"));
        }
        int likesCount = poiService.unlikePoi(poiId, sessionId);
        return ResponseEntity.ok(ApiResponse.success("Unliked", likesCount));
    }

    /**
     * GET /api/poi/admin/stats
     * Returns aggregate stats for the admin dashboard.
     * Requires ROLE_admin (enforced by SecurityConfig).
     */
    @GetMapping("/admin/stats")
    public ResponseEntity<ApiResponse<Map<String, Long>>> getPoiStats() {
        long activePois = poiService.countByStatus(PoiStatus.active);
        return ResponseEntity.ok(ApiResponse.success("POI stats retrieved", Map.of("activePois", activePois)));
    }

    /**
     * GET /api/poi/geocode?q=...
     * Server-side proxy for address search (Nominatim/OpenStreetMap), used by
     * the vendor map picker. Proxying avoids client-side DNS/network issues
     * some vendors hit when calling openstreetmap.org directly from the browser.
     */
    @GetMapping("/geocode")
    public ResponseEntity<ApiResponse<List<GeocodeResultDto>>> geocode(
            @RequestParam("q") String query) {

        if (query == null || query.isBlank()) {
            return ResponseEntity.ok(ApiResponse.success("Empty query", List.of()));
        }

        try {
            List<GeocodeResultDto> results = geocodingService.search(query);
            return ResponseEntity.ok(ApiResponse.success("Geocode results retrieved", results));
        } catch (GeocodingService.GeocodingUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.error("Không thể kết nối đến dịch vụ tìm kiếm địa chỉ"));
        }
    }

    // ── Helper ────────────────────────────────────────────────────────────────

    private boolean hasRole(Authentication auth, String role) {
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> role.equals(a.getAuthority()));
    }
}
