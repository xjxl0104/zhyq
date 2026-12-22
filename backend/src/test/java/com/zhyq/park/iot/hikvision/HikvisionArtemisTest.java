package com.zhyq.park.iot.hikvision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.iot.controller.HikvisionCameraController;
import com.zhyq.park.iot.entity.Vendor;
import com.zhyq.park.iot.mapper.VendorMapper;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class HikvisionArtemisTest {

    @Test
    void buildsDeterministicArtemisSignatureHeaders() {
        Map<String, String> headers = HikvisionArtemisSigner.buildSignedHeaders(
                "POST",
                "/artemis/api/video/v2/cameras/previewURLs",
                null,
                "20123456",
                "testSecretKey123",
                "1700000000000",
                "11111111-2222-3333-4444-555555555555"
        );

        assertEquals("*/*", headers.get("Accept"));
        assertEquals("application/json", headers.get("Content-Type"));
        assertEquals("20123456", headers.get("x-ca-key"));
        assertEquals("x-ca-key,x-ca-nonce,x-ca-timestamp", headers.get("x-ca-signature-headers"));
        assertNotNull(headers.get("x-ca-signature"));
        assertFalse(headers.get("x-ca-signature").isBlank());

        String expectedCanonical = "POST\n*/*\napplication/json\n"
                + "x-ca-key:20123456\n"
                + "x-ca-nonce:11111111-2222-3333-4444-555555555555\n"
                + "x-ca-timestamp:1700000000000\n"
                + "/artemis/api/video/v2/cameras/previewURLs";
        assertEquals(
                HikvisionArtemisSigner.hmacSha256Base64("testSecretKey123", expectedCanonical),
                headers.get("x-ca-signature")
        );
    }

    @Test
    void normalizesAndValidatesBaseUrlAgainstSsrf() {
        assertEquals("https://hik.dipark.tech", HikvisionArtemisClient.normalizeBaseUrl("https://hik.dipark.tech/artemis/"));
        assertEquals("https://hik.dipark.tech:443", HikvisionArtemisClient.normalizeBaseUrl("https://hik.dipark.tech:443/artemis"));
        assertThrows(BizException.class, () -> HikvisionArtemisClient.normalizeBaseUrl("file:///etc/passwd"));
        assertThrows(BizException.class, () -> HikvisionArtemisClient.normalizeBaseUrl("https://user:pass@hik.dipark.tech"));
    }

    @Test
    void rejectsPlaceholderCredentials() {
        assertFalse(HikvisionArtemisClient.isUsableCredential("https://hik.example.com", "demo_ak", "****"));
        assertFalse(HikvisionArtemisClient.isUsableCredential("https://hik.dipark.tech", "20123456", "********"));
        assertTrue(HikvisionArtemisClient.isUsableCredential("https://hik.dipark.tech", "20123456", "realSecret"));
    }

    @Test
    void rewritesInternalStreamHostWhenConfigured() {
        HikvisionProperties props = new HikvisionProperties();
        props.setPublicStreamHost("hik.dipark.tech");
        props.setPublicStreamPort(6014);
        HikvisionArtemisClient client = new HikvisionArtemisClient(
                props,
                mock(VendorMapper.class),
                new FieldEncryptionService(""),
                new ObjectMapper()
        );

        String rewritten = client.rewriteStreamUrlIfNeeded("wss://192.168.20.2:6014/proxy/192.168.20.2:559/openUrl/abc123");
        assertEquals("wss://hik.dipark.tech:6014/proxy/192.168.20.2:559/openUrl/abc123", rewritten);
    }

    @Test
    void rejectsUnsupportedPtzCommand() {
        HikvisionProperties props = new HikvisionProperties();
        props.setApiUrl("https://hik.dipark.tech");
        props.setAppKey("20123456");
        props.setAppSecret("realSecret");
        HikvisionArtemisClient client = new HikvisionArtemisClient(
                props,
                mock(VendorMapper.class),
                new FieldEncryptionService(""),
                new ObjectMapper()
        );

        assertThrows(BizException.class, () -> client.ptzControl("cam01", "DROP_TABLE", 0, 50, null));
        assertThrows(BizException.class, () -> client.ptzControl("cam01", "LEFT", 9, 50, null));
    }

    @Test
    void identifiesHikvisionVendorsAndBuildsRegionTree() {
        Vendor v = new Vendor();
        v.setName("海康威视");
        v.setPlatform("iSecure Center");
        assertTrue(HikvisionArtemisClient.isHikvisionVendor(v));

        List<HikvisionArtemisClient.RegionItem> flat = List.of(
                new HikvisionArtemisClient.RegionItem("root000000", "DIPARK园区", "-1", "@root000000@", "@DIPARK园区@"),
                new HikvisionArtemisClient.RegionItem("r-a", "A栋仓库", "root000000", "@root000000@r-a@", "@DIPARK园区@A栋仓库@"),
                new HikvisionArtemisClient.RegionItem("r-a1", "1F东入口", "r-a", "@root000000@r-a@r-a1@", "@DIPARK园区@A栋仓库@1F东入口@")
        );
        List<Map<String, Object>> tree = HikvisionCameraController.buildRegionTree(flat);
        assertEquals(1, tree.size());
        assertEquals("DIPARK园区", tree.get(0).get("name"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> children = (List<Map<String, Object>>) tree.get(0).get("children");
        assertEquals(1, children.size());
        assertEquals("A栋仓库", children.get(0).get("name"));
    }
}
