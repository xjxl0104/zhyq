package com.zhyq.park.crm.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.config.MyMetaObjectHandler;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.service.MktConnectorHubService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * 招商地图地址联想与逆地理编码代理：
 * 1. 优先调用高德开放平台 Web 服务 REST API（若已在外部连接器 AMAP_LBS 或环境变量配置 webServiceKey）；
 * 2. 若未配置高德 Web 服务 Key，自动降级至 OpenStreetMap Nominatim / Photon 开放地理编码服务，
 *    并执行标准 WGS-84 ↔ GCJ-02 火星坐标精准纠偏，确保高德底图落点准确、输入实时弹出联想列表。
 */
@Slf4j
@Tag(name = "招商-地图地址联想与逆编码")
@RestController
@RequestMapping("/crm/geo")
@RequiredArgsConstructor
public class CrmGeoController {

    private static final double PI = Math.PI;
    private static final double AXIS = 6378245.0;
    private static final double EE = 0.00669342162296594323;

    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private MktConnectorHubService connectorHub;

    private static final long FALLBACK_BUDGET_MS = 3200L;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Operation(summary = "读取前端高德 JS API 密钥配置（若后台已配置 AMAP_LBS）")
    @GetMapping("/js-config")
    public Result<Map<String, Object>> jsConfig() {
        Map<String, String> creds = loadAmapCreds();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("webJsKey", firstText(creds.get("webJsKey"), System.getenv("AMAP_WEB_JS_KEY")));
        out.put("securityJsCode", firstText(creds.get("securityJsCode"), System.getenv("AMAP_SECURITY_JS_CODE")));
        out.put("hasWebServiceKey", StringUtils.hasText(resolveWebServiceKey(creds)));
        return Result.ok(out);
    }

    @Operation(summary = "实时地址输入联想（高德 Web 服务优先，自动回退开放地理编码 + GCJ-02 纠偏）")
    @GetMapping("/tips")
    public Result<List<Map<String, Object>>> tips(
            @RequestParam("keyword") String keyword,
            @RequestParam(value = "city", required = false, defaultValue = "广州市") String city) {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.isEmpty()) {
            return Result.ok(List.of());
        }
        String effCity = (city == null || city.isBlank() || "全国".equals(city.trim())) ? "" : city.trim();

        Map<String, String> creds = loadAmapCreds();
        String webKey = resolveWebServiceKey(creds);

        // 1. 优先高德 Web 服务 InputTips + PlaceText
        if (StringUtils.hasText(webKey)) {
            List<Map<String, Object>> amapTips = queryAmapInputTips(webKey, kw, effCity);
            if (!amapTips.isEmpty()) {
                return Result.ok(amapTips);
            }
            List<Map<String, Object>> amapText = queryAmapPlaceText(webKey, kw, effCity);
            if (!amapText.isEmpty()) {
                return Result.ok(amapText);
            }
        }

        // 2. 降级 Nominatim / Photon（压缩超时与总预算 ≤ 3.2s，防止海外网络不通拖死前端 8s 超时）
        long deadlineMs = System.currentTimeMillis() + FALLBACK_BUDGET_MS;
        List<Map<String, Object>> nom = List.of();
        if (StringUtils.hasText(effCity) && !kw.contains(effCity.replace("市", ""))) {
            nom = queryNominatim(effCity + " " + kw, remainingTimeoutMs(deadlineMs));
        }
        if (nom.isEmpty() && remainingTimeoutMs(deadlineMs) >= 800) {
            nom = queryNominatim(kw, remainingTimeoutMs(deadlineMs));
        }
        if (!nom.isEmpty()) {
            return Result.ok(nom);
        }

        // 3. 兜底 Photon（仅当预算充足时发起）
        if (remainingTimeoutMs(deadlineMs) >= 800) {
            List<Map<String, Object>> photon = queryPhoton(
                    StringUtils.hasText(effCity) ? (effCity + " " + kw) : kw, remainingTimeoutMs(deadlineMs));
            return Result.ok(photon);
        }
        return Result.ok(List.of());
    }

    @Operation(summary = "逆地理编码（GCJ-02 坐标 -> 中文地址与行政区）")
    @GetMapping("/regeo")
    public Result<Map<String, Object>> regeo(@RequestParam("lng") double lng, @RequestParam("lat") double lat) {
        Map<String, String> creds = loadAmapCreds();
        String webKey = resolveWebServiceKey(creds);
        if (StringUtils.hasText(webKey)) {
            Map<String, Object> amap = queryAmapRegeo(webKey, lng, lat);
            if (amap != null && StringUtils.hasText(String.valueOf(amap.getOrDefault("address", "")))) {
                return Result.ok(amap);
            }
        }
        double[] wgs = gcj02ToWgs84(lng, lat);
        Map<String, Object> nom = queryNominatimReverse(wgs[0], wgs[1], 2200L);
        if (nom != null) {
            return Result.ok(nom);
        }
        return Result.ok(Map.of("address", "", "district", "", "region", ""));
    }

    // ---- 高德 Web 服务 REST API ----

    private List<Map<String, Object>> queryAmapInputTips(String key, String kw, String city) {
        try {
            StringBuilder sb = new StringBuilder("https://restapi.amap.com/v3/assistant/inputtips?key=")
                    .append(enc(key))
                    .append("&keywords=").append(enc(kw))
                    .append("&datatype=all");
            if (StringUtils.hasText(city)) {
                sb.append("&city=").append(enc(city));
            }
            JsonNode root = getJson(sb.toString());
            if (root == null || !"1".equals(root.path("status").asText())) return List.of();
            JsonNode tips = root.path("tips");
            if (!tips.isArray()) return List.of();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode t : tips) {
                String loc = t.path("location").asText("");
                double[] pt = parseLngLat(loc);
                if (pt == null) continue;
                String name = t.path("name").asText("").trim();
                if (name.isEmpty()) continue;
                String district = t.path("district").asText("").trim();
                String addr = t.path("address").isTextual() ? t.path("address").asText("").trim() : "";
                out.add(buildPoi(name, addr, district, pt[0], pt[1], "AMAP"));
                if (out.size() >= 8) break;
            }
            return out;
        } catch (Exception e) {
            log.debug("Amap inputtips failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<Map<String, Object>> queryAmapPlaceText(String key, String kw, String city) {
        try {
            StringBuilder sb = new StringBuilder("https://restapi.amap.com/v3/place/text?key=")
                    .append(enc(key))
                    .append("&keywords=").append(enc(kw))
                    .append("&offset=8&page=1");
            if (StringUtils.hasText(city)) {
                sb.append("&city=").append(enc(city));
            }
            JsonNode root = getJson(sb.toString());
            if (root == null || !"1".equals(root.path("status").asText())) return List.of();
            JsonNode pois = root.path("pois");
            if (!pois.isArray()) return List.of();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode p : pois) {
                double[] pt = parseLngLat(p.path("location").asText(""));
                if (pt == null) continue;
                String name = p.path("name").asText("").trim();
                if (name.isEmpty()) continue;
                String cityName = p.path("cityname").asText("").trim();
                String adName = p.path("adname").asText("").trim();
                String district = (cityName + adName).trim();
                String addr = p.path("address").isTextual() ? p.path("address").asText("").trim() : "";
                out.add(buildPoi(name, addr, district, pt[0], pt[1], "AMAP"));
                if (out.size() >= 8) break;
            }
            return out;
        } catch (Exception e) {
            log.debug("Amap place/text failed: {}", e.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> queryAmapRegeo(String key, double lng, double lat) {
        try {
            String url = "https://restapi.amap.com/v3/geocode/regeo?key=" + enc(key)
                    + "&location=" + lng + "," + lat + "&radius=500&extensions=base";
            JsonNode root = getJson(url);
            if (root == null || !"1".equals(root.path("status").asText())) return null;
            JsonNode regeo = root.path("regeocode");
            String addr = regeo.path("formatted_address").asText("").trim();
            JsonNode comp = regeo.path("addressComponent");
            String city = comp.path("city").isTextual() ? comp.path("city").asText("") : comp.path("province").asText("");
            String district = comp.path("district").isTextual() ? comp.path("district").asText("") : "";
            return Map.of("address", addr, "district", district, "region", (city + district).trim());
        } catch (Exception e) {
            return null;
        }
    }

    // ---- 开放地理编码降级（Nominatim / Photon + WGS84->GCJ02 精准纠偏）----

    private List<Map<String, Object>> queryNominatim(String q, long timeoutMs) {
        if (timeoutMs < 500) return List.of();
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=8&countrycodes=cn&accept-language=zh-CN&q="
                    + enc(q);
            JsonNode root = getJson(url, Math.min(timeoutMs, 2000L));
            if (root == null || !root.isArray()) return List.of();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode item : root) {
                double wgsLon = item.path("lon").asDouble(Double.NaN);
                double wgsLat = item.path("lat").asDouble(Double.NaN);
                if (Double.isNaN(wgsLon) || Double.isNaN(wgsLat)) continue;
                double[] gcj = wgs84ToGcj02(wgsLon, wgsLat);
                String name = item.path("name").asText("").trim();
                String display = item.path("display_name").asText("").trim();
                if (name.isEmpty() && !display.isEmpty()) {
                    name = display.split(",")[0].trim();
                }
                if (name.isEmpty()) continue;
                JsonNode a = item.path("address");
                String city = firstText(a.path("city").asText(""), a.path("state").asText(""));
                String dist = firstText(a.path("county").asText(""), a.path("city_district").asText(""),
                        a.path("suburb").asText(""), a.path("district").asText(""));
                String road = firstText(a.path("road").asText(""), a.path("pedestrian").asText(""),
                        a.path("neighbourhood").asText(""));
                String house = a.path("house_number").asText("").trim();
                String fullDistrict = (city + dist).trim();
                String addr = StringUtils.hasText(road) ? (road + house) : shortenDisplay(display, name);
                out.add(buildPoi(name, addr, fullDistrict, gcj[0], gcj[1], "OSM"));
                if (out.size() >= 8) break;
            }
            return out;
        } catch (Exception e) {
            log.debug("Nominatim search failed for {}: {}", q, e.getMessage());
            return List.of();
        }
    }

    private List<Map<String, Object>> queryPhoton(String q, long timeoutMs) {
        if (timeoutMs < 500) return List.of();
        try {
            String url = "https://photon.komoot.io/api/?limit=8&lat=23.1292&lon=113.2644&q=" + enc(q);
            JsonNode root = getJson(url, Math.min(timeoutMs, 2000L));
            if (root == null || !root.path("features").isArray()) return List.of();
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode feat : root.path("features")) {
                JsonNode coords = feat.path("geometry").path("coordinates");
                if (!coords.isArray() || coords.size() < 2) continue;
                double[] gcj = wgs84ToGcj02(coords.get(0).asDouble(), coords.get(1).asDouble());
                JsonNode p = feat.path("properties");
                String name = firstText(p.path("name").asText(""), p.path("street").asText(""));
                if (name.isEmpty()) continue;
                String city = firstText(p.path("city").asText(""), p.path("state").asText(""));
                String dist = firstText(p.path("district").asText(""), p.path("county").asText(""));
                String addr = firstText(p.path("street").asText(""), p.path("locality").asText(""));
                out.add(buildPoi(name, addr, (city + dist).trim(), gcj[0], gcj[1], "PHOTON"));
                if (out.size() >= 8) break;
            }
            return out;
        } catch (Exception e) {
            log.debug("Photon search failed for {}: {}", q, e.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> queryNominatimReverse(double wgsLon, double wgsLat, long timeoutMs) {
        if (timeoutMs < 500) return null;
        try {
            String url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&addressdetails=1&accept-language=zh-CN&lon="
                    + wgsLon + "&lat=" + wgsLat;
            JsonNode root = getJson(url, Math.min(timeoutMs, 2200L));
            if (root == null) return null;
            JsonNode a = root.path("address");
            String prov = a.path("state").asText("").trim();
            String city = firstText(a.path("city").asText(""), prov);
            String dist = firstText(a.path("county").asText(""), a.path("city_district").asText(""), a.path("suburb").asText(""));
            String road = firstText(a.path("road").asText(""), a.path("neighbourhood").asText(""));
            String house = a.path("house_number").asText("").trim();
            String name = root.path("name").asText("").trim();
            StringBuilder addr = new StringBuilder();
            if (StringUtils.hasText(city)) addr.append(city);
            if (StringUtils.hasText(dist) && !dist.equals(city)) addr.append(dist);
            if (StringUtils.hasText(road)) addr.append(road).append(house);
            if (StringUtils.hasText(name) && !addr.toString().contains(name)) addr.append(name);
            String finalAddr = !addr.isEmpty() ? addr.toString() : root.path("display_name").asText("");
            return Map.of("address", finalAddr, "district", dist, "region", (city + dist).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static long remainingTimeoutMs(long deadlineMs) {
        return Math.max(0L, deadlineMs - System.currentTimeMillis());
    }

    private JsonNode getJson(String url) throws Exception {
        return getJson(url, 4000L);
    }

    private JsonNode getJson(String url, long timeoutMs) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(500L, timeoutMs)))
                .header("User-Agent", "ZhyqSmartPark/1.0 (https://zhyq.aoleplat.com)")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300 || !StringUtils.hasText(resp.body())) {
            return null;
        }
        return objectMapper.readTree(resp.body());
    }

    private Map<String, String> loadAmapCreds() {
        if (connectorHub == null) return Map.of();
        try {
            Map<String, String> m = connectorHub.activeCredentials(MyMetaObjectHandler.DEFAULT_TENANT_ID, "AMAP_LBS");
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String resolveWebServiceKey(Map<String, String> creds) {
        return firstText(creds.get("webServiceKey"), System.getenv("AMAP_WEB_SERVICE_KEY"), System.getenv("AMAP_WEB_KEY"));
    }

    private static Map<String, Object> buildPoi(String name, String address, String district, double lng, double lat, String source) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("address", address);
        m.put("district", district);
        m.put("lng", Math.round(lng * 1_000_000.0) / 1_000_000.0);
        m.put("lat", Math.round(lat * 1_000_000.0) / 1_000_000.0);
        m.put("source", source);
        return m;
    }

    private static double[] parseLngLat(String s) {
        if (!StringUtils.hasText(s) || !s.contains(",")) return null;
        String[] parts = s.split(",");
        if (parts.length != 2) return null;
        try {
            double lng = Double.parseDouble(parts[0].trim());
            double lat = Double.parseDouble(parts[1].trim());
            return new double[]{lng, lat};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String shortenDisplay(String display, String name) {
        if (!StringUtils.hasText(display)) return "";
        String[] parts = display.split(",");
        List<String> kept = new ArrayList<>();
        for (int i = parts.length - 1; i >= 0; i--) {
            String p = parts[i].trim();
            if (p.isEmpty() || "中国".equals(p) || p.matches("^\\d{6}$") || p.equals(name)) continue;
            kept.add(p);
            if (kept.size() >= 3) break;
        }
        return String.join("", kept);
    }

    private static String firstText(String... values) {
        for (String v : values) {
            if (StringUtils.hasText(v)) return v.trim();
        }
        return "";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    // ---- 标准 WGS-84 ↔ GCJ-02 火星坐标转换 ----

    static double[] wgs84ToGcj02(double lon, double lat) {
        if (outOfChina(lon, lat)) return new double[]{lon, lat};
        double[] d = delta(lon, lat);
        return new double[]{lon + d[0], lat + d[1]};
    }

    static double[] gcj02ToWgs84(double lon, double lat) {
        if (outOfChina(lon, lat)) return new double[]{lon, lat};
        double[] d = delta(lon, lat);
        return new double[]{lon - d[0], lat - d[1]};
    }

    private static boolean outOfChina(double lon, double lat) {
        return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271;
    }

    private static double[] delta(double lon, double lat) {
        double dLat = transformLat(lon - 105.0, lat - 35.0);
        double dLon = transformLon(lon - 105.0, lat - 35.0);
        double radLat = lat / 180.0 * PI;
        double magic = Math.sin(radLat);
        magic = 1 - EE * magic * magic;
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((AXIS * (1 - EE)) / (magic * sqrtMagic) * PI);
        dLon = (dLon * 180.0) / (AXIS / sqrtMagic * Math.cos(radLat) * PI);
        return new double[]{dLon, dLat};
    }

    private static double transformLat(double x, double y) {
        double ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(y * PI) + 40.0 * Math.sin(y / 3.0 * PI)) * 2.0 / 3.0;
        ret += (160.0 * Math.sin(y / 12.0 * PI) + 320 * Math.sin(y * PI / 30.0)) * 2.0 / 3.0;
        return ret;
    }

    private static double transformLon(double x, double y) {
        double ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
        ret += (20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0 / 3.0;
        ret += (20.0 * Math.sin(x * PI) + 40.0 * Math.sin(x / 3.0 * PI)) * 2.0 / 3.0;
        ret += (150.0 * Math.sin(x / 12.0 * PI) + 300.0 * Math.sin(x / 30.0 * PI)) * 2.0 / 3.0;
        return ret;
    }
}
