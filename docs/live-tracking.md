# 实时地图、自动接单和 GPS 接入

本功能提供真实地图、顾客下单、自动派车、订单车辆追踪、轨迹连线、GPS 硬件接口与司机手机定位。

## 启用

现有数据库在项目根目录执行以下增量迁移，无需重建数据库：

```powershell
sqlcmd -S localhost -E -C -b -f 65001 -i scripts/sqlserver/02-add-order-rating.sql
sqlcmd -S localhost -E -C -b -f 65001 -i scripts/sqlserver/03-live-dispatch.sql
sqlcmd -S localhost -E -C -b -f 65001 -i scripts/sqlserver/04-dispatch-and-tracking.sql
sqlcmd -S localhost -E -C -b -f 65001 -i scripts/sqlserver/05-driver-shifts.sql
sqlcmd -S localhost -E -C -b -f 65001 -i scripts/sqlserver/06-transfer-fare.sql
```

新数据库的 `scripts/init-db.ps1` 会依次执行所有迁移。重启后端，前端执行 `npm.cmd ci`、`npm.cmd run dev`。

- 管理员、调度员、司机：侧栏 **实时定位地图**。管理员查看全平台，调度员查看本车行，司机查看自己执行中的任务车辆。
- 顾客：登录页点击 **顾客注册 / 我要叫车**，注册后进入 **一键叫车**。管理员也可使用一键叫车进行验证，不依赖模拟下单开关。
- 下单：填写地址，在地图上选上车点，或者点 **用我的位置作上车点**。第一次选择上车点后会自动切换到目的地选点，也可以手工填写经纬度。点击 **提交并自动叫车** 后直接打开订单详情。
- 跟车：订单详情显示匹配与履约进度、车牌、司机和地图。地图上可查看上车点、目的地、车辆位置与已上报的轨迹。定位中断时保留最后已知位置，任务结束后显示本单历史轨迹。
- 司机：打开 **司机任务 → 查看详情 → 开启手机位置共享**，授权浏览器定位。停止共享、关闭详情或退出页面会停止定位。

## 自动派车规则

司机的 `staff.shift_start` 是北京时间每日上班的整点，值班 8 小时，包含开始时间，不含结束时间。空值表示不限班次。`accept_orders_from` 可指定可接订单的最早创建时间（UTC），空值表示不限。休班司机可以登录和完成已分配任务，自动和手动派车均跳过休班司机。小程序“司机任务”和 PC 人员列表显示个人接单状态，实际派车还需车行、车辆和随车人员符合条件。

`POST /api/customer/orders` 创建 `AUTO` 订单，从 `WAITING_DISPATCH` 自动进入 `DISPATCHED`。下单前确认预估价，送达后由管理员或所属车行调度员核实里程并结算。旧订单沿用原流程。详见[转运计费与履约](fare.md)。

系统检查车行审核、资质到期日、车辆空闲状态、服务等级、司机账号、证书和占用情况。监护型必须配有效证书且空闲的护士，基础型自动派车仅指派司机。优先选择最近 120 秒内有定位、定位精度不超过 200 米的车辆，按上车点到车辆的球面直线距离排序。没有新鲜定位的车辆排在后面，按车辆编号匹配，避免有空闲资源却无法派车。距离排序不代表道路路线或预计到达时间。

资源不足时保留订单为 `WAITING_DISPATCH`，后台每 5 秒按下单顺序重试。事务、行锁和条件更新保护车辆与人员不被重复占用。司机仍按实际发生的出发、到达、上车、送达记录履约。送达或管理员取消会释放资源。顾客可取消待匹配订单；已经派车需要联系管理员处理。

## 接口

除注册、登录和 GPS 上报外，请求头使用 `Authorization: Bearer <登录返回的 token>`。

| 接口 | 用途 / 权限 |
| --- | --- |
| `POST /api/auth/register` | 顾客注册；只能创建 CUSTOMER 角色 |
| `POST /api/auth/login` | 登录，返回 JWT |
| `POST /api/customer/orders` | 顾客或管理员直接下单并自动派车 |
| `GET /api/customer/orders` | 本人订单列表（分页参数同现有订单接口） |
| `GET /api/customer/orders/{id}` | 本人订单详情 |
| `POST /api/customer/orders/{id}/cancel` | 取消本人未派车订单，body 为 `{"reason":"原因"}` |
| `GET /api/tracking/vehicles` | 管理员/调度员/司机可见车辆及最新位置 |
| `GET /api/tracking/orders/{id}` | 订单起终点和任务车辆位置。默认附带抽样轨迹，轮询时可用 `includeTrail=false` 跳过 |
| `GET /api/tracking/orders/{id}/trail` | 从完整历史中抽样返回最多 500 个位置点，含起末点，按时间倒序 |
| `POST /api/tracking/vehicles/changes` | 请求体 `{ "known": { "车辆ID": "revision" } }`，响应含 `changed` 车辆和 `removed` ID |
| `GET /api/tracking/vehicles/{vehicleId}/devices` | 管理员或所属车行调度员查看设备（不含密钥） |
| `POST /api/tracking/vehicles/{vehicleId}/devices` | 创建设备，body 为 `{"name":"车载定位器"}`，返回一次性展示的 token |
| `DELETE /api/tracking/vehicles/{vehicleId}/devices/{deviceId}` | 停用设备密钥，立即生效 |
| `POST /api/gps/report` | GPS 硬件上报，使用 `X-Device-Token` 认证 |
| `POST /api/driver/tasks/{orderId}/location` | 已分配司机使用 JWT 为执行中的任务上报手机位置 |

注册 body：`{"username":"customer01","password":"your-password-123","name":"张先生","phone":"13800000000"}`。

直接下单 body：

```json
{
  "userName": "张先生",
  "userPhone": "13800000000",
  "originAddress": "上车医院东门",
  "destAddress": "目的医院住院部",
  "serviceLevel": "BASIC",
  "patientNote": "有家属陪同",
  "originLat": 31.2304,
  "originLng": 121.4737,
  "destLat": 31.2504,
  "destLng": 121.5037
}
```

移动端可在下单时发送 `Idempotency-Key: <UUID>`。每次新下单生成一个 UUID。遇到超时或响应丢失时，用相同请求体和 UUID 重试。同一账号的相同 UUID 返回原订单的当前状态。网页在本次页面会话内保留待重试的提交，进入订单列表也可核对结果。

## GPS 硬件上报

在地图页面为车辆创建设备密钥，复制并写入硬件或硬件网关。服务器只保存密钥 SHA-256 摘要，密钥绑定车辆，设备不能通过请求体指定其它车辆。设备密钥只能上报，不能读取位置或订单。

发送 HTTP POST（部署时使用 HTTPS）：

```http
POST /api/gps/report
Content-Type: application/json
X-Device-Token: <该设备的密钥>

{
  "latitude": 31.2304,
  "longitude": 121.4737,
  "accuracy": 8.0,
  "speed": 10.5,
  "heading": 90.0,
  "recordedAt": "2026-11-27T07:00:00Z"
}
```

成功返回 `204 No Content`。经纬度和 `recordedAt` 必填，其他字段可省略或为 null。纬度 ±90、经度 ±180，速度单位米/秒（0–150），方向为正北起顺时针角度 `[0,360)`，精度单位米（0–10000）。时间须为 ISO 8601 且含时区，建议 UTC，必须在服务器最近 5 分钟内，允许最多 30 秒时钟超前。示例中的时间需要替换成设备实际定位时间。

建议车辆移动时每 5–10 秒上报一次。硬件需自行保持网络连接并处理超时重试。乱序上报不会覆盖较新的位置；超过 2 分钟的最新位置显示离线；上报时间早于本任务派车时间的点不加入本订单轨迹（允许 1 秒时钟误差）。顾客只能查看本人的订单，任务结束后不再显示车辆后续实时位置。

`scripts/gps-report-example.py` 提供无需第三方库的 Python 单次上报示例，密钥通过环境变量 `GPS_DEVICE_TOKEN` 传入：

```powershell
$env:GPS_DEVICE_TOKEN = '<复制的设备密钥>'
python scripts/gps-report-example.py --server https://your-domain.example --latitude 31.2304 --longitude 121.4737
```

支持 HTTP/HTTPS JSON 的 GPS、北斗、4G 车载终端可直接使用此接口；仅支持串口 NMEA、TCP 私有报文、JT/T 808 或 MQTT 的硬件需要网关把厂家协议转换为上述 JSON。厂家设备型号、协议和连接参数确定后再编写对应适配器。

## 用手机作为车辆定位设备

无需等到有订单。管理员或调度员在「实时定位地图 → 车辆定位接入」为指定车牌创建设备密钥，然后用手机打开同一 HTTPS 站点的 `/report.html`。输入密钥并授权定位，手机留在前台即可自动上报。车辆位置同步到车队地图，关联到进行中的订单时也会进入顾客跟车地图和轨迹。每个密钥只对应创建时选择的车辆。详见[手机定位操作步骤](../scripts/vehicle-location/README.md)。

## 手机、地图和部署

手机在前台每 5 秒尝试获取并上报位置，定位或网络请求未完成时会等待。短时无定位、网络错误或服务端暂时不可用会自动重试。顾客地图在履约期间每 3 秒查询服务器，重新切回页面时立即查询。手机需要 **HTTPS、位置权限、系统定位开关及保持页面在前台**。锁屏和切换应用期间需要用车载 GPS 或支持后台定位的原生司机端持续跟踪。详见 [移动端发布步骤](../frontend-miniprogram/README.md)。

默认使用 Leaflet + OpenStreetMap 在线底图，无需地图 key。底图需要能够访问地图服务。可在 `frontend-pc/.env.local` 配置 `VITE_MAP_TILE_URL`、`VITE_MAP_ATTRIBUTION` 并重启前端；服务需支持 Web Mercator XYZ 和 WGS84 位置。高德/腾讯常用 GCJ-02、百度常用 BD-09，不能直接混用，否则会有坐标偏移，需额外坐标转换或改用对应 SDK。页面不会自动地理编码；准确地点由地图选点或手机定位确定，详细地址由用户填写。

手机访问需部署可访问的 HTTPS 域名，并让前端域名的 `/api` 反向代理到后端。后端默认只监听本机，开发预览默认也只绑定本机，直接用手机打开 localhost 或电脑局域网 HTTP 地址不会得到可靠的位置权限。独立域名调用时在 `CORS_ALLOWED_ORIGINS` 中加入确切来源。

订单详情按需加载轨迹。设置 `GPS_RETENTION_DAYS` 可分批清理过期的非订单定位，以及已结束订单中定位时间和订单最后更新时间均超过保存期限的定位。默认值 0 表示保留全部。启用前先按业务保存期限安排归档。

## 模拟网约车流程

以滴滴和 Uber 常见的「设定上车点与目的地、自动匹配、查看接驾车辆、送达」为演练脚本，保留转运所需的服务等级和履约节点。使用测试车、测试账号和模拟地址。在三个浏览器窗口分别登录顾客、司机和管理员，防止会话互相覆盖。

1. **有车时直接匹配。** 先给一辆基础型测试车配置司机和 GPS 密钥，单点上报车辆出发位置。顾客填地址，取手机位置或在地图点选上车点与目的地。提交后期望打开显示车牌和司机的详情，司机任务出现新订单。
2. **查看来车和轨迹。** 司机记录出发后，用下方命令模拟向上车点移动。在顾客地图打开“跟随车辆”，观察车辆移动时地图保持居中。拖动地图或点击“查看全部位置”退出跟随。到达、上车后，再用上车点到目的地的坐标运行一次。记录送达后，顾客地图只显示本单轨迹。
3. **等候和恢复。** 用监护型订单模拟当前没有空闲护士的情况。验证顾客看到匹配进度且可以取消。对另一笔等待订单恢复合格人员后，验证后台自动派车。暂停 GPS 上报两分钟，观察地图切换到最后已知位置，随后恢复上报。
4. **手机和弱网。** 在 Android 和 iOS 的 HTTPS 页面分别测试授权、拒绝定位、移动时短暂断网和从后台切回。坐标可手动选点。顾客在提交中断后点击“重试本次叫车”，订单列表应只有一笔。司机回到前台后，短时故障恢复时会继续上报。

下例将 12 个等间距位置按 5 秒间隔送入实际 GPS 接口。`GPS_DEVICE_TOKEN` 使用测试车的专用密钥。改用自己的起止坐标可分别模拟前往上车点和送往目的地。按 Ctrl+C 可在中途停止。

```powershell
python scripts/gps-report-example.py --server http://127.0.0.1:8080 --latitude 31.224 --longitude 121.462 --to-latitude 31.2304 --to-longitude 121.4737 --points 12 --interval 5 --accuracy 8
```

演练时记录下单到分配耗时、定位采集到顾客看到位置的延迟、弱网恢复耗时。下一轮可结合目标城市的地图服务验证医院入口搜索、道路路线与道路 ETA，再验证任务通知和重新进入订单的速度。

## 验证

```powershell
cd backend
$env:RUN_SQLSERVER_TESTS = 'true'
mvn.cmd test
cd ../frontend-pc
npm.cmd run build
npm.cmd run test:e2e
```

集成测试使用真实 SQL Server 检查直接接单、重复下单、近车优先、监护型护士约束、重试、并发占用、设备密钥停用、手机位置上报、乱序位置、顾客权限和任务结束后的定位隔离。手机与实际硬件的信号、网络和浏览器权限仍需在目标设备现场验证。
