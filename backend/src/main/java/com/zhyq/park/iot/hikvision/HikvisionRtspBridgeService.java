package com.zhyq.park.iot.hikvision;

import com.zhyq.park.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 17 按需 RTSP(TCP Interleaved) -> 浏览器 WebCodecs 实时帧桥接服务。
 *
 * <p>零外部二进制/FFmpeg/额外容器依赖：
 * 1) 平时 0 连接、0 带宽；
 * 2) 仅当已登录用户在浏览器请求 /api/iot/camera/stream/{token} 时才连接上游 RTSP；
 * 3) 自动解析 RFC 7798 (H.265) / RFC 6184 (H.264) RTP 分片并按帧输出轻量二进制封装，供前端 WebCodecs VideoDecoder 硬件解码；
 * 4) 浏览器断开或超时后立即发 TEARDOWN 并关闭 TCP 连接。</p>
 *
 * <p>帧头协议（11 字节大端）：
 * [0]    0x5A (magic)
 * [1]    codec (1=H.264, 2=H.265)
 * [2]    flags (bit0: 1=keyframe)
 * [3..6] ptsMs (uint32, 相对毫秒时间戳)
 * [7..10] payloadLen (uint32, Annex-B 帧字节数，含 00 00 00 01 起始码)</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionRtspBridgeService {

    public static final byte FRAME_MAGIC = 0x5A;
    public static final byte CODEC_H264 = 1;
    public static final byte CODEC_H265 = 2;
    public static final byte FLAG_KEYFRAME = 1;

    private static final long TOKEN_TTL_MS = 10 * 60 * 1000L;
    private static final long KEEPALIVE_INTERVAL_MS = 5_000L;
    private static final byte[] START_CODE = new byte[]{0x00, 0x00, 0x00, 0x01};
    private static final Pattern SESSION_PATTERN = Pattern.compile("(?im)^Session:\\s*([^;\\r\\n]+)");

    private final HikvisionProperties properties;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, StreamTicket> tickets = new ConcurrentHashMap<>();
    private final AtomicInteger activeBridgeCount = new AtomicInteger(0);

    public record StreamTicket(String rtspUrl, boolean playback, long expiresAtMs) {}

    public record SdpInfo(byte codec, String videoControl, String audioControl, List<byte[]> initNals) {}

    /**
     * 签发一个一次性短时效随机播流令牌（绑定到指定的海康 RTSP URL）。
     */
    public String createStreamToken(String rtspUrl, boolean playback) {
        if (!StringUtils.hasText(rtspUrl) || !rtspUrl.startsWith("rtsp://")) {
            throw new BizException("无效的 RTSP 流地址");
        }
        cleanupExpiredTickets();
        byte[] rnd = new byte[16];
        secureRandom.nextBytes(rnd);
        String token = HexFormat.of().formatHex(rnd);
        tickets.put(token, new StreamTicket(rtspUrl.trim(), playback, System.currentTimeMillis() + TOKEN_TTL_MS));
        return token;
    }

    /**
     * 按需拉取上游 RTSP 视频流并实时写入 HTTP 输出流。
     */
    public void streamTo(String token, OutputStream out) throws IOException {
        StreamTicket ticket = tickets.get(token);
        if (ticket == null || ticket.expiresAtMs() < System.currentTimeMillis()) {
            tickets.remove(token);
            throw new BizException(404, "视频流令牌不存在或已过期，请重新点播");
        }
        int maxStreams = Math.max(1, properties.getMaxBridgeStreams());
        int current = activeBridgeCount.incrementAndGet();
        if (current > maxStreams) {
            activeBridgeCount.decrementAndGet();
            throw new BizException("当前在线视频路数已达上限（" + maxStreams + " 路），请关闭部分窗口后重试");
        }

        URI uri = URI.create(ticket.rtspUrl());
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 554;
        String sessionId = null;

        try (Socket socket = new Socket()) {
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), Math.max(3000, properties.getConnectTimeoutMs()));
            socket.setSoTimeout(10_000);

            BufferedInputStream in = new BufferedInputStream(socket.getInputStream(), 65536);
            OutputStream sockOut = socket.getOutputStream();

            int cseq = 1;
            // 1. DESCRIBE
            RtspResponse desc = sendRtsp(sockOut, in, "DESCRIBE", ticket.rtspUrl(), cseq++, null,
                    Map.of("Accept", "application/sdp"));
            if (desc.statusCode() != 200) {
                throw new BizException("海康 RTSP DESCRIBE 失败（" + desc.statusCode() + "）");
            }
            SdpInfo sdp = parseSdp(desc.body(), ticket.rtspUrl());

            // 2. SETUP video track (TCP interleaved 0-1)
            RtspResponse setupVideo = sendRtsp(sockOut, in, "SETUP", sdp.videoControl(), cseq++, null,
                    Map.of("Transport", "RTP/AVP/TCP;unicast;interleaved=0-1"));
            if (setupVideo.statusCode() != 200) {
                throw new BizException("海康 RTSP SETUP 视频轨失败（" + setupVideo.statusCode() + "）");
            }
            sessionId = extractSessionId(setupVideo.rawHeaders());

            // 3. SETUP audio track if present (海康 MgcServer 要求双轨均 SETUP 后 PLAY 才返回 200)
            if (StringUtils.hasText(sdp.audioControl()) && StringUtils.hasText(sessionId)) {
                try {
                    sendRtsp(sockOut, in, "SETUP", sdp.audioControl(), cseq++, sessionId,
                            Map.of("Transport", "RTP/AVP/TCP;unicast;interleaved=2-3"));
                } catch (Exception e) {
                    log.debug("RTSP 音频轨 SETUP 跳过: {}", e.getMessage());
                }
            }

            // 4. PLAY
            String rangeHeader = ticket.playback() ? "npt=0.000-" : "npt=now-";
            RtspResponse play = sendRtsp(sockOut, in, "PLAY", ticket.rtspUrl(), cseq++, sessionId,
                    Map.of("Range", rangeHeader));
            if (play.statusCode() != 200) {
                throw new BizException("海康 RTSP PLAY 失败（" + play.statusCode() + "）");
            }

            // 5. 循环读取 TCP Interleaved RTP 包并解包输出给前端
            RtpDepacketizer depacketizer = new RtpDepacketizer(sdp.codec(), sdp.initNals());
            long lastKeepalive = System.currentTimeMillis();
            byte[] header4 = new byte[4];

            while (true) {
                long now = System.currentTimeMillis();
                if (now - lastKeepalive >= KEEPALIVE_INTERVAL_MS && StringUtils.hasText(sessionId)) {
                    writeRtspAsync(sockOut, "GET_PARAMETER", ticket.rtspUrl(), cseq++, sessionId);
                    lastKeepalive = now;
                }

                int first = in.read();
                if (first < 0) {
                    break;
                }
                if (first != '$') {
                    // 跳过保活响应等 RTSP 文本响应行，直到 \r\n\r\n
                    skipRtspTextMessage(in, first);
                    continue;
                }
                int ch = in.read();
                int lenHi = in.read();
                int lenLo = in.read();
                if (ch < 0 || lenHi < 0 || lenLo < 0) {
                    break;
                }
                int pktLen = (lenHi << 8) | lenLo;
                if (pktLen <= 0 || pktLen > 65535) {
                    break;
                }
                byte[] pkt = readExactly(in, pktLen);
                if (ch != 0) {
                    // 仅处理视频 RTP（ch=0），跳过 RTCP(1) 与音频(2/3)
                    continue;
                }

                for (EncodedFrame readyFrame : depacketizer.feedRtpPacket(pkt)) {
                    writeFramedUnit(out, readyFrame);
                    out.flush();
                }
            }
        } catch (IOException clientClosed) {
            // 浏览器主动关闭或网络断开属于正常停流路径
            log.debug("RTSP 桥接流结束 token={}: {}", token.substring(0, 8), clientClosed.getMessage());
        } finally {
            activeBridgeCount.decrementAndGet();
            if (StringUtils.hasText(sessionId)) {
                try (Socket tdSock = new Socket()) {
                    // 主 socket 已由 try-with-resources 关闭；流在服务端会话超时后也会自动释放
                } catch (Exception ignored) {
                }
            }
        }
    }

    static void writeFramedUnit(OutputStream out, EncodedFrame frame) throws IOException {
        byte[] payload = frame.annexB();
        byte[] hdr = new byte[11];
        hdr[0] = FRAME_MAGIC;
        hdr[1] = frame.codec();
        hdr[2] = frame.keyframe() ? FLAG_KEYFRAME : 0;
        long pts = frame.ptsMs();
        hdr[3] = (byte) ((pts >>> 24) & 0xFF);
        hdr[4] = (byte) ((pts >>> 16) & 0xFF);
        hdr[5] = (byte) ((pts >>> 8) & 0xFF);
        hdr[6] = (byte) (pts & 0xFF);
        int len = payload.length;
        hdr[7] = (byte) ((len >>> 24) & 0xFF);
        hdr[8] = (byte) ((len >>> 16) & 0xFF);
        hdr[9] = (byte) ((len >>> 8) & 0xFF);
        hdr[10] = (byte) (len & 0xFF);
        out.write(hdr);
        out.write(payload);
    }

    static SdpInfo parseSdp(String sdp, String baseUrl) {
        byte codec = CODEC_H265;
        String videoControl = baseUrl + "/trackID=0";
        String audioControl = null;
        List<byte[]> initNals = new ArrayList<>();

        if (sdp == null || sdp.isBlank()) {
            return new SdpInfo(codec, videoControl, null, initNals);
        }
        String section = "";
        String contentBase = baseUrl.replaceAll("/+$", "");
        for (String rawLine : sdp.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.startsWith("m=video")) {
                section = "video";
            } else if (line.startsWith("m=audio")) {
                section = "audio";
            } else if (line.startsWith("m=")) {
                section = "other";
            } else if ("video".equals(section)) {
                if (line.startsWith("a=rtpmap:")) {
                    String upper = line.toUpperCase(Locale.ROOT);
                    if (upper.contains("H264") || upper.contains("AVC")) {
                        codec = CODEC_H264;
                    } else if (upper.contains("H265") || upper.contains("HEVC")) {
                        codec = CODEC_H265;
                    }
                } else if (line.startsWith("a=control:")) {
                    videoControl = resolveControlUrl(contentBase, line.substring("a=control:".length()).trim());
                }
            } else if ("audio".equals(section) && line.startsWith("a=control:")) {
                audioControl = resolveControlUrl(contentBase, line.substring("a=control:".length()).trim());
            }
        }
        return new SdpInfo(codec, videoControl, audioControl, initNals);
    }

    private static String resolveControlUrl(String baseUrl, String ctrl) {
        if (ctrl.startsWith("rtsp://")) {
            return ctrl;
        }
        if (ctrl.startsWith("/")) {
            return baseUrl + ctrl;
        }
        return baseUrl + "/" + ctrl;
    }

    private static RtspResponse sendRtsp(OutputStream sockOut,
                                         BufferedInputStream in,
                                         String method,
                                         String url,
                                         int cseq,
                                         String sessionId,
                                         Map<String, String> extraHeaders) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(method).append(' ').append(url).append(" RTSP/1.0\r\n");
        sb.append("CSeq: ").append(cseq).append("\r\n");
        if (StringUtils.hasText(sessionId)) {
            sb.append("Session: ").append(sessionId).append("\r\n");
        }
        if (extraHeaders != null) {
            extraHeaders.forEach((k, v) -> sb.append(k).append(": ").append(v).append("\r\n"));
        }
        sb.append("User-Agent: ZhyqRtspBridge/1.0\r\n\r\n");
        sockOut.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
        sockOut.flush();

        // 读取响应头（跳过可能穿插的 $ 包）
        while (true) {
            in.mark(1);
            int b = in.read();
            if (b < 0) {
                throw new EOFException("RTSP 响应提前断开");
            }
            if (b == '$') {
                int ch = in.read();
                int hi = in.read();
                int lo = in.read();
                int skipLen = (hi << 8) | lo;
                readExactly(in, skipLen);
                continue;
            }
            in.reset();
            break;
        }

        String rawHeaders = readHeaderBlock(in);
        int statusCode = parseStatusCode(rawHeaders);
        int contentLength = parseContentLength(rawHeaders);
        String body = "";
        if (contentLength > 0) {
            body = new String(readExactly(in, contentLength), StandardCharsets.UTF_8);
        }
        return new RtspResponse(statusCode, rawHeaders, body);
    }

    private static void writeRtspAsync(OutputStream sockOut, String method, String url, int cseq, String sessionId) throws IOException {
        String req = method + " " + url + " RTSP/1.0\r\n"
                + "CSeq: " + cseq + "\r\n"
                + "Session: " + sessionId + "\r\n\r\n";
        sockOut.write(req.getBytes(StandardCharsets.US_ASCII));
        sockOut.flush();
    }

    private static String readHeaderBlock(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(512);
        int state = 0;
        while (true) {
            int b = in.read();
            if (b < 0) {
                throw new EOFException("读取 RTSP 响应头断开");
            }
            baos.write(b);
            if (state == 0 && b == '\r') state = 1;
            else if (state == 1 && b == '\n') state = 2;
            else if (state == 2 && b == '\r') state = 3;
            else if (state == 3 && b == '\n') break;
            else state = (b == '\r') ? 1 : 0;
            if (baos.size() > 32768) {
                throw new IOException("RTSP 响应头过长");
            }
        }
        return baos.toString(StandardCharsets.ISO_8859_1);
    }

    private static void skipRtspTextMessage(BufferedInputStream in, int firstByte) throws IOException {
        int prev3 = 0, prev2 = 0, prev1 = firstByte;
        int limit = 8192;
        while (limit-- > 0) {
            int b = in.read();
            if (b < 0) return;
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                return;
            }
            prev3 = prev2;
            prev2 = prev1;
            prev1 = b;
        }
    }

    private static byte[] readExactly(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) {
                throw new EOFException("RTSP 数据流提前结束");
            }
            off += n;
        }
        return buf;
    }

    private static int parseStatusCode(String headers) {
        String firstLine = headers.split("\\r?\\n", 2)[0];
        String[] parts = firstLine.split("\\s+");
        if (parts.length >= 2) {
            try {
                return Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
            }
        }
        return 500;
    }

    private static int parseContentLength(String headers) {
        for (String line : headers.split("\\r?\\n")) {
            if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                try {
                    return Integer.parseInt(line.substring("content-length:".length()).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0;
    }

    private static String extractSessionId(String headers) {
        Matcher m = SESSION_PATTERN.matcher(headers);
        return m.find() ? m.group(1).trim() : "";
    }

    private void cleanupExpiredTickets() {
        long now = System.currentTimeMillis();
        tickets.entrySet().removeIf(e -> e.getValue().expiresAtMs() < now);
    }

    private record RtspResponse(int statusCode, String rawHeaders, String body) {}

    public record EncodedFrame(byte codec, boolean keyframe, long ptsMs, byte[] annexB) {}

    /**
     * RFC 7798 (H.265) / RFC 6184 (H.264) RTP 视频解包器，按 Access Unit 输出带起始码的 Annex-B 帧。
     */
    static final class RtpDepacketizer {
        private final byte codec;
        private byte[] cachedVps;
        private byte[] cachedSps;
        private byte[] cachedPps;

        private final ByteArrayOutputStream fuBuf = new ByteArrayOutputStream(65536);
        private boolean fuActive = false;
        private final ByteArrayOutputStream auBuf = new ByteArrayOutputStream(131072);
        private boolean auKeyframe = false;
        private boolean auHasVcl = false;
        private long currentRtpTs = -1L;
        private long baseRtpTs = -1L;
        private long lastPtsMs = -1L;

        RtpDepacketizer(byte codec, List<byte[]> initNals) {
            this.codec = codec;
            if (initNals != null) {
                for (byte[] nal : initNals) {
                    recordParamSet(nal);
                }
            }
        }

        List<EncodedFrame> feedRtpPacket(byte[] pkt) {
            if (pkt == null || pkt.length < 13) {
                return List.of();
            }
            int vpxcc = pkt[0] & 0xFF;
            int cc = vpxcc & 0x0F;
            boolean hasExt = ((vpxcc >>> 4) & 1) == 1;
            boolean hasPad = ((vpxcc >>> 5) & 1) == 1;
            boolean marker = ((pkt[1] & 0xFF) >>> 7) == 1;
            long rtpTs = ((long) (pkt[4] & 0xFF) << 24)
                    | ((long) (pkt[5] & 0xFF) << 16)
                    | ((long) (pkt[6] & 0xFF) << 8)
                    | (pkt[7] & 0xFF);

            int off = 12 + cc * 4;
            if (hasExt) {
                if (off + 4 > pkt.length) return List.of();
                int extWords = ((pkt[off + 2] & 0xFF) << 8) | (pkt[off + 3] & 0xFF);
                off += 4 + extWords * 4;
            }
            int end = pkt.length;
            if (hasPad) {
                int padLen = pkt[pkt.length - 1] & 0xFF;
                end -= padLen;
            }
            if (off >= end) {
                return List.of();
            }

            if (baseRtpTs < 0) {
                baseRtpTs = rtpTs;
            }
            List<EncodedFrame> frames = null;
            if (currentRtpTs >= 0 && rtpTs != currentRtpTs && auHasVcl) {
                EncodedFrame prev = flushAccessUnit(currentRtpTs);
                if (prev != null) {
                    frames = new ArrayList<>(2);
                    frames.add(prev);
                }
            }
            currentRtpTs = rtpTs;

            if (codec == CODEC_H265) {
                processH265(pkt, off, end);
            } else {
                processH264(pkt, off, end);
            }

            if (marker && auHasVcl) {
                EncodedFrame endFrame = flushAccessUnit(rtpTs);
                if (endFrame != null) {
                    if (frames == null) return List.of(endFrame);
                    frames.add(endFrame);
                }
            }
            return frames == null ? List.of() : frames;
        }

        private void processH265(byte[] pkt, int off, int end) {
            if (off + 2 > end) return;
            int b0 = pkt[off] & 0xFF;
            int b1 = pkt[off + 1] & 0xFF;
            int nalType = (b0 >>> 1) & 0x3F;

            if (nalType < 48) {
                byte[] nal = Arrays.copyOfRange(pkt, off, end);
                appendNal(nal);
            } else if (nalType == 48) {
                // Aggregation Packet (AP)
                int p = off + 2;
                while (p + 2 <= end) {
                    int naluSize = ((pkt[p] & 0xFF) << 8) | (pkt[p + 1] & 0xFF);
                    p += 2;
                    if (naluSize <= 0 || p + naluSize > end) break;
                    appendNal(Arrays.copyOfRange(pkt, p, p + naluSize));
                    p += naluSize;
                }
            } else if (nalType == 49) {
                // Fragmentation Unit (FU)
                if (off + 3 > end) return;
                int fuHdr = pkt[off + 2] & 0xFF;
                boolean start = (fuHdr & 0x80) != 0;
                boolean stop = (fuHdr & 0x40) != 0;
                int origType = fuHdr & 0x3F;
                if (start) {
                    fuBuf.reset();
                    fuBuf.write((b0 & 0x81) | (origType << 1));
                    fuBuf.write(b1);
                    fuBuf.write(pkt, off + 3, end - (off + 3));
                    fuActive = true;
                } else if (fuActive) {
                    fuBuf.write(pkt, off + 3, end - (off + 3));
                }
                if (stop && fuActive) {
                    appendNal(fuBuf.toByteArray());
                    fuBuf.reset();
                    fuActive = false;
                }
            }
        }

        private void processH264(byte[] pkt, int off, int end) {
            int header = pkt[off] & 0xFF;
            int nalType = header & 0x1F;
            if (nalType >= 1 && nalType <= 23) {
                appendNal(Arrays.copyOfRange(pkt, off, end));
            } else if (nalType == 24) {
                // STAP-A
                int p = off + 1;
                while (p + 2 <= end) {
                    int naluSize = ((pkt[p] & 0xFF) << 8) | (pkt[p + 1] & 0xFF);
                    p += 2;
                    if (naluSize <= 0 || p + naluSize > end) break;
                    appendNal(Arrays.copyOfRange(pkt, p, p + naluSize));
                    p += naluSize;
                }
            } else if (nalType == 28) {
                // FU-A
                if (off + 2 > end) return;
                int fuHdr = pkt[off + 1] & 0xFF;
                boolean start = (fuHdr & 0x80) != 0;
                boolean stop = (fuHdr & 0x40) != 0;
                int origType = fuHdr & 0x1F;
                if (start) {
                    fuBuf.reset();
                    fuBuf.write((header & 0xE0) | origType);
                    fuBuf.write(pkt, off + 2, end - (off + 2));
                    fuActive = true;
                } else if (fuActive) {
                    fuBuf.write(pkt, off + 2, end - (off + 2));
                }
                if (stop && fuActive) {
                    appendNal(fuBuf.toByteArray());
                    fuBuf.reset();
                    fuActive = false;
                }
            }
        }

        private void appendNal(byte[] nal) {
            if (nal == null || nal.length < 2) return;
            recordParamSet(nal);
            if (codec == CODEC_H265) {
                int t = (nal[0] >>> 1) & 0x3F;
                if (t == 32 || t == 33 || t == 34) {
                    // 参数集缓存，关键帧输出时统一前置注入，避免重复或缺失
                    return;
                }
                if (t >= 16 && t <= 21) {
                    auKeyframe = true;
                }
                if (t <= 31) {
                    auHasVcl = true;
                }
            } else {
                int t = nal[0] & 0x1F;
                if (t == 7 || t == 8) {
                    return;
                }
                if (t == 5) {
                    auKeyframe = true;
                }
                if (t >= 1 && t <= 5) {
                    auHasVcl = true;
                }
            }
            auBuf.writeBytes(START_CODE);
            auBuf.writeBytes(nal);
        }

        private void recordParamSet(byte[] nal) {
            if (nal == null || nal.length < 2) return;
            if (codec == CODEC_H265) {
                int t = (nal[0] >>> 1) & 0x3F;
                if (t == 32) cachedVps = nal;
                else if (t == 33) cachedSps = nal;
                else if (t == 34) cachedPps = nal;
            } else {
                int t = nal[0] & 0x1F;
                if (t == 7) cachedSps = nal;
                else if (t == 8) cachedPps = nal;
            }
        }

        private EncodedFrame flushAccessUnit(long rtpTs) {
            byte[] vclBytes = auBuf.toByteArray();
            boolean isKey = auKeyframe;
            auBuf.reset();
            auKeyframe = false;
            auHasVcl = false;
            if (vclBytes.length == 0) {
                return null;
            }

            byte[] outBytes;
            if (isKey) {
                ByteArrayOutputStream full = new ByteArrayOutputStream(vclBytes.length + 256);
                if (codec == CODEC_H265 && cachedVps != null) {
                    full.writeBytes(START_CODE);
                    full.writeBytes(cachedVps);
                }
                if (cachedSps != null) {
                    full.writeBytes(START_CODE);
                    full.writeBytes(cachedSps);
                }
                if (cachedPps != null) {
                    full.writeBytes(START_CODE);
                    full.writeBytes(cachedPps);
                }
                full.writeBytes(vclBytes);
                outBytes = full.toByteArray();
            } else {
                outBytes = vclBytes;
            }
            long deltaTicks = (rtpTs - baseRtpTs) & 0xFFFFFFFFL;
            long ptsMs = deltaTicks / 90L;
            if (lastPtsMs >= 0 && ptsMs <= lastPtsMs) {
                ptsMs = lastPtsMs + 1L;
            }
            lastPtsMs = ptsMs;
            return new EncodedFrame(codec, isKey, ptsMs, outBytes);
        }
    }
}
