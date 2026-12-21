# 五邑课表

五邑大学教务系统的 Android 客户端，支持 Android 8.0 及以上版本。课表和日程优先读取本地数据，可离线查看。

[下载最新版本](https://github.com/codeBennyLaw/WyuTimetable/releases/latest)

## 功能

- **课表**：同步学期课程、切换周次、编辑课程、处理冲突和调换日期。
- **更多**：集中查看日程、考试与成绩、体测和创新学分，支持自建日程。
- **提醒与组件**：课程、考试提醒，Live Update 实时通知及桌面组件。
- **个性化与更新**：深浅模式、字号、100～500ms 动画速度（50ms 一档），应用内检查更新、下载与 Markdown 更新日志。

## 项目结构

项目包含 Android 应用模块 [`app`](app/) 和液态玻璃渲染模块 [`liquidglass`](liquidglass/)。

- [TimetableApplication](app/src/main/java/cn/wyu/timetable/TimetableApplication.kt) 启动应用，[AppCore](app/src/main/java/cn/wyu/timetable/AppCore.kt) 装配仓库、会话和同步服务，[MainActivity](app/src/main/java/cn/wyu/timetable/MainActivity.kt) 管理页面导航与系统入口。
- 界面按功能分为 [课表](app/src/main/java/cn/wyu/timetable/ui/timetable/)、[日程](app/src/main/java/cn/wyu/timetable/ui/agenda/)、[教务记录](app/src/main/java/cn/wyu/timetable/ui/academic/)和[更新界面](app/src/main/java/cn/wyu/timetable/ui/updates/)，共用的[弹窗](app/src/main/java/cn/wyu/timetable/ui/dialog/)和[短提示](app/src/main/java/cn/wyu/timetable/ui/feedback/)独立归类。
- [`auth/`](app/src/main/java/cn/wyu/timetable/auth/) 管理账号认证，[`net/`](app/src/main/java/cn/wyu/timetable/net/) 请求和解析教务数据，[`sync/`](app/src/main/java/cn/wyu/timetable/sync/) 调度同步，[`data/`](app/src/main/java/cn/wyu/timetable/data/) 负责 SQLite 与页面快照。

### 功能代码索引

| 功能 | 从这里开始 | 核心实现 |
| --- | --- | --- |
| 登录、验证码与会话续期 | [SettingsPage.startLogin](app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt) | [SessionManager](app/src/main/java/cn/wyu/timetable/auth/SessionManager.kt) 管理登录与续期，[HttpEngine](app/src/main/java/cn/wyu/timetable/net/HttpEngine.kt) 发起请求并处理会话响应。 |
| 课表显示、选周与周统计 | [TimetablePage](app/src/main/java/cn/wyu/timetable/ui/timetable/TimetablePage.kt) | [TimetableWeekReader.load](app/src/main/java/cn/wyu/timetable/data/TimetableWeekReader.kt) 读取当前周和相邻周，[TimetableGridView](app/src/main/java/cn/wyu/timetable/ui/timetable/TimetableGridView.kt) 绘制表头、格线和课程卡片。 |
| 设置中的学期课表 | [SettingsPage.rebuildSemesters](app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt) | [SemesterTimetableList](app/src/main/java/cn/wyu/timetable/ui/settings/SemesterTimetableList.kt) 复用学期列表行，显示课程数、最近刷新时间和课表入口。 |
| 课表刷新与每日检测 | [SyncEngine](app/src/main/java/cn/wyu/timetable/sync/SyncEngine.kt) | 手动刷新从 `syncManualSemester` 拉取并合并课表。[StartupChangeScanner.scan](app/src/main/java/cn/wyu/timetable/sync/StartupChangeScanner.kt) 计算教务变化，确认后由 `syncStartupChanges` 写入。 |
| 取消手动刷新 | [RefreshFeedback](app/src/main/java/cn/wyu/timetable/ui/feedback/RefreshFeedback.kt) | [RefreshCancellation](app/src/main/java/cn/wyu/timetable/sync/RefreshCancellation.kt) 断开本次请求，在事务提交前取消时保留原数据；进度跨页由 [FeedbackQueue](app/src/main/java/cn/wyu/timetable/ui/feedback/FeedbackQueue.kt) 管理。 |
| 课程编辑、冲突与日期调换 | [CourseEditDialog](app/src/main/java/cn/wyu/timetable/ui/timetable/CourseEditDialog.kt) | [CourseEditing](app/src/main/java/cn/wyu/timetable/data/CourseEditing.kt) 计算本地修改，[SemesterConflictProjection](app/src/main/java/cn/wyu/timetable/conflict/SemesterConflictProjection.kt) 选择冲突课程，[DaySwapPlan](app/src/main/java/cn/wyu/timetable/data/DaySwaps.kt) 在读取时映射展示日期。 |
| 日程、倒计时与状态变化 | [AgendaPage](app/src/main/java/cn/wyu/timetable/ui/agenda/AgendaPage.kt) | [AgendaEventReader](app/src/main/java/cn/wyu/timetable/data/AgendaEventReader.kt) 合并课程、考试和自建日程，[AgendaTimeline / AgendaCountdown](app/src/main/java/cn/wyu/timetable/data/AgendaEvent.kt) 计算状态与倒计时。编辑入口为 [AgendaEditDialog](app/src/main/java/cn/wyu/timetable/ui/agenda/AgendaEditDialog.kt)。 |
| 考试、成绩与学期筛选 | [AcademicRecordPage](app/src/main/java/cn/wyu/timetable/ui/academic/AcademicRecordPage.kt) | [AcademicRecordLoader.exams](app/src/main/java/cn/wyu/timetable/data/AcademicRecordLoader.kt) 读取考试和成绩，[ExamRecordProjection](app/src/main/java/cn/wyu/timetable/data/ExamRecordProjection.kt) 合并记录，[ExamListProjection](app/src/main/java/cn/wyu/timetable/data/ExamListProjection.kt) 生成考试分组与展示范围，页面负责交互和动画。 |
| 本地分数编辑 | [AcademicRecordPage.editScore](app/src/main/java/cn/wyu/timetable/ui/academic/AcademicRecordPage.kt) | 长按分数打开编辑，[GradeScoreEdits](app/src/main/java/cn/wyu/timetable/data/GradeScoreEdits.kt) 按账号保存本地覆盖，读库后叠加到卡片，支持恢复教务成绩。 |
| 体测与毕业折算分 | [FitnessComparisonView](app/src/main/java/cn/wyu/timetable/ui/academic/FitnessComparisonView.kt) | [FitnessComparison](app/src/main/java/cn/wyu/timetable/data/FitnessComparison.kt) 按项目对齐历次测试，固定项目列供横向比较；[FitnessCardView](app/src/main/java/cn/wyu/timetable/ui/academic/FitnessCardView.kt) 提供按次阅读。 [AcademicRecordLoader.fitness](app/src/main/java/cn/wyu/timetable/data/AcademicRecordLoader.kt) 读取体测缓存或教务数据，[FitnessGraduation](app/src/main/java/cn/wyu/timetable/data/FitnessGraduation.kt) 计算折算分。 |
| 创新学分与累计学分 | [AcademicRecordLoader.credits](app/src/main/java/cn/wyu/timetable/data/AcademicRecordLoader.kt) | [CreditRecord.total](app/src/main/java/cn/wyu/timetable/net/CreditRecord.kt) 汇总已认定学分，[AcademicRecordPage](app/src/main/java/cn/wyu/timetable/ui/academic/AcademicRecordPage.kt) 展示统计和卡片。 |
| 课程与考试系统提醒 | [ReminderScheduler.rebuildFromLocalData](app/src/main/java/cn/wyu/timetable/ReminderScheduler.kt) | 读取 [BackgroundEvents](app/src/main/java/cn/wyu/timetable/data/BackgroundEvents.kt) 的本地事件，使用 [Alarms](app/src/main/java/cn/wyu/timetable/reminder/Alarms.kt) 安排触发。 |
| Live Update 胶囊 | [LiveNotificationManager.refresh](app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationManager.kt) | [LiveNotificationWindow](app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationWindow.kt) 计算通知显示窗口，[LiveUpdatePlatform](app/src/main/java/cn/wyu/timetable/reminder/LiveUpdatePlatform.kt) 对接系统样式。 |
| 桌面组件 | [WidgetUpdater](app/src/main/java/cn/wyu/timetable/widget/WidgetUpdater.kt) | [WidgetDataSource](app/src/main/java/cn/wyu/timetable/widget/WidgetDataSource.kt) 读取组件所需数据，[WidgetCollection](app/src/main/java/cn/wyu/timetable/widget/WidgetCollection.kt) 绑定列表和点击入口。 |
| 应用更新与更新日志 | [SettingsUpdateActions](app/src/main/java/cn/wyu/timetable/ui/updates/SettingsUpdateActions.kt) | [ReleaseUpdates](app/src/main/java/cn/wyu/timetable/update/ReleaseUpdates.kt) 选择发行源，[UpdateApk](app/src/main/java/cn/wyu/timetable/update/UpdateApk.kt) 保存和校验安装包，[ReleaseNotesDialog](app/src/main/java/cn/wyu/timetable/ui/updates/ReleaseNotesDialog.kt) 展示日志。 |
| 液态玻璃、弹窗与转场 | [GlassDialog](app/src/main/java/cn/wyu/timetable/ui/dialog/GlassDialog.kt) | [DialogOriginMotion](app/src/main/java/cn/wyu/timetable/ui/dialog/DialogOriginMotion.kt) 根据入口坐标展开和收回，[DialogFrostedColumn](app/src/main/java/cn/wyu/timetable/ui/dialog/DialogFrostedColumn.kt) 绘制滚动边缘，[液态玻璃模块](liquidglass/)负责采样和折射。 |
| 个性化设置 | [AppearanceSettings](app/src/main/java/cn/wyu/timetable/ui/settings/AppearanceSettings.kt) | 管理字号预览、主题选择与动画时长；[AppExecutors](app/src/main/java/cn/wyu/timetable/concurrent/AppExecutors.kt) 为后台任务提供统一命名。 |
| 主题、字号与导航 | [MainActivity](app/src/main/java/cn/wyu/timetable/MainActivity.kt) | [MorePage](app/src/main/java/cn/wyu/timetable/ui/MorePage.kt) 切换子页，[ThemePalette](app/src/main/java/cn/wyu/timetable/ui/ThemePalette.kt) 提供主题颜色，[AppFontTransition](app/src/main/java/cn/wyu/timetable/ui/AppFontTransition.kt) 更新字号。 |

课表同步从教务接口取回数据，经同步层合并后写入 SQLite。课表、日程、组件和提醒从同一份本地数据各自生成展示结果。Android 的 Activity、广播和服务入口见 [AndroidManifest.xml](app/src/main/AndroidManifest.xml)。

## SQLite 数据库

应用使用 **1 个 SQLite 数据库、9 张业务表**，数据库文件为 `wyu_timetable.db`，结构版本为 **14**。表数量按应用建表代码统计，不含 SQLite／Android 自动维护的内部表。建表与升级代码见 [`data/TimetableDb.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableDb.kt)。

| 表名 | 用途 | 主键或唯一约束 |
| --- | --- | --- |
| `courses` | 课程课次、教务原始数据与本地编辑状态 | 主键 `id`；教务课程按 `(owner, semester, identity_key)` 部分唯一索引去重 |
| `week_dates` | 学期、周次、星期到日期的映射 | 联合主键 `(owner, semester, week, day)` |
| `semesters` | 学期名称、课程数量和最近同步时间 | 联合主键 `(owner, code)` |
| `account` | 最近登录的账号、加密密码及账号是否启用 | 主键 `id`，限定为 `1` |
| `http_cookies` | 当前账号的教务登录会话 Cookie，含主机、路径与 HTTPS 范围 | 主键 `id`；`(owner, domain, name, path)` 唯一 |
| `app_prefs` | 主题、字号、动画速度和提醒等设置 | 主键 `key` |
| `academic_read_cache` | 按账号和类别保存成绩、体测、创新学分及个人资料 JSON 缓存 | 联合主键 `(owner, kind)` |
| `agenda_tasks` | 自建日程及标签 | 主键 `id` |
| `exams` | 教务考试安排 | 联合主键 `(owner, id)` |

教务来源按账号读取。归属不明的旧记录保留在库中，刷新后可获取当前账号的课表和考试数据。手动课程和自建日程仍可跨账号使用。日期调换另存于 SharedPreferences，由 [`data/DaySwaps.kt`](app/src/main/java/cn/wyu/timetable/data/DaySwaps.kt) 管理。表间关联由数据仓库层维护，当前建表未声明外键。

<details>
<summary>展开完整表结构：77 个字段及 6 个显式索引</summary>

以下 SQL 对应当前建表代码，包含字段类型、默认值、主键和唯一性约束。

```sql
CREATE TABLE courses(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    semester TEXT NOT NULL,
    week INTEGER NOT NULL DEFAULT 0,
    day_of_week INTEGER NOT NULL,
    period_start INTEGER NOT NULL,
    period_end INTEGER NOT NULL,
    periods_csv TEXT NOT NULL DEFAULT '',
    name TEXT NOT NULL,
    course_type TEXT NOT NULL DEFAULT '',
    course_sequence TEXT NOT NULL DEFAULT '',
    is_retake INTEGER NOT NULL DEFAULT 0,
    is_attendance_exempt INTEGER,
    assessment_method TEXT NOT NULL DEFAULT '',
    teacher TEXT NOT NULL DEFAULT '',
    location TEXT NOT NULL DEFAULT '',
    date TEXT NOT NULL DEFAULT '',
    start_time TEXT NOT NULL DEFAULT '',
    end_time TEXT NOT NULL DEFAULT '',
    raw TEXT NOT NULL DEFAULT '',
    origin TEXT NOT NULL DEFAULT 'api',
    user_state TEXT NOT NULL DEFAULT 'untouched',
    identity_key TEXT NOT NULL DEFAULT '',
    content_hash TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL DEFAULT 0,
    owner TEXT
);

CREATE TABLE week_dates(
    owner TEXT,
    semester TEXT NOT NULL,
    week INTEGER NOT NULL,
    day INTEGER NOT NULL,
    date TEXT NOT NULL,
    PRIMARY KEY(owner, semester, week, day)
);

CREATE TABLE semesters(
    owner TEXT,
    code TEXT NOT NULL,
    label TEXT NOT NULL DEFAULT '',
    has_data INTEGER NOT NULL DEFAULT 0,
    course_count INTEGER NOT NULL DEFAULT 0,
    last_sync_at INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY(owner, code)
);

CREATE TABLE account(
    id INTEGER PRIMARY KEY CHECK(id = 1),
    username TEXT NOT NULL DEFAULT '',
    display_name TEXT NOT NULL DEFAULT '',
    password_cipher BLOB,
    password_iv BLOB,
    last_login_at INTEGER NOT NULL DEFAULT 0,
    active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0, 1))
);

CREATE TABLE http_cookies(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    domain TEXT NOT NULL,
    name TEXT NOT NULL,
    value TEXT NOT NULL,
    path TEXT NOT NULL DEFAULT '/',
    expires_at INTEGER NOT NULL DEFAULT 0,
    secure INTEGER NOT NULL DEFAULT 0,
    owner TEXT,
    host_only INTEGER NOT NULL DEFAULT 0,
    UNIQUE(owner, domain, name, path)
);

CREATE TABLE app_prefs(key TEXT PRIMARY KEY, value TEXT NOT NULL);

CREATE TABLE academic_read_cache(
    owner TEXT NOT NULL, kind TEXT NOT NULL, body TEXT NOT NULL, updated_at INTEGER NOT NULL,
    PRIMARY KEY(owner, kind));

CREATE TABLE agenda_tasks(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    title TEXT NOT NULL, date TEXT NOT NULL,
    start_time TEXT NOT NULL, end_time TEXT NOT NULL,
    location TEXT NOT NULL DEFAULT '', notes TEXT NOT NULL DEFAULT '', tags_csv TEXT NOT NULL DEFAULT ''
);

CREATE TABLE exams(
    id TEXT NOT NULL, semester TEXT NOT NULL, name TEXT NOT NULL,
    kind TEXT NOT NULL DEFAULT '', date TEXT NOT NULL,
    start_time TEXT NOT NULL, end_time TEXT NOT NULL,
    location TEXT NOT NULL DEFAULT '', seat TEXT NOT NULL DEFAULT '',
    raw TEXT NOT NULL DEFAULT '', owner TEXT,
    PRIMARY KEY(owner, id)
);

-- 显式索引；主键和 UNIQUE 约束自动生成的索引不重复列出。
CREATE INDEX idx_courses_sem_week ON courses(semester, week);
CREATE INDEX idx_courses_date ON courses(date);
CREATE UNIQUE INDEX idx_courses_identity ON courses(owner, semester, identity_key)
WHERE origin = 'api' AND identity_key != '';
CREATE INDEX idx_agenda_tasks_date ON agenda_tasks(date);
CREATE INDEX idx_exams_owner_date ON exams(owner, date, start_time, name);
CREATE INDEX idx_exams_owner_sem_date ON exams(owner, semester, date, start_time, name);
```

</details>

## 构建

需要 JDK 17 和 Android SDK（编译 API 36），在项目根目录运行：

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
.\gradlew.bat :app:lintDebug
```

APK 输出到 `app/build/outputs/apk/`。正式构建通过 `WYUTIMETABLE_RELEASE_STORE_FILE`、`WYUTIMETABLE_RELEASE_STORE_PASSWORD`、`WYUTIMETABLE_RELEASE_KEY_ALIAS` 与 `WYUTIMETABLE_RELEASE_KEY_PASSWORD` 配置签名，打包前校验签名证书与 4.1.8 一致。

私有 GitHub 和 Gitee 更新源沿用构建配置中的 `githubReleaseToken` 和 `giteeReleaseToken`，依次从 Gradle 属性、环境变量（`GITHUB_RELEASE_TOKEN`、`GITEE_RELEASE_TOKEN`）或本机 `local.properties` 读取。令牌会进入 APK，可从包内提取，供应用使用的令牌应仅有对应仓库的读取权限。双平台发行版使用相同版本标签和同一个正式 APK。

打开更新日志或点击右下角刷新时，应用使用 `githubReleaseToken` 从 GitHub 读取发行版并更新本地缓存。联网失败时可查看此设备上次成功读取的日志。

## 参考与依赖

- 液态玻璃：[QmDeve/AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView)，项目内保留 MIT 许可证。
- 教务接口：[项目内接口参考文档](docs/api/chengfang-edu-api-docs/README.md)，非官方文档，附 [MIT 许可证](docs/api/chengfang-edu-api-docs/LICENSE)；[原项目](https://github.com/xyj19/chengfang-edu-api-docs)。
- Markdown：[Markwon](https://github.com/noties/Markwon)。
