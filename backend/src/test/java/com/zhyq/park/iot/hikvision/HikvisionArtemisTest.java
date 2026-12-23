package com.zhyq.park.iot.hikvision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.auth.BusinessRouteAccess;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.iot.controller.HikvisionCameraController;
import com.zhyq.park.iot.entity.Vendor;
import com.zhyq.park.iot.mapper.VendorMapper;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    void rewritesInternalStreamHostWhenConfiguredOrDomainMatched() {
        HikvisionProperties props = new HikvisionProperties();
        props.setPublicStreamHost("hik.dipark.tech");
        props.setPublicStreamPort(6014);
        HikvisionArtemisClient client = new HikvisionArtemisClient(
                props,
                mock(VendorMapper.class),
                new FieldEncryptionService(""),
                new ObjectMapper()
        );

        assertEquals(
                "wss://hik.dipark.tech:6014/proxy/192.168.20.2:559/openUrl/abc123",
                client.rewriteStreamUrlIfNeeded("wss://192.168.20.2:6014/proxy/192.168.20.2:559/openUrl/abc123")
        );

        // Auto-rewrites IP returned by BIC fallback back to configured domain for WSS/HLSS TLS validation
        props.setPublicStreamHost("");
        props.setPublicStreamPort(0);
        assertEquals(
                "wss://hik.dipark.tech:6014/proxy/192.168.20.2:559/openUrl/abc123",
                client.rewriteStreamUrlIfNeeded("wss://183.6.89.83:6014/proxy/192.168.20.2:559/openUrl/abc123", "https://hik.dipark.tech", "wss")
        );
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

    @Test
    void parsesHikvisionH265SdpAndDepacketizesRfc7798Keyframe() throws Exception {
        String sdp = """
                v=0
                m=video 0 RTP/AVP 96
                a=rtpmap:96 H265/90000
                a=control:rtsp://183.6.89.83:554/openUrl/test/trackID=0
                m=audio 0 RTP/AVP 8
                a=control:rtsp://183.6.89.83:554/openUrl/test/trackID=1
                """;
        HikvisionRtspBridgeService.SdpInfo info = HikvisionRtspBridgeService.parseSdp(sdp, "rtsp://183.6.89.83:554/openUrl/test");
        assertEquals(HikvisionRtspBridgeService.CODEC_H265, info.codec());
        assertEquals("rtsp://183.6.89.83:554/openUrl/test/trackID=0", info.videoControl());
        assertEquals("rtsp://183.6.89.83:554/openUrl/test/trackID=1", info.audioControl());

        HikvisionRtspBridgeService.RtpDepacketizer dep = new HikvisionRtspBridgeService.RtpDepacketizer(
                HikvisionRtspBridgeService.CODEC_H265, List.of()
        );
        // Feed VPS (NAL 32), SPS (NAL 33), PPS (NAL 34), then 2-part FU (NAL 49 -> IDR type 19) with M=1 on second part
        assertTrue(dep.feedRtpPacket(buildRtp(false, 9000, new byte[]{0x40, 0x01, 0x0C, 0x01})).isEmpty());
        assertTrue(dep.feedRtpPacket(buildRtp(false, 9000, new byte[]{0x42, 0x01, 0x01, 0x01})).isEmpty());
        assertTrue(dep.feedRtpPacket(buildRtp(false, 9000, new byte[]{0x44, 0x01, (byte) 0xC0, (byte) 0xF2})).isEmpty());
        assertTrue(dep.feedRtpPacket(buildRtp(false, 9000, new byte[]{0x62, 0x01, (byte) 0x93, 0x11, 0x22})).isEmpty());
        List<HikvisionRtspBridgeService.EncodedFrame> emitted = dep.feedRtpPacket(buildRtp(true, 9000, new byte[]{0x62, 0x01, 0x53, 0x33, 0x44}));
        assertEquals(1, emitted.size());
        HikvisionRtspBridgeService.EncodedFrame frame = emitted.get(0);

        assertNotNull(frame);
        assertEquals(HikvisionRtspBridgeService.CODEC_H265, frame.codec());
        assertTrue(frame.keyframe());
        assertEquals(0L, frame.ptsMs());
        // Should contain 4 start codes (VPS + SPS + PPS + reassembled IDR 0x26 0x01 0x11 0x22 0x33 0x44)
        assertTrue(frame.annexB().length > 20);

        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        HikvisionRtspBridgeService.writeFramedUnit(framed, frame);
        byte[] wire = framed.toByteArray();
        assertEquals(HikvisionRtspBridgeService.FRAME_MAGIC, wire[0]);
        assertEquals(HikvisionRtspBridgeService.CODEC_H265, wire[1]);
        assertEquals(HikvisionRtspBridgeService.FLAG_KEYFRAME, wire[2]);
        assertEquals(11 + frame.annexB().length, wire.length);
    }

    @Test
    void parsesHikvisionH264SdpAndDepacketizesRfc6184Keyframe() {
        String sdp = """
                v=0
                m=video 0 RTP/AVP 96
                a=rtpmap:96 H264/90000
                a=control:rtsp://183.6.89.83:554/openUrl/test/trackID=0
                """;
        HikvisionRtspBridgeService.SdpInfo info = HikvisionRtspBridgeService.parseSdp(sdp, "rtsp://183.6.89.83:554/openUrl/test");
        assertEquals(HikvisionRtspBridgeService.CODEC_H264, info.codec());

        HikvisionRtspBridgeService.RtpDepacketizer dep = new HikvisionRtspBridgeService.RtpDepacketizer(
                HikvisionRtspBridgeService.CODEC_H264, List.of()
        );
        // Feed SPS (NAL 7), PPS (NAL 8), then 2-part FU-A (NAL 28 -> IDR type 5) with M=1
        assertTrue(dep.feedRtpPacket(buildRtp(false, 9000, new byte[]{0x67, 0x64, 0x0C, 0x1F})).isEmpty());
        assertTrue(dep.feedRtpPacket(buildRtp(false, 9000, new byte[]{0x68, (byte) 0xEE, 0x3C, (byte) 0x80})).isEmpty());
        assertTrue(dep.feedRtpPacket(buildRtp(false, 9000, new byte[]{0x7C, (byte) 0x85, 0x11, 0x22})).isEmpty());
        List<HikvisionRtspBridgeService.EncodedFrame> emitted = dep.feedRtpPacket(buildRtp(true, 9000, new byte[]{0x7C, 0x45, 0x33, 0x44}));

        assertEquals(1, emitted.size());
        HikvisionRtspBridgeService.EncodedFrame frame = emitted.get(0);
        assertEquals(HikvisionRtspBridgeService.CODEC_H264, frame.codec());
        assertTrue(frame.keyframe());
        assertTrue(frame.annexB().length > 16);
    }

    @Test
    void decodesHttpChunkedBodyAndGo2rtcSpec() {
        assertEquals("{\"code\":\"0\"}", HikvisionArtemisClient.decodeChunkedBody("c\r\n{\"code\":\"0\"}\r\n0\r\n\r\n"));

        // Multi-chunk UTF-8 Chinese payload (chunk size is in bytes, NOT UTF-16 chars!)
        String part1 = "{\"code\":\"0\",\"data\":{\"list\":[{\"name\":\"物业办公室_门_1\",\"region\":\"Dl PARK数智云仓/梯控\"},";
        String part2 = "{\"name\":\"电梯12\",\"floors\":[\"1F\",\"8F\"]}]}}";
        byte[] b1 = part1.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] b2 = part2.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        try {
            wire.write((Integer.toHexString(b1.length) + "\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            wire.write(b1);
            wire.write("\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            wire.write((Integer.toHexString(b2.length) + "\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            wire.write(b2);
            wire.write("\r\n0\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (Exception e) {
            fail(e);
        }
        String decoded = new String(HikvisionArtemisClient.decodeChunkedBytes(wire.toByteArray()), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(part1 + part2, decoded);

        HikvisionProperties props = new HikvisionProperties();
        props.setRelayApiUrl("http://zhyq-go2rtc:1984");
        props.setRelayTranscodeH264(true);
        HikvisionStreamRelayService relay = new HikvisionStreamRelayService(props);
        assertTrue(relay.isEnabled());
        assertEquals(
                "ffmpeg:rtsp://183.6.89.83:554/openUrl/abc#video=h264#hardware=auto",
                relay.buildGo2rtcSourceSpec("rtsp://183.6.89.83:554/openUrl/abc")
        );
    }

    @Test
    void validatesAccessVisitorParkingHelpersAndRouteBoundaries() {
        // Access control label & time normalization
        assertEquals("人脸认证通过", HikvisionAccessService.translateEventLabel("acs.acs.eventType.successFace", 196893));
        assertEquals("远程开门", HikvisionAccessService.controlTypeLabel(2));
        assertEquals("关门", HikvisionAccessService.doorStateLabel(2));
        assertEquals("2026-12-22T09:00:00+08:00", HikvisionAccessService.normalizeHikTime("2026-12-22 09:00:00"));

        // Invalid controlType rejected before hitting Hikvision
        HikvisionArtemisClient mockClient = mock(HikvisionArtemisClient.class);
        HikvisionAccessService accessService = new HikvisionAccessService(mockClient);
        assertThrows(BizException.class, () -> accessService.controlDoor("door-1", 9));
        assertThrows(BizException.class, () -> accessService.controlDoor("", 2));

        // Invalid parking roadway command rejected
        HikvisionParkingService parkingService = new HikvisionParkingService(mockClient);
        assertThrows(BizException.class, () -> parkingService.controlRoadway("road-1", 99));
        assertThrows(BizException.class, () -> parkingService.addVehicle("", null, 0, 0, 1, null));

        // Visitor status labels
        assertEquals("正常/待到访", HikvisionVisitorService.visitorStatusLabel(1));
        assertEquals("已签离", HikvisionVisitorService.visitorStatusLabel(6));

        // RBAC route access: security staff with /iot/camera menu can access /iot/access endpoints
        assertTrue(BusinessRouteAccess.allowed("/iot/access/doors", "GET", Set.of("MENU:/iot/camera")));
        assertTrue(BusinessRouteAccess.allowed("/iot/parking/overview", "GET", Set.of("MENU:/iot/parking")));
        assertTrue(BusinessRouteAccess.allowed("/service/visitor/hik/appointments", "GET", Set.of("MENU:/service/visitor")));
        assertFalse(BusinessRouteAccess.allowed("/iot/access/doors", "GET", Set.of("MENU:/finance/bill")));
    }

    private static byte[] buildRtp(boolean marker, long ts, byte[] payload) {
        byte[] pkt = new byte[12 + payload.length];
        pkt[0] = (byte) 0x80;
        pkt[1] = (byte) ((marker ? 0x80 : 0x00) | 96);
        pkt[4] = (byte) ((ts >>> 24) & 0xFF);
        pkt[5] = (byte) ((ts >>> 16) & 0xFF);
        pkt[6] = (byte) ((ts >>> 8) & 0xFF);
        pkt[7] = (byte) (ts & 0xFF);
        System.arraycopy(payload, 0, pkt, 12, payload.length);
        return pkt;
    }
}
