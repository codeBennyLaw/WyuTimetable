# 五邑课表（WyuTimetable）

五邑大学教务课表 Android 应用。登录后同步课程，平时打开先看本地课表；不联网也能查看已保存的内容。

## 能做什么

- 按学期、周次看课表；可以手动加课、改课、删课。同一时间有多门课时，点卡片切换显示哪一门，选择会保留。
- 同步教务课表和上课任务，显示重修标记；课程大类、考核方式有数据时一并补齐。手动修改的课程不会被下次同步直接覆盖。
- 桌面组件显示课表和接下来要上的课，课程变动后会更新。
- 上课前、上课中发送提醒；支持的系统可显示 Live Updates 胶囊，在设置里分别开启上课、下课提醒。
- 底部切页和“本周”按钮使用液态玻璃动效。可选浅色、深色或跟随系统。
- 设置页底部可手动检查更新；正式版下载后校验文件，再由系统确认安装。

## 构建

需要 JDK 17 和 Android SDK。在 Windows 下运行：

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
```

Release APK 在 `app/build/outputs/apk/release/WyuTimetable-release-v-2-6-4.apk`。项目用本机 debug keystore 签名；要覆盖安装，签名必须与旧版一致。目前没有测试用例，命令中的 `test` 不会运行测试。

如果 VS Code 提示 Gradle 8.9 不受支持，在命令面板运行 `Java: Clean Java Language Server Workspace`，重新导入项目；项目 Wrapper 使用 Gradle 8.11.1。

## 用到的项目

- 液态玻璃效果基于 [QmDeve/AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView)，源码放在仓库的 `liquidglass/` 模块中，按项目的 MIT 许可使用。
- 教务接口参考 [xyj19/chengfang-edu-api-docs](https://github.com/xyj19/chengfang-edu-api-docs)。它是社区整理的接口文档，教务系统改版后可能需要调整请求。

账号密码保存在本机，密码使用 Android Keystore 加密。私有仓库的更新功能会把构建时配置的 GitHub Token 放进 APK；不要使用高权限 Token。
