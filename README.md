# 五邑课表

五邑大学教务系统的 Android 客户端，支持 Android 8.0 及以上版本。课表和日程优先读取本地数据，可离线查看。

[下载最新版本](https://github.com/codeBennyLaw/WyuTimetable/releases/latest)

## 功能

- **课表**：同步学期课程、切换周次、编辑课程、处理冲突和调换日期。
- **更多**：集中查看日程、考试与成绩、体测和创新学分，支持自建日程。
- **提醒与组件**：课程、考试提醒，Live Update 实时通知及桌面组件。
- **个性化与更新**：深浅模式、字号、100～500ms 动画速度（50ms 一档），应用内检查更新、下载与 Markdown 更新日志。

## 项目结构

| 目录或入口 | 职责 |
| --- | --- |
| [`app/src/main/java/cn/wyu/timetable/`](app/src/main/java/cn/wyu/timetable/) | 应用入口、主界面与服务初始化 |
| [`ui/`](app/src/main/java/cn/wyu/timetable/ui/) | 页面、弹窗、控件和转场 |
| [`net/`](app/src/main/java/cn/wyu/timetable/net/)、[`auth/`](app/src/main/java/cn/wyu/timetable/auth/) | 教务请求、数据解析和登录认证 |
| [`data/`](app/src/main/java/cn/wyu/timetable/data/)、[`sync/`](app/src/main/java/cn/wyu/timetable/sync/) | 本地存储、数据投影、同步与变化检测 |
| [`reminder/`](app/src/main/java/cn/wyu/timetable/reminder/)、[`widget/`](app/src/main/java/cn/wyu/timetable/widget/) | 通知提醒和桌面组件 |
| [`update/`](app/src/main/java/cn/wyu/timetable/update/) | 版本检查和安装包下载 |
| [`liquidglass/`](liquidglass/) | 液态玻璃渲染库 |

## 构建

需要 JDK 17 和 Android SDK（编译 API 35），在项目根目录运行：

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
```

APK 输出到 `app/build/outputs/apk/`。签名及文件命名配置见 [`app/build.gradle.kts`](app/build.gradle.kts)，覆盖安装需保持签名一致。

## 参考与依赖

- 液态玻璃：[QmDeve/AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView)，项目内保留 MIT 许可证。
- 教务接口：[xyj19/chengfang-edu-api-docs](https://github.com/xyj19/chengfang-edu-api-docs)（[文档副本](https://github.com/zjh2799479254-dev/x-chengfang-edu-api-docs)），社区整理的非官方文档。
- Markdown：[Markwon](https://github.com/noties/Markwon)。
