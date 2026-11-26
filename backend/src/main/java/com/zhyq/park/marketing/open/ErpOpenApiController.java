package com.zhyq.park.marketing.open;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.marketing.entity.MktWarehouseErp;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 云仓 ERP 开放接口(PARK-MKT-001 §5.3)。permitAll(见 SecurityConfig),自带 HMAC 验签。
 * 响应不走 Result 包装,按契约返回 {"ok":true,...} / 400 {"ok":false,"code","msg"}。
 * 重复事件返回 200(幂等);验签失败一律 400 并记 crm_erp_sync_log。
 */
@Slf4j
@Tag(name = "开放接口-云仓 ERP")
@RestController
@RequestMapping("/open/v1/erp")
@RequiredArgsConstructor
public class ErpOpenApiController {

    private static final int BATCH_MAX = 500;

    private final ErpSignatureService signatureService;
    private final ErpOrderIngestService ingestService;
    private final ObjectMapper objectMapper;

    @Operation(summary = "订单事件(created/paid/shipped/returned/refunded/cancelled)")
    @PostMapping("/order-event")
    public ResponseEntity<Map<String, Object>> orderEvent(@RequestHeader(value = "X-App-Id", required = false) String appId,
                                                          @RequestHeader(value = "X-Timestamp", required = false) String ts,
                                                          @RequestHeader(value = "X-Nonce", required = false) String nonce,
                                                          @RequestHeader(value = "X-Signature", required = false) String sig,
                                                          @RequestBody String body) {
        String digest = ErpSignatureService.sha256Hex(body);
        ErpSignatureService.VerifyResult v = signatureService.verify(appId, ts, nonce, sig, body);
        if (v instanceof ErpSignatureService.Fail f) {
            ingestService.logRejected(appId, f.code(), f.message(), digest);
            return ResponseEntity.badRequest().body(fail(f.code(), f.message()));
        }
        MktWarehouseErp cred = ((ErpSignatureService.Ok) v).credential();
        JsonNode ev;
        try {
            ev = objectMapper.readTree(body);
        } catch (Exception e) {
            ingestService.logRejected(appId, "BAD_PAYLOAD", "JSON 解析失败", digest);
            return ResponseEntity.badRequest().body(fail("BAD_PAYLOAD", "JSON 解析失败"));
        }
        ErpOrderIngestService.IngestResult r = ingestService.ingest(cred, ev, digest);
        if (r.auditAfterRollback()) ingestService.logRolledBackFailure(cred, ev, digest, r);
        return r.ok() ? ResponseEntity.ok(ok(r)) : ResponseEntity.badRequest().body(fail(r.code(), r.msg()));
    }

    @Operation(summary = "批量事件(≤ 500 条,逐条返回)")
    @PostMapping("/orders/batch")
    public ResponseEntity<Map<String, Object>> batch(@RequestHeader(value = "X-App-Id", required = false) String appId,
                                                     @RequestHeader(value = "X-Timestamp", required = false) String ts,
                                                     @RequestHeader(value = "X-Nonce", required = false) String nonce,
                                                     @RequestHeader(value = "X-Signature", required = false) String sig,
                                                     @RequestBody String body) {
        String digest = ErpSignatureService.sha256Hex(body);
        ErpSignatureService.VerifyResult v = signatureService.verify(appId, ts, nonce, sig, body);
        if (v instanceof ErpSignatureService.Fail f) {
            ingestService.logRejected(appId, f.code(), f.message(), digest);
            return ResponseEntity.badRequest().body(fail(f.code(), f.message()));
        }
        MktWarehouseErp cred = ((ErpSignatureService.Ok) v).credential();
        JsonNode arr;
        try {
            arr = objectMapper.readTree(body);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(fail("BAD_PAYLOAD", "JSON 解析失败"));
        }
        if (!arr.isArray() || arr.size() > BATCH_MAX) {
            return ResponseEntity.badRequest().body(fail("BAD_PAYLOAD", "须为数组且 ≤ " + BATCH_MAX + " 条"));
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (JsonNode ev : arr) {
            String eventDigest = ErpSignatureService.sha256Hex(ev.toString());
            ErpOrderIngestService.IngestResult r = ingestService.ingest(cred, ev, eventDigest);
            if (r.auditAfterRollback()) ingestService.logRolledBackFailure(cred, ev, eventDigest, r);
            Map<String, Object> m = r.ok() ? ok(r) : fail(r.code(), r.msg());
            m.put("order_no", ev.path("order_no").asText(null));
            results.add(m);
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        resp.put("results", results);
        return ResponseEntity.ok(resp);
    }

    @Operation(summary = "STD-09 v1.2 每日在库卡板与客退增值日快照上报")
    @PostMapping("/pallet-daily")
    public ResponseEntity<Map<String, Object>> palletDaily(@RequestHeader(value = "X-App-Id", required = false) String appId,
                                                           @RequestHeader(value = "X-Timestamp", required = false) String ts,
                                                           @RequestHeader(value = "X-Nonce", required = false) String nonce,
                                                           @RequestHeader(value = "X-Signature", required = false) String sig,
                                                           @RequestBody String body) {
        String digest = ErpSignatureService.sha256Hex(body);
        ErpSignatureService.VerifyResult v = signatureService.verify(appId, ts, nonce, sig, body);
        if (v instanceof ErpSignatureService.Fail f) {
            ingestService.logRejected(appId, f.code(), f.message(), digest);
            return ResponseEntity.badRequest().body(fail(f.code(), f.message()));
        }
        MktWarehouseErp cred = ((ErpSignatureService.Ok) v).credential();
        JsonNode snap;
        try {
            snap = objectMapper.readTree(body);
        } catch (Exception e) {
            ingestService.logRejected(appId, "BAD_PAYLOAD", "JSON 解析失败", digest);
            return ResponseEntity.badRequest().body(fail("BAD_PAYLOAD", "JSON 解析失败"));
        }
        ErpOrderIngestService.IngestResult r = ingestService.ingestPalletDaily(cred, snap, digest);
        if (r.auditAfterRollback()) ingestService.logRolledBackFailure(cred, snap, digest, r);
        return r.ok() ? ResponseEntity.ok(ok(r)) : ResponseEntity.badRequest().body(fail(r.code(), r.msg()));
    }

    @Operation(summary = "HTTP 连通与时间自检；不更新云仓 ERP 连接状态")
    @GetMapping("/ping")
    public Map<String, Object> ping() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("server_time", System.currentTimeMillis() / 1000);
        return m;
    }

    @Operation(summary = "契约:当前版本与字段(需验签,body 为空串)")
    @GetMapping("/contract")
    public ResponseEntity<Map<String, Object>> contract(@RequestHeader(value = "X-App-Id", required = false) String appId,
                                                        @RequestHeader(value = "X-Timestamp", required = false) String ts,
                                                        @RequestHeader(value = "X-Nonce", required = false) String nonce,
                                                        @RequestHeader(value = "X-Signature", required = false) String sig) {
        ErpSignatureService.VerifyResult v = signatureService.verify(appId, ts, nonce, sig, "");
        if (v instanceof ErpSignatureService.Fail f) {
            return ResponseEntity.badRequest().body(fail(f.code(), f.message()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("version", "1.2");
        m.put("compatible_versions", List.of("1.1", "1.2"));
        m.put("events", List.of("order.created", "order.paid", "order.shipped", "order.returned", "order.refunded", "order.cancelled"));
        m.put("required", List.of("event", "order_no", "occurred_at", "warehouse_code", "customer_code"));
        m.put("shipped_required", List.of("qty", "packages", "logistics.tracking_no"));
        m.put("v1_2_optional_fields", List.of("logistics.carrier", "logistics.dest_province", "logistics.actual_weight_kg",
                "logistics.length_cm", "logistics.width_cm", "logistics.height_cm", "logistics.box_code", "logistics.protective_bu"));
        m.put("pallet_daily_endpoint", "/open/v1/erp/pallet-daily");
        m.put("signature", "hex(HMAC-SHA256(secret, X-Timestamp + \"\\n\" + X-Nonce + \"\\n\" + body))");
        m.put("doc", "docs/standards/STD-09-云仓ERP数据对接契约-v1.2.md");
        return ResponseEntity.ok(m);
    }

    private static Map<String, Object> ok(ErpOrderIngestService.IngestResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("order_id", r.orderId());
        m.put("attributed", r.attributed());
        m.put("status", r.status());
        m.put("sandbox", r.sandbox());
        if (r.dispatchLocked()) m.put("dispatch_locked", true);
        if (r.code() != null) m.put("code", r.code());
        if (r.msg() != null) m.put("msg", r.msg());
        return m;
    }

    private static Map<String, Object> fail(String code, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("code", code);
        m.put("msg", msg);
        return m;
    }
}
