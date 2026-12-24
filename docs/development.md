# 开发指南

[返回项目首页](../README.md)

## 项目结构

项目包含 Android 应用模块 [`app`](../app/) 和液态玻璃渲染模块 [`liquidglass`](../liquidglass/)。

- [TimetableApplication](../app/src/main/java/cn/wyu/timetable/TimetableApplication.kt) 启动应用，[AppCore](../app/src/main/java/cn/wyu/timetable/AppCore.kt) 装配仓库、会话和同步服务，[MainActivity](../app/src/main/java/cn/wyu/timetable/MainActivity.kt) 管理页面导航与系统入口。
- 界面按功能分为 [课表](../app/src/main/java/cn/wyu/timetable/ui/timetable/)、[日程](../app/src/main/java/cn/wyu/timetable/ui/agenda/)、[教务记录](../app/src/main/java/cn/wyu/timetable/ui/academic/)和[更新界面](../app/src/main/java/cn/wyu/timetable/ui/updates/)，共用的[弹窗](../app/src/main/java/cn/wyu/timetable/ui/dialog/)和[短提示](../app/src/main/java/cn/wyu/timetable/ui/feedback/)独立归类。
- [`auth/`](../app/src/main/java/cn/wyu/timetable/auth/) 管理账号认证，[`net/`](../app/src/main/java/cn/wyu/timetable/net/) 请求和解析教务数据，[`sync/`](../app/src/main/java/cn/wyu/timetable/sync/) 调度同步，[`data/`](../app/src/main/java/cn/wyu/timetable/data/) 负责 SQLite 与页面快照。

### 功能代码索引

| 功能 | 从这里开始 | 核心实现 |
| --- | --- | --- |
| 登录、验证码与会话续期 | [SettingsPage.startLogin](../app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt) | [SessionManager](../app/src/main/java/cn/wyu/timetable/auth/SessionManager.kt) 管理登录与续期，[HttpEngine](../app/src/main/java/cn/wyu/timetable/net/HttpEngine.kt) 发起请求并处理会话响应。 |
| 课表显示、选周与周统计 | [TimetablePage](../app/src/main/java/cn/wyu/timetable/ui/timetable/TimetablePage.kt) | [TimetableWeekReader.load](../app/src/main/java/cn/wyu/timetable/data/TimetableWeekReader.kt) 读取当前周和相邻周，[TimetableGridView](../app/src/main/java/cn/wyu/timetable/ui/timetable/TimetableGridView.kt) 绘制表头、格线和课程卡片。 |
| 设置中的学期课表 | [SettingsPage.rebuildSemesters](../app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt) | [SemesterTimetableList](../app/src/main/java/cn/wyu/timetable/ui/settings/SemesterTimetableList.kt) 复用学期列表行，显示课程数、最近刷新时间和课表入口。 |
| 课表刷新与每日检测 | [SyncEngine](../app/src/main/java/cn/wyu/timetable/sync/SyncEngine.kt) | 手动刷新从 `syncManualSemester` 拉取并合并课表。[StartupChangeScanner.scan](../app/src/main/java/cn/wyu/timetable/sync/StartupChangeScanner.kt) 计算教务变化，确认后由 `syncStartupChanges` 写入。 |
| 取消手动刷新 | [RefreshFeedback](../app/src/main/java/cn/wyu/timetable/ui/feedback/RefreshFeedback.kt) | [RefreshCancellation](../app/src/main/java/cn/wyu/timetable/sync/RefreshCancellation.kt) 断开本次请求，在事务提交前取消时保留原数据；进度跨页由 [FeedbackQueue](../app/src/main/java/cn/wyu/timetable/ui/feedback/FeedbackQueue.kt) 管理。 |
| 课程编辑、冲突与日期调换 | [CourseEditDialog](../app/src/main/java/cn/wyu/timetable/ui/timetable/CourseEditDialog.kt) | [CourseEditing](../app/src/main/java/cn/wyu/timetable/data/CourseEditing.kt) 计算本地修改，[SemesterConflictProjection](../app/src/main/java/cn/wyu/timetable/conflict/SemesterConflictProjection.kt) 选择冲突课程，[DaySwapPlan](../app/src/main/java/cn/wyu/timetable/data/DaySwaps.kt) 在读取时映射展示日期。 |
| 日程、倒计时与状态变化 | [AgendaPage](../app/src/main/java/cn/wyu/timetable/ui/agenda/AgendaPage.kt) | [AgendaEventReader](../app/src/main/java/cn/wyu/timetable/data/AgendaEventReader.kt) 合并课程、考试和自建日程，[AgendaTimeline / AgendaCountdown](../app/src/main/java/cn/wyu/timetable/data/AgendaEvent.kt) 计算状态与倒计时。编辑入口为 [AgendaEditDialog](../app/src/main/java/cn/wyu/timetable/ui/agenda/AgendaEditDialog.kt)。 |
| 考试、成绩与学期筛选 | [AcademicRecordPage](../app/src/main/java/cn/wyu/timetable/ui/academic/AcademicRecordPage.kt) | [AcademicRecordLoader.exams](../app/src/main/java/cn/wyu/timetable/data/AcademicRecordLoader.kt) 读取考试和成绩，[ExamRecordProjection](../app/src/main/java/cn/wyu/timetable/data/ExamRecordProjection.kt) 合并记录，[ExamListProjection](../app/src/main/java/cn/wyu/timetable/data/ExamListProjection.kt) 生成考试分组与展示范围，页面负责交互和动画。 |
| 本地分数编辑 | [AcademicRecordPage.editScore](../app/src/main/java/cn/wyu/timetable/ui/academic/AcademicRecordPage.kt) | 长按分数打开编辑，[GradeScoreEdits](../app/src/main/java/cn/wyu/timetable/data/GradeScoreEdits.kt) 按账号保存本地覆盖，读库后叠加到卡片，支持恢复教务成绩。 |
| 体测与毕业折算分 | [FitnessHistoryCardView](../app/src/main/java/cn/wyu/timetable/ui/academic/FitnessHistoryCardView.kt) | [FitnessHistory](../app/src/main/java/cn/wyu/timetable/data/FitnessHistory.kt) 按项目汇集完整历史，展开后纵向查看历次原始成绩；[FitnessCardView](../app/src/main/java/cn/wyu/timetable/ui/academic/FitnessCardView.kt) 提供按次阅读。[AcademicRecordLoader.fitness](../app/src/main/java/cn/wyu/timetable/data/AcademicRecordLoader.kt) 读取缓存或教务数据，[FitnessGraduation](../app/src/main/java/cn/wyu/timetable/data/FitnessGraduation.kt) 计算折算分。 |
| 创新学分与累计学分 | [AcademicRecordLoader.credits](../app/src/main/java/cn/wyu/timetable/data/AcademicRecordLoader.kt) | [CreditRecord.total](../app/src/main/java/cn/wyu/timetable/net/CreditRecord.kt) 汇总已认定学分，[AcademicRecordPage](../app/src/main/java/cn/wyu/timetable/ui/academic/AcademicRecordPage.kt) 展示统计和卡片。 |
| 课程与考试系统提醒 | [ReminderScheduler.rebuildFromLocalData](../app/src/main/java/cn/wyu/timetable/ReminderScheduler.kt) | 读取 [BackgroundEvents](../app/src/main/java/cn/wyu/timetable/data/BackgroundEvents.kt) 的本地事件，使用 [Alarms](../app/src/main/java/cn/wyu/timetable/reminder/Alarms.kt) 安排触发。 |
| Live Update 胶囊 | [LiveNotificationManager.refresh](../app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationManager.kt) | [LiveNotificationWindow](../app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationWindow.kt) 计算通知显示窗口，[LiveUpdatePlatform](../app/src/main/java/cn/wyu/timetable/reminder/LiveUpdatePlatform.kt) 对接系统样式。 |
| 桌面组件 | [WidgetUpdater](../app/src/main/java/cn/wyu/timetable/widget/WidgetUpdater.kt) | [WidgetDataSource](../app/src/main/java/cn/wyu/timetable/widget/WidgetDataSource.kt) 读取组件所需数据，[WidgetCollection](../app/src/main/java/cn/wyu/timetable/widget/WidgetCollection.kt) 绑定列表和点击入口。 |
| 应用更新与更新日志 | [SettingsUpdateActions](../app/src/main/java/cn/wyu/timetable/ui/updates/SettingsUpdateActions.kt) | [ReleaseUpdates](../app/src/main/java/cn/wyu/timetable/update/ReleaseUpdates.kt) 选择发行源，[UpdateApk](../app/src/main/java/cn/wyu/timetable/update/UpdateApk.kt) 保存和校验安装包，[ReleaseNotesDialog](../app/src/main/java/cn/wyu/timetable/ui/updates/ReleaseNotesDialog.kt) 展示日志。 |
| 液态玻璃、弹窗与转场 | [GlassDialog](../app/src/main/java/cn/wyu/timetable/ui/dialog/GlassDialog.kt) | [DialogOriginMotion](../app/src/main/java/cn/wyu/timetable/ui/dialog/DialogOriginMotion.kt) 根据入口坐标展开和收回，[DialogFrostedColumn](../app/src/main/java/cn/wyu/timetable/ui/dialog/DialogFrostedColumn.kt) 绘制滚动边缘，[液态玻璃模块](../liquidglass/)负责采样和折射。 |
| 个性化设置 | [AppearanceSettings](../app/src/main/java/cn/wyu/timetable/ui/settings/AppearanceSettings.kt) | 管理字号预览、主题选择与动画时长；[AppExecutors](../app/src/main/java/cn/wyu/timetable/concurrent/AppExecutors.kt) 为后台任务提供统一命名。 |
| 主题、字号与导航 | [MainActivity](../app/src/main/java/cn/wyu/timetable/MainActivity.kt) | [MorePage](../app/src/main/java/cn/wyu/timetable/ui/MorePage.kt) 切换子页，[ThemePalette](../app/src/main/java/cn/wyu/timetable/ui/ThemePalette.kt) 提供主题颜色，[AppFontTransition](../app/src/main/java/cn/wyu/timetable/ui/AppFontTransition.kt) 更新字号。 |

课表同步从教务接口取回数据，经同步层合并后写入 SQLite。课表、日程、组件和提醒从同一份本地数据各自生成展示结果。Android 的 Activity、广播和服务入口见 [AndroidManifest.xml](../app/src/main/AndroidManifest.xml)。

## 构建与发行配置

需要 JDK 17 和 Android SDK（编译 API 36），在项目根目录运行：

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
.\gradlew.bat :app:lintDebug
```

APK 输出到 `app/build/outputs/apk/`。正式构建通过 `WYUTIMETABLE_RELEASE_STORE_FILE`、`WYUTIMETABLE_RELEASE_STORE_PASSWORD`、`WYUTIMETABLE_RELEASE_KEY_ALIAS` 与 `WYUTIMETABLE_RELEASE_KEY_PASSWORD` 配置签名，打包前校验项目配置的签名证书。

私有 GitHub 和 Gitee 更新源沿用构建配置中的 `githubReleaseToken` 和 `giteeReleaseToken`，依次从 Gradle 属性、环境变量（`GITHUB_RELEASE_TOKEN`、`GITEE_RELEASE_TOKEN`）或本机 `local.properties` 读取。令牌会进入 APK，可从包内提取，供应用使用的令牌应仅有对应仓库的读取权限。双平台发行版使用相同版本标签和同一个正式 APK。

打开更新日志或点击右下角刷新时，应用使用 `githubReleaseToken` 从 GitHub 读取发行版并更新本地缓存。联网失败时可查看此设备上次成功读取的日志。

日常开发可先构建 Debug APK；完整构建中的 `assembleRelease` 需要上述四项签名环境变量，并使用与项目预置证书指纹匹配的签名证书。未配置或证书不匹配时，Release 打包会失败。

仅构建和安装 Debug 版本无需配置发行源令牌；应用内访问私有发行源时需要相应令牌。不要将本机配置文件或签名材料提交到仓库。

## 相关文档

- [数据库结构](database.md)
- [答辩手册](答辩.md)
- [教务接口参考](api/chengfang-edu-api-docs/README.md)
