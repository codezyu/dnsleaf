# 叶盾 · DNSLeaf

Android 11 及以上的本地 DNS 防火墙。只把系统 DNS 查询路由到本地 VPN，其他流量走原网络。默认规则为空。

在「规则」里添加域名，或从「查询日志」点选一条记录。支持精确匹配、包含子域名、按包名限制、放行例外和停用。应用规则优先于全局规则，同范围内更具体的域名优先。开启后会请求 Android VPN 授权。其他 VPN 接管时暂停，断开且授权仍有效时尝试恢复。

应用内自带加密 DNS、直接连接 IP、系统缓存和指定私人 DNS 可能绕过过滤。系统 DNS 代理、共享 UID 等会影响来源识别。查询记录保存在设备本地。

## 构建

JDK 17、Android SDK 35、Gradle 8.10.2。运行 `gradle :app:testDebugUnitTest :app:assembleDebug`。推送版本标签后，GitHub Actions 会在单元测试和模拟器验证通过后签名并发布。

## 致谢

基于 [揪咪 0.9.0](https://github.com/ybblab/Jiumi/tree/v0.9.0) 的 DNS 数据包、TCP 处理和本地 VPN 实现改编。版权及许可见 [NOTICE](app/src/main/assets/NOTICE) 和 [Apache 2.0](LICENSE)。
