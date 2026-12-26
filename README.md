# 蓝鲸 · Baleen

Android 11 及以上的本地 DNS 防火墙。只把系统 DNS 查询路由到本地 VPN，其他流量走原网络。默认规则为空。点按概览页右上角的「配色」可切换七款主题，默认鲸蓝。

在「规则」里添加域名，或从「查询日志」点选一条记录。支持精确匹配、包含子域名、按包名限制、放行例外和停用。应用规则优先于全局规则，同范围内更具体的域名优先。开启后会请求 Android VPN 授权。其他 VPN 接管时暂停，断开且授权仍有效时尝试恢复。

应用内自带加密 DNS、直接连接 IP、系统缓存和指定私人 DNS 可能绕过过滤。系统 DNS 代理、共享 UID 等会影响来源识别。查询记录保存在设备本地。

## AI 分析

进入「AI 分析 → AI 设置」填写自己的 API Key，选择一个服务使用即可。OpenCode Go 支持填写模型 ID，DeepSeek 使用 deepseek-flash 的联网搜索工具。是否实际搜索由 DeepSeek 决定，应用显示本次响应里的搜索记录与来源。两项服务单独调用，不进行二次复核。

提示词可修改、保存和恢复。手动输入域名或从日志勾选，点「开始分析」才发送列表和分析提示词给所选服务，可能产生费用。应用不上传完整日志、时间和包名。结果仅供参考，勾选并确认后才会添加全局精确拦截规则。API Key 使用本机 Android Keystore 加密存储，清空后保存可删除。

## 构建

JDK 17、Android SDK 35、Gradle 8.10.2。运行 `gradle :app:testDebugUnitTest :app:assembleDebug`。推送版本标签后，GitHub Actions 会在单元测试和模拟器验证通过后签名并发布。

## 致谢

基于 [揪咪 0.9.0](https://github.com/ybblab/Jiumi/tree/v0.9.0) 的 DNS 数据包、TCP 处理和本地 VPN 实现改编。版权及许可见 [NOTICE](app/src/main/assets/NOTICE) 和 [Apache 2.0](LICENSE)。
