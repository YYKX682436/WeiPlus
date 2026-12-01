# WeiPlus 项目指令

## 真机自动化与验收

- 本机已配置 Android SDK 和 ADB。测试手机已开启 USB 调试并拥有 KernelSU Root 权限。
- 需要读取应用私有数据、检查系统状态或执行高级调试时，可以使用 `adb shell su -c`；无需额外征求确认。
- 如果某项验证受到持续性环境阻碍且确实无法解决，可以跳过，并在结果中说明阻碍及未完成的验证。
- **禁止卸载微信或清除微信数据。**

## 开发环境与垃圾清理

每次任务完成后，检查本项目在电脑上产生的临时文件和无用数据，包括不限于：
- 重复的构建产物、日志、截图及临时脚本。
- 过期的测试输出、录屏和调试文件。
- 可确认不再需要的项目缓存及其他冗余文件。
- 历史有遗留也清理

## 本机微信 8.0.80（3220）逆向资料

- 完整本地资料目录：`/Users/muchen/Downloads/WeChat-8.0.80-3220-Reverse-Local`。该目录位于大小写敏感的 APFS 稀疏映像中，映像文件为 `/Users/muchen/Downloads/WeChat-8.0.80-3220-Reverse-Local.sparsebundle`。
- 分析微信 8.0.80/3220 的功能、调用链或兼容性时，先检索此目录的 JADX、fallback Java、Smali、DexSQL/SQLite、资源和研究记录，复用现成结果，避免重复整包逆向。APK SHA-256：`c35a05d5c13bd43cf1f7ff42c13fab070d21509ab2e233596f776d1afcae52f5`；目标版本或哈希不同时先核对，再决定是否补充逆向。
- 已恢复的 APK 位于 `original/apk/weixin8080正式版.apk`，完整调用数据库位于 `dexsql/sqlite/wechat-3220.sqlite`。从 `本地分析导航.md`、`README.md` 和 `目录与校验.md` 开始定位资料。
- 该路径未挂载时，使用 `hdiutil attach -nobrowse -mountpoint /Users/muchen/Downloads/WeChat-8.0.80-3220-Reverse-Local /Users/muchen/Downloads/WeChat-8.0.80-3220-Reverse-Local.sparsebundle` 挂载。JADX Java 是静态反编译结果；关键逻辑以 Smali/DEX 复核。
