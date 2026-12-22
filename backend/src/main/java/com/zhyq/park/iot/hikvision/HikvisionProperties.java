package com.zhyq.park.iot.hikvision;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 海康 iSecure Center (Artemis OpenAPI) 连接配置。
 *
 * <p>既可通过环境变量配置（推荐用于生产部署），也可在「智慧物联-厂商配置」(iot_vendor) 中配置并加密保存；
 * 运行时优先读取启用状态的 iot_vendor 海康记录，未配置时回落到本配置类。</p>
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

    /** 默认浏览器取流协议：方案 A 生产 HTTPS 推荐 wss，备用 hls */
    private String defaultProtocol = "wss";

    /** 默认传输方式：0=UDP，1=TCP（公网建议 1） */
    private int defaultTransmode = 1;

    /**
     * 可选：若海康返回的视频流 URL 中仍是内网 IP（如 192.168.20.2），
     * 可指定公网域名（如 hik.dipark.tech）做主机名替换；留空则保持平台原样返回。
     */
    private String publicStreamHost = "";

    /** 可选：配合 publicStreamHost 替换流端口（<=0 表示保持原端口） */
    private int publicStreamPort = 0;

    /** 前端静态目录中海康 H5Player 资源路径 */
    private String h5PlayerBasePath = "/h5player";

    /** HTTP 连接超时（毫秒） */
    private int connectTimeoutMs = 5000;

    /** HTTP 读取超时（毫秒） */
    private int readTimeoutMs = 12000;

    /**
     * 是否忽略自签名证书（仅内网直连 IP 调试用；走正式域名证书 hik.dipark.tech 时必须为 false）。
     */
    private boolean insecureSsl = false;
}
