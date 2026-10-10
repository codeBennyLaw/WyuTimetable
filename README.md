# 五邑课表

五邑大学教务课表的 Android 客户端。登录后可同步学期课表，也能自己加课、改课；平时打开应用先看本地数据，没网时照样能查。课程提醒、桌面组件和手动检查更新都在应用里。

## 功能在哪

下面的路径都可以直接点开。Android 主代码在 [`app/src/main/java/cn/wyu/timetable/`](app/src/main/java/cn/wyu/timetable/)；想顺着一个功能往下找，可以从对应的界面文件开始。

| 想找的功能 | 代码入口 | 具体做什么 |
| --- | --- | --- |
| 启动、课表/设置切换 | [`TimetableApplication.kt`](app/src/main/java/cn/wyu/timetable/TimetableApplication.kt)、[`MainActivity.kt`](app/src/main/java/cn/wyu/timetable/MainActivity.kt)、[`AppCore.kt`](app/src/main/java/cn/wyu/timetable/AppCore.kt) | 初始化本地服务、预读课表；`MainActivity` 负责页面切换，以及课程变化后的组件和提醒刷新。 |
| 课表页、周次和课程卡片 | [`ui/TimetablePage.kt`](app/src/main/java/cn/wyu/timetable/ui/TimetablePage.kt)、[`ui/WeekPager.kt`](app/src/main/java/cn/wyu/timetable/ui/WeekPager.kt)、[`TimetableGridView.kt`](app/src/main/java/cn/wyu/timetable/TimetableGridView.kt) | 学期/周次展示、左右滑周、回到本周、课表网格和点按课程。 |
| 加课、改课与冲突课程 | [`ui/CourseEditDialog.kt`](app/src/main/java/cn/wyu/timetable/ui/CourseEditDialog.kt)、[`data/TimetableRepository.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableRepository.kt)、[`conflict/SemesterConflictProjection.kt`](app/src/main/java/cn/wyu/timetable/conflict/SemesterConflictProjection.kt)、[`CourseColorSlots.kt`](app/src/main/java/cn/wyu/timetable/CourseColorSlots.kt) | 编辑弹窗、本地保存、冲突课选择与课程颜色分配。 |
| 登录和教务请求 | [`auth/SessionManager.kt`](app/src/main/java/cn/wyu/timetable/auth/SessionManager.kt)、[`auth/CasAuthClient.kt`](app/src/main/java/cn/wyu/timetable/auth/CasAuthClient.kt)、[`auth/ChengfangAuthClient.kt`](app/src/main/java/cn/wyu/timetable/auth/ChengfangAuthClient.kt)、[`AcademicApiClient.kt`](app/src/main/java/cn/wyu/timetable/AcademicApiClient.kt) | CAS/教务登录、会话续期；拉取整学期课表、上课任务等数据。解析逻辑在 [`net/TimetableParser.kt`](app/src/main/java/cn/wyu/timetable/net/TimetableParser.kt)。 |
| 同步和冷启动检查 | [`sync/SyncEngine.kt`](app/src/main/java/cn/wyu/timetable/sync/SyncEngine.kt)、[`sync/SyncMerger.kt`](app/src/main/java/cn/wyu/timetable/sync/SyncMerger.kt)、[`sync/ColdStartScheduleCheck.kt`](app/src/main/java/cn/wyu/timetable/sync/ColdStartScheduleCheck.kt) | 写入教务课表、保留本地改课记录；冷启动在后台比对当前学期，有变化才提示，不自动覆盖。 |
| 本地数据和账号 | [`data/TimetableDb.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableDb.kt)、[`data/TimetableRepository.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableRepository.kt)、[`data/AccountRepository.kt`](app/src/main/java/cn/wyu/timetable/data/AccountRepository.kt)、[`auth/PasswordVault.kt`](app/src/main/java/cn/wyu/timetable/auth/PasswordVault.kt) | SQLite 课程与账号读写；密码经 Android Keystore 加密后保存，用于会话失效后的静默登录。 |
| 上下课提醒和实时通知 | [`ReminderScheduler.kt`](app/src/main/java/cn/wyu/timetable/ReminderScheduler.kt)、[`CourseReminderReceiver.kt`](app/src/main/java/cn/wyu/timetable/CourseReminderReceiver.kt)、[`reminder/LiveNotificationManager.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationManager.kt)、[`reminder/LiveNotificationWindow.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationWindow.kt)、[`reminder/LiveTickReceiver.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveTickReceiver.kt)、[`reminder/LiveDismissReceiver.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveDismissReceiver.kt) | 提醒闹钟、课前/课中通知、倒计时窗口、边界刷新和划掉后的处理；提醒开关在 [`ui/SettingsPage.kt`](app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt)。通知会请求系统 Live Updates，是否显示为胶囊由系统决定。 |
| 桌面组件 | [`widget/WeekWidgetProvider.kt`](app/src/main/java/cn/wyu/timetable/widget/WeekWidgetProvider.kt)、[`widget/UpcomingWidgetProvider.kt`](app/src/main/java/cn/wyu/timetable/widget/UpcomingWidgetProvider.kt)、[`widget/WidgetData.kt`](app/src/main/java/cn/wyu/timetable/widget/WidgetData.kt)、[`widget/WidgetUpdater.kt`](app/src/main/java/cn/wyu/timetable/widget/WidgetUpdater.kt) | 本周课表和近期日程组件；数据改变后的统一更新从 `MainActivity.scheduleWidgetRefresh()` 触发。 |
| 液态玻璃与界面动效 | [`liquidglass/`](liquidglass/)、[`ui/GlassMaterial.kt`](app/src/main/java/cn/wyu/timetable/ui/GlassMaterial.kt)、[`ui/BottomPillBar.kt`](app/src/main/java/cn/wyu/timetable/ui/BottomPillBar.kt)、[`ui/GlassDropletMotion.kt`](app/src/main/java/cn/wyu/timetable/ui/GlassDropletMotion.kt) | 玻璃材质、底栏液滴和“本周”按钮的按压/回弹；页面切换动画在 `MainActivity`。 |
| 检查更新 | [`ui/SettingsPage.kt`](app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt)、[`ui/UpdatePrompt.kt`](app/src/main/java/cn/wyu/timetable/ui/UpdatePrompt.kt)、[`update/ReleaseUpdates.kt`](app/src/main/java/cn/wyu/timetable/update/ReleaseUpdates.kt) | 设置页手动检查；发现新版时显示版本和发布时间，下载后校验安装包。 |

## 开发时遇到的几个问题

- **一打开要等课表。** 以前首屏容易等网络请求。现在 `TimetableApplication` 启动时调用 `TimetablePage.prewarm()`，并行预读 SQLite；先画本地课表，再把教务比对放到后台。`ColdStartScheduleCheck` 只读远端安排，与本地教务课程对照，有变化才弹提示，不会偷偷改课或改动“最近刷新”。
- **整学期同步慢，课程详情又不全。** `AcademicApiClient.fetchSemesterBulk()` 批量取课表；`SyncEngine` 先落库展示基本安排，再从上课任务补重修状态，并结合培养方案、成绩信息尽量补齐课程大类和考核方式。接口没给出的字段不会凭空补。`SyncMerger` 留住手动加课、编辑和删除记录，同步时不把这些操作冲掉；课表内容无变化时也避免多余的列表刷新。
- **切换冲突课，别的课也换颜色。** 冲突选择交给 `SemesterConflictProjection` 和 `TimetableRepository` 管，`CourseColorSlots.assign()` 保留已分配的颜色，新出现的课程再找空槽。这样换掉冲突位置的一门课，不会让周围卡片一起重新上色。
- **临时加的课或已经在上的课，提醒没跟上。** `TimetableRepository.completeManualSchedule()` 为手动课补齐日期和时间；`MainActivity.scheduleLiveRefresh()` 把实时通知刷新放到独立队列，`LiveTickReceiver` 在课程时间边界重新检查。课中通知被划掉后，`LiveDismissReceiver` 会短暂静默并尝试恢复；再次划掉则尊重本节课的选择，不强行反复弹出。
- **改完课程，桌面组件还是旧内容。** 数据变化经 `MainActivity.scheduleDataRefresh()` 分发给课表、提醒和组件；组件由 `WidgetUpdater.updateAll()` 统一刷新，避免只更新应用内卡片。

## 2.8.2

- 对比不同学期的同名考试，区分“已缓考”“缓考”和“补考”；兼容教务系统独立字段标记的缓考数据。
- 为日程标签使用不同颜色；近期日程桌面组件支持点击跳转到对应日期。
- 系统通知新增可调节提前时间的考试提醒；上课提醒名称去除“开启”。
- 修复跨学期考试名称带括号、空格或其他符号时无法关联标签的问题。
- 版本号升级为 2.8.2（versionCode 37）。

## 2.8.0

- 新增日程页，按日期查看课程、考试及缓考；倒计时移至日程页，课表表头标记考试日期。
- 冷启动比对考试安排，更新前先提示；同步失败时保留本地考试。
- 桌面组件展示考试安排，并在考试开始和结束时刷新。
- 解决课表页顶部周数与倒计时文字重叠的问题。

## 2.7.1

- 修复左上角周数区域的点击和按下背景覆盖中间倒计时的问题。
- 在第 4/5 节和第 8/9 节之间增加更醒目的时段分界线，区分上午、下午和晚上的课程。
- 从教务接口读取并保存课序号，在课程详情中只读显示。

## 2.7.0

- 课表页显示距离下一节课的实时倒计时，并根据当前课程状态更新提示。
- 应用从后台返回时重新检查当前日期，减少跨天后课表日期标记滞后的情况。
- 应用固定竖屏显示，避免手机旋转时课表布局切换。

## 构建

需要 JDK 17 和 Android SDK。在 Windows 下从项目根目录运行：

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
```

Release APK 位于 `app/build/outputs/apk/release/WyuTimetable-release-v-2-8-2.apk`（文件名随版本号变化，规则在 [`app/build.gradle.kts`](app/build.gradle.kts)）。当前构建配置使用本机的 debug keystore 签名；覆盖安装时，新旧 APK 的签名必须一致。

## 参考项目

- 液态玻璃效果使用并调整了 [QmDeve/AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView) 的代码，项目内见 [`liquidglass/`](liquidglass/)（MIT）。
- 教务接口的梳理参考 [xyj19/chengfang-edu-api-docs](https://github.com/xyj19/chengfang-edu-api-docs)，这是社区整理的非官方文档。
