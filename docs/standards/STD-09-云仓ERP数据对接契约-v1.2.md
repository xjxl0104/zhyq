# STD-09 · 云仓 WMS/ERP 开放数据对接契约（V1.2 标准规范）

- **标准编号**：`ZHYQ-STD-09`
- **版本状态**：`V1.2`（向下 100% 兼容 `v1.1`）
- **约束对象**：全体加盟云仓技术/WMS 团队、平台开放接口网关（`/api/open/v1/erp/**`）
- **升级目标**：在 `v1.1` 仅回传“出库单号 + 件数 + 包裹数”的基础上，补齐**包裹实重、外箱长宽高（算泡重）、标准箱号（`1#~12#`）、单票独立防护个数、收货省份（核黑吉辽蒙青甘宁 8% 流向考核与新藏专列）及每日在库卡板数快照**，使月底结算引擎无需人工导 Excel 即可 100% 自动按签约价卡快照核销。

---

## 一、鉴权与幂等基座（继承 v1.1 不变）

| 项目 | 标准规范 |
| :--- | :--- |
| 请求头 | `X-App-Id`、`X-Timestamp`（秒级时间戳，允许 `±300s`）、`X-Nonce`、`X-Signature` |
| 签名算法 | `hex(HMAC-SHA256(secret, X-Timestamp + "\n" + X-Nonce + "\n" + rawBody))` |
| 幂等保障 | 相同 `(warehouse_id, app_id, event_id)` 重复推送且报文一致时直接返回 `200 OK`；篡改报文返回 `400 EVENT_CONFLICT` |
| 停单锁联动 | 当货主预付水池余额 `< 0` 触发 `STD-10` 停单锁时，响应体附带 `"dispatch_locked": true` 警示云仓 WMS 立即暂停打单 |

---

## 二、`order.shipped` 出库事件 V1.2 扩展字段字典表

| 字段路径 | 类型 | 必填性 | 标准定义与核销用途 | 示例值 |
| :--- | :---: | :---: | :--- | :--- |
| `event` | String | 必填 | 固定 `"order.shipped"` | `"order.shipped"` |
| `order_no` | String | 必填 | 唯一出库单号（`≤64` 字符） | `"OUT202611270001"` |
| `occurred_at` | String | 必填 | 实际出库揽收时间（ISO-8601，自动转上海时区） | `"2026-11-27T15:20:00+08:00"` |
| `warehouse_code` | String | 必填 | 加盟云仓编码（须与 `X-App-Id` 绑定云仓一致） | `"WH-GZ-01"` |
| `customer_code` | String | 必填 | 客户在该云仓 WMS 中的货主编码 | `"CUST-HANSHU"` |
| `qty` | Int | 必填 | 包裹内商品实件总数（基础 `BU` 数，`>0`） | `3` |
| `packages` | Int | 必填 | 实际快递包裹面单票数（`>0`） | `1` |
| `logistics.tracking_no` | String | 必填 | 主快递运单号 | `"YT75291029381"` |
| `logistics.carrier` | String | V1.2 推荐 | 实际承运快递品牌（匹配价卡承运商行） | `"圆通"` |
| `logistics.dest_province` | String | V1.2 推荐 | 收货标准省份名称（自动识别**黑吉辽蒙青甘宁 8% 流向补收**与**新藏专列**） | `"黑龙江省"` |
| `logistics.actual_weight_kg` | Number | V1.2 推荐 | 电子秤实际称重毛重（kg，最多3位小数） | `0.680` |
| `logistics.length_cm` / `width_cm` / `height_cm` | Number | V1.2 选填 | 外箱实测长宽高（cm），系统自动按承运商计泡分母（`8000/6000/5000`）算泡重并与实重取大 | `27.0, 13.0, 16.0` |
| `logistics.box_code` | String | V1.2 选填 | 使用的仓供标准纸箱编码（匹配价卡 `1#~12#`，客供填 `"CUST"`） | `"7#加大"` |
| `logistics.protective_bu` | Int | V1.2 选填 | 单品独立套袋/气泡袋/泵头套防护个数（自动 `+1 BU/个` 计入打包件数） | `1` |

---

## 三、每日在库卡板与增值作业日快照接口（`POST /open/v1/erp/pallet-daily`）

为支撑 `STD-00 / STD-01` **“按日均坪效自动判定免仓租（`<5000单 1:15` / `≥5000单 1:12`）”**，云仓 WMS 每日 `23:50`（或次日凌晨）推送在服货主当日卡板占用快照：

| 字段名 | 类型 | 必填 | 口径说明 |
| :--- | :---: | :---: | :--- |
| `warehouse_code` | String | 是 | 加盟云仓编码 |
| `customer_code` | String | 是 | 货主编码 |
| `biz_date` | String | 是 | 业务日期 `YYYY-MM-DD`（同仓同货主同日幂等覆盖更新） |
| `pallet_count` | Number | 是 | 当日峰值在库标准卡板数（`1.2×1.0×1.5m`，最多2位小数） |
| `return_order_count` | Int | 否 | 当日完成拆包上架的 B2C 客退单数（按价卡 `RT-01` 核算） |
| `vas_amount` | Number | 否 | 当日经货主确认的增值加工不含税合计金额（元） |
| `vas_detail` | Object | 否 | 增值科目明细键值（如 `{"制标贴小标": 200, "成品组套": 50}`） |
