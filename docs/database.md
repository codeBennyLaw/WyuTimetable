# 数据库结构

[返回项目首页](../README.md) · [开发指南](development.md)

应用使用 **1 个 SQLite 数据库、9 张业务表**，数据库文件为 `wyu_timetable.db`，结构版本为 **14**。表数量按应用建表代码统计，不含 SQLite／Android 自动维护的内部表。建表与升级代码见 [`data/TimetableDb.kt`](../app/src/main/java/cn/wyu/timetable/data/TimetableDb.kt)。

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

教务来源按账号读取。归属不明的旧记录保留在库中，刷新后可获取当前账号的课表和考试数据。手动课程和自建日程仍可跨账号使用。日期调换另存于 SharedPreferences，由 [`data/DaySwaps.kt`](../app/src/main/java/cn/wyu/timetable/data/DaySwaps.kt) 管理。表间关联由数据仓库层维护，当前建表未声明外键。

## 完整表结构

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
