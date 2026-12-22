# 海康 iSecure Center 方案 A 接入文档（DIPARK.TECH / zhyq）

> 目标：浏览器直接从园区海康平台（`hik.dipark.tech`）按需拉流播放，**不常驻推流、不占用阿里云 ECS 视频带宽**，体验对齐本机「安防管理平台」。

---

## 一、本方案交付文件清单（基于 `xjxl0104/zhyq@6165b791`）

可直接按相同目录结构覆盖/合入 `xjxl0104/zhyq` 的 `feature/hikvision-plan-a` 分支（随后按项目纪律 `feature -> test -> main`）：

### 后端（零新增 Maven 依赖、零 Flyway 迁移、零修改 `SecurityConfig`）
- `backend/src/main/java/com/zhyq/park/iot/hikvision/HikvisionProperties.java` — 环境变量配置项（`zhyq.hikvision.*`）
- `backend/src/main/java/com/zhyq/park/iot/hikvision/HikvisionArtemisSigner.java` — 纯 Java 17 HMAC-SHA256 Artemis 签名器
- `backend/src/main/java/com/zhyq/park/iot/hikvision/HikvisionArtemisClient.java` — 区域树、摄像头搜索+在线状态、按需 `previewURLs` / `playbackURLs`、云台 `ptzControl`、可选公网流主机重写
- `backend/src/main/java/com/zhyq/park/iot/hikvision/HikvisionDeviceConnector.java` — 注册为 `ConnectorRegistry` 的 `hikvision` 真实实现
- `backend/src/main/java/com/zhyq/park/iot/controller/HikvisionCameraController.java` — 挂载在 `/iot/camera/**`（天然复用 `MENU:/iot/camera` 鉴权）
- `backend/src/main/java/com/zhyq/park/iot/controller/VendorController.java` — 密钥通过 `FieldEncryptionService` 自动 AES-GCM 加密与脱敏展示；海康厂商「连测」改为真实 OpenAPI 探活
- `backend/src/test/java/com/zhyq/park/iot/hikvision/HikvisionArtemisTest.java` — 签名、SSRF 校验、域名重写、PTZ 白名单与区域树单测

### 前端（Vue 3 + Element Plus）
- `frontend/src/api/iot.js` — 新增 `cameraApi`
- `frontend/src/views/iot/components/HikPlayerGrid.vue` — 1/4/9/16 分屏播放器组件（主引擎：海康官方 H5Player `WSS`；备用引擎：`HLS`）
- `frontend/src/views/iot/CameraCenter.vue` — `/iot/camera` 新页面（实时监控墙 + 左侧区域/摄像头树 + PTZ 云台 + NVR 录像回放 + 本地台账同步）
- `frontend/src/router/index.js` — 仅将 `iot/camera` 路由组件从 `DeviceCategory.vue` 切换为 `CameraCenter.vue`
- `frontend/nginx.conf` — 新增 `/h5player/` 静态目录与 `application/wasm` MIME 配置

---

## 二、园区侧需要完成的 3 项配置（一次性）

### 1. 在海康平台创建 OpenAPI 凭据
1. 登录 `https://192.168.20.2/portal/`（或 `https://hik.dipark.tech/portal/`）
2. 进入 **运行管理中心 → 开放能力（OpenAPI）→ 合作方管理 → 添加**
3. 勾选权限：**资源目录（区域/监控点）**、**视频业务（预览/回放/云台）**、**网管在线状态**
4. 复制生成的 `AppKey` 和 `AppSecret`

### 2. 园区出口路由器补一条端口映射 + 海康外网网域（已实测定位）
外网实测确认：`https://hik.dipark.tech` 的 `443` 端口和 DigiCert 证书已通，但视频取流端口与 BIC 网域仍需补齐以下两项（让海康现场工程师 5 分钟即可配好）：
- **海康平台 BIC 网域管理**：
  - 将域名 `hik.dipark.tech` 绑定到外网网域（目前仅登记了 IP `183.6.89.83` 为 `netZoneCode=2`，导致用域名取流报 `0x02402000`）；
  - 为外网网域补充 `mgc`（**`6014` 端口**，同时承接 `wss` 和 `hlss`）的多路由映射（目前缺该路由，导致外网请求 `wss`/`hlss` 报 `0x01b0110b`）。
- **园区出口路由器/防火墙（`183.6.89.83`）端口映射**：
  - 方案 A1（最省事）：放通 **TCP `6014` → `192.168.20.2:6014`**（外网实测目前仅 `443` 可达，`6014 / 83 / 559 / 554` 在外网均被拦截）；
  - 方案 A2（不新开公网端口，复用 `443` 正式证书）：在 `192.168.20.2:443` 的 Nginx 中将 `/proxy/` 和 `/openUrl/` 反代到本机 `6014`，同时 `ZHYQ_HIKVISION_PUBLIC_STREAM_HOST=hik.dipark.tech`、`ZHYQ_HIKVISION_PUBLIC_STREAM_PORT=443`。

### 3. 放入海康官方 H5Player 静态解码包
- 从海康开放平台（或本机海康平台安装包）获取官方 **H5Player 开发包**（包含 `h5player.min.js`、`Decoder.js`、`Decoder.wasm` 等文件）；
- 解压放入 `zhyq` 仓库的 `frontend/public/h5player/` 目录（确保 `frontend/public/h5player/h5player.min.js` 存在）。

---

## 三、拿到 AppKey / AppSecret 后 3 秒实测

直接在本机 PowerShell 执行：
```powershell
.\scripts\test-hikvision-artemis.ps1 -BaseUrl "https://hik.dipark.tech" -AppKey "你的AppKey" -AppSecret "你的AppSecret"
```
能看到根区域、前 5 路摄像头以及 `wss://hik.dipark.tech:559/...` 流地址即代表链路全通。

---

## 四、合入与上线步骤（按 `zhyq` 仓库纪律）

1. 在有 `git` / JDK 17 / `pnpm` 的开发机拉取 `xjxl0104/zhyq` 的 `test` 分支并切出 `feature/hikvision-plan-a`；
2. 将本目录的 `backend/` 和 `frontend/` 覆盖进仓库，并放入 `frontend/public/h5player/`；
3. 本地自查：
   ```bash
   cd backend && mvn -B test-compile && mvn -B test -Dtest=HikvisionArtemisTest
   cd ../frontend && pnpm build
   ```
4. 推 `test` → 合并 `main`（阿里云 `/opt/zhyq/deploy.sh` 约 10 分钟自动构建上线）；
5. 配置凭据（二选一，推荐在界面配或写进 `/opt/zhyq/.env`）：
   - **界面配置**：登录 `https://dipark.tech` → 「智慧物联 → 厂商配置」→ 编辑海康威视记录，填入 `https://hik.dipark.tech`、`AppKey`、`AppSecret` 并点击「连测」；
   - **环境变量配置**（`/opt/zhyq/.env` + `docker compose -f docker-compose.full.yml up -d backend`）：
     ```env
     ZHYQ_HIKVISION_API_URL=https://hik.dipark.tech
     ZHYQ_HIKVISION_APP_KEY=你的AppKey
     ZHYQ_HIKVISION_APP_SECRET=你的AppSecret
     ZHYQ_HIKVISION_DEFAULT_PROTOCOL=wss
     # 若海康返回内网 IP，可取消下面注释自动替换为公网域名：
     # ZHYQ_HIKVISION_PUBLIC_STREAM_HOST=hik.dipark.tech
     # ZHYQ_HIKVISION_PUBLIC_STREAM_PORT=559
     ```
