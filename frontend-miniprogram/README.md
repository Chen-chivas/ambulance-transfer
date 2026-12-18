# 救护车转运微信小程序

顾客和司机共用原生微信小程序，使用现有 Spring Boot 账号、订单和定位接口。顾客可自行注册，司机账号由车行或管理员创建。微信身份授权暂未接入。管理员和调度员继续使用 PC 端。

## 本地调试

1. 按[根目录说明](../README.md)准备 SQL Server 和后端。在项目根目录运行 `.\scripts\start-backend.ps1`，检查 `http://127.0.0.1:8080/api/health/db`。无需启动 PC 前端或新增数据库迁移。
2. 在微信开发者工具选择“小程序 → 导入”，选择包含 `project.config.json` 的 `frontend-miniprogram` 目录。默认 `touristappid` 仅供本地预览，可选择测试号或填入自己的 AppID。源码位于 `miniprogram/`，无需构建 npm。
3. 本地模拟器使用 `miniprogram/config.js` 里的 `http://127.0.0.1:8080/api`。仅本地调试时，在开发者工具的“详情 → 本地设置”中勾选“不校验合法域名”并重新编译。真机需使用手机可访问的 HTTPS 接口。
4. 使用测试库和测试资料。顾客下单会调用真实自动派车接口。准备资质有效的车行、同等级空闲车辆及有证司机，监护型还需空闲护士。可用两个独立会话分别登录顾客和司机。

## 流程验证

- **顾客** 在“立即叫车”选择上车点和目的地，核对详细地址、联系电话和服务等级。可用手机定位上车点，也可手填两地的 WGS84 经纬度。提交后进入订单详情，等待匹配时可填写原因取消。派车后查看司机、车牌、车辆位置和轨迹。
- **司机** 在任务详情按实际进度确认出发、到达上车点、患者上车和送达。主动开启共享后，页面在前台约每 5 秒采集并上报一次 WGS84 位置。停止共享、离开页面、切到后台或任务结束时停止采集，返回后需手动开启。锁屏连续定位请用[车载 GPS](../docs/live-tracking.md)。
- **弱网** 下单时生成 UUID，未收到结果时“重试本次叫车”复用原请求体和 `Idempotency-Key`。JWT 和重试数据仅存在小程序内存中。退出、登录过期或进程结束后，请先登录核对订单列表再决定是否重新叫车。

在仓库根目录用 Node.js 22.12+ 运行独立的页面逻辑测试。测试模拟微信 API 和网络响应，无需数据库。

```powershell
node --test --test-isolation=none frontend-miniprogram/tests/mobile.test.js
```

## 真机与发布

1. 在 `project.config.json` 设置实际 AppID，配置 HTTPS request 合法域名，将 `miniprogram/config.js` 的 `apiBase` 改为 `https://你的域名/api`，保留 `/api` 且末尾不加斜线。开启域名校验。
2. 在微信公众平台按实际用途申请 `getLocation` 和 `chooseLocation` 接口权限，填写用户隐私保护指引。拒绝授权时验证手填地址和坐标仍能下单，司机可继续手动更新履约进度。
3. 微信选点和地图采用 GCJ-02，后端、手机定位和手填坐标采用 WGS84。`miniprogram/lib/geo.js` 使用面向中国大陆的近似转换，边界附近或境外需单独校验。发布前在目标城市用真实医院入口比对手机定位、选点和标记，验证弱网、行程结束及切后台停止共享。

## 用 HTTPS 发布手机网页

1. 在 `frontend-pc` 执行 `npm.cmd ci` 和 `npm.cmd run build`，把 `dist` 部署到有 HTTPS 证书的域名。
2. Web 服务器将 `/api/` 代理到 Spring Boot，其余非静态资源路径回退到 `index.html`。用 `https://你的域名/api/health` 检查代理。服务器安装地图访问所需的配置，并确认目标城市能加载地图底图。[部署文档](../docs/cloud-studio-deployment.md)
3. 用 Android Chrome 和 iOS Safari 访问 HTTPS 域名。顾客验证注册、手机定位设上车点、选目的地、下单、取消待匹配订单和实时跟车。司机验证任务、四个履约操作和手机定位。车载终端继续访问 `POST /api/gps/report`。[接口与演练](../docs/live-tracking.md)

