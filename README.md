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
| [`TimetableApplication.kt`](app/src/main/java/cn/wyu/timetable/TimetableApplication.kt)、[`AppCore.kt`](app/src/main/java/cn/wyu/timetable/AppCore.kt) | 应用初始化与仓库、网络、同步服务的装配 |
| [`MainActivity.kt`](app/src/main/java/cn/wyu/timetable/MainActivity.kt)、[`ui/`](app/src/main/java/cn/wyu/timetable/ui/) | 标签页导航、界面渲染、弹窗、控件和转场 |
| [`net/`](app/src/main/java/cn/wyu/timetable/net/)、[`auth/`](app/src/main/java/cn/wyu/timetable/auth/) | 教务请求、数据解析和登录认证 |
| [`sync/`](app/src/main/java/cn/wyu/timetable/sync/) | `SyncEngine` 调度同步，`StartupChangeScanner` 比对教务端和本地数据 |
| [`data/`](app/src/main/java/cn/wyu/timetable/data/) | 仓库读写 SQLite，`TimetableWeekReader` 组装课表周快照 |
| [`reminder/`](app/src/main/java/cn/wyu/timetable/reminder/)、[`widget/`](app/src/main/java/cn/wyu/timetable/widget/) | 通知提醒和桌面组件 |
| [`update/`](app/src/main/java/cn/wyu/timetable/update/) | 版本检查和安装包下载 |
| [`liquidglass/`](liquidglass/) | 液态玻璃渲染库 |

课表的数据链路是教务请求 → `SyncEngine` → SQLite → `TimetableWeekReader` → `TimetablePage`。首屏直接读取本地快照，日期调换在读取时应用。

## SQLite 数据库

应用使用 **1 个 SQLite 数据库、9 张业务表**，数据库文件为 `wyu_timetable.db`，结构版本为 **12**。表数量按应用建表代码统计，不含 SQLite／Android 自动维护的内部表。建表与升级代码见 [`data/TimetableDb.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableDb.kt)。

| 表名 | 用途 | 主键或唯一约束 |
| --- | --- | --- |
| `courses` | 课程课次、教务原始数据与本地编辑状态 | 主键 `id`；教务课程按 `(owner, semester, identity_key)` 部分唯一索引去重 |
| `week_dates` | 学期、周次、星期到日期的映射 | 联合主键 `(owner, semester, week, day)` |
| `semesters` | 学期名称、课程数量和最近同步时间 | 联合主键 `(owner, code)` |
| `account` | 当前账号与加密认证信息 | 主键 `id`，限定为 `1` |
| `http_cookies` | 当前账号的教务登录会话 Cookie | 主键 `id`；`(owner, domain, name, path)` 唯一 |
| `app_prefs` | 主题、字号、动画速度和提醒等设置 | 主键 `key` |
| `academic_read_cache` | 按账号和类别保存成绩、体测、创新学分 JSON 缓存 | 联合主键 `(owner, kind)` |
| `agenda_tasks` | 自建日程及标签 | 主键 `id` |
| `exams` | 教务考试安排 | 联合主键 `(owner, id)` |

教务来源按账号读取。归属不明的旧记录保留在库中，刷新后可获取当前账号的课表和考试数据。手动课程和自建日程仍可跨账号使用。日期调换另存于 SharedPreferences，由 [`data/DaySwaps.kt`](app/src/main/java/cn/wyu/timetable/data/DaySwaps.kt) 管理。表间关联由数据仓库层维护，当前建表未声明外键。

<details>
<summary>展开完整表结构：76 个字段及 6 个显式索引</summary>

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
    last_login_at INTEGER NOT NULL DEFAULT 0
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

需要 JDK 17 和 Android SDK（编译 API 35），在项目根目录运行：

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
```

APK 输出到 `app/build/outputs/apk/`。正式构建通过 `WYUTIMETABLE_RELEASE_STORE_FILE`、`WYUTIMETABLE_RELEASE_STORE_PASSWORD`、`WYUTIMETABLE_RELEASE_KEY_ALIAS` 与 `WYUTIMETABLE_RELEASE_KEY_PASSWORD` 配置签名，打包前校验签名证书与 4.1.8 一致。

私有 GitHub 和 Gitee 更新源沿用构建配置中的 `githubReleaseToken` 和 `giteeReleaseToken`，依次从 Gradle 属性、环境变量（`GITHUB_RELEASE_TOKEN`、`GITEE_RELEASE_TOKEN`）或本机 `local.properties` 读取。令牌会进入 APK，可从包内提取，供应用使用的令牌应仅有对应仓库的读取权限。双平台发行版使用相同版本标签和同一个正式 APK。

## 参考与依赖

- 液态玻璃：[QmDeve/AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView)，项目内保留 MIT 许可证。
- 教务接口：[项目内接口参考文档](docs/api/chengfang-edu-api-docs/README.md)，非官方文档，附 [MIT 许可证](docs/api/chengfang-edu-api-docs/LICENSE)；[原项目](https://github.com/xyj19/chengfang-edu-api-docs)。
- Markdown：[Markwon](https://github.com/noties/Markwon)。
