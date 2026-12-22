package com.zhyq.park.iot.hikvision;

import com.zhyq.park.integration.DeviceConnector;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 海康 iSecure Center 设备连接器（自动注册到 ConnectorRegistry，platform = "hikvision"）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HikvisionDeviceConnector implements DeviceConnector {

    private final HikvisionArtemisClient artemisClient;

    @Override
    public String platform() {
        return "hikvision";
    }

    @Override
    public List<DeviceStatus> pullDeviceStatus() {
        if (!artemisClient.resolveConfig().configured()) {
            return List.of();
        }
        HikvisionArtemisClient.CameraPageResult page = artemisClient.searchCameras(null, null, 1, 500);
        return page.list().stream()
                .map(c -> new DeviceStatus(
                        c.cameraIndexCode(),
                        c.cameraName(),
                        "摄像头",
                        Integer.valueOf(1).equals(c.status()),
                        c.regionPathName()
                ))
                .toList();
    }

    @Override
    public boolean sendCommand(DeviceCommand command) {
        if (command == null || command.externalId() == null || command.action() == null) {
            return false;
        }
        try {
            artemisClient.ptzControl(command.externalId(), command.action(), 0, 50, null);
            return true;
        } catch (Exception e) {
            log.warn("海康设备指令下发失败 externalId={} action={}: {}", command.externalId(), command.action(), e.getMessage());
            return false;
        }
    }
}
