package com.zhyq.park.iot.hikvision;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 海康 iSecure Center (Artemis OpenAPI) 连接配置。
 *
 * <p>支持在「智能安防 -> 接入配置」界面保存到 iot_vendor（AES-GCM 加密），也可通过环境变量配置。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "zhyq.hikvision")
public class HikvisionProperties {

    /** 平台地址，例如 https://hik.dipark.tech */
    private String apiUrl = "";

    /** OpenAPI AppKey */
    private String appKey = "";

    /** OpenAPI AppSecret */
    private String appSecret = "";

    /**
     * 默认取流模式：
     * - bridge：内置纯 Java 按需 RTSP->WebCodecs 实时流（复用公网已通的 443 + 554，免插件、免额外部署容器、零路由器改动）
     * - wss：方案 A 浏览器直连海康 H5Player（需路由器映射 6014 + 放入 h5player 静态包）
     * - hlss / hls：浏览器直连海康 HLS
     * - relay：通过独立 go2rtc 容器按需转发
     */
    private String defaultProtocol = "bridge";

    /** 默认传输方式：0=UDP，1=TCP（公网建议 1） */
    private int defaultTransmode = 1;

    /** 可选：替换海康返回流地址的主机名（如 hik.dipark.tech） */
    private String publicStreamHost = "";

    /** 可选：配合 publicStreamHost 替换流端口（<=0 保持原端口） */
    private int publicStreamPort = 0;

    /** 前端静态目录中海康 H5Player 资源路径 */
    private String h5PlayerBasePath = "/h5player";

    /** HTTP 连接超时（毫秒） */
    private int connectTimeoutMs = 5000;

    /** HTTP 读取超时（毫秒） */
    private int readTimeoutMs = 12000;

    /** 是否忽略自签名证书（正式域名 hik.dipark.tech 保持 false；遇到 0x02402000 会自动走严格证书+解析IP Host重试） */
    private boolean insecureSsl = false;

    /** 可选：独立 go2rtc 按需转发服务内部地址（如 http://zhyq-go2rtc:1984） */
    private String relayApiUrl = "";

    /** Nginx 暴露给前端的 go2rtc 只读播流前缀 */
    private String relayPublicPath = "/hik-stream";

    /** go2rtc 模式下是否转码为 H.264 */
    private boolean relayTranscodeH264 = true;

    /** 内置纯 Java RTSP 桥接最大并发路数（防止滥用占满出口带宽） */
    private int maxBridgeStreams = 16;
}
