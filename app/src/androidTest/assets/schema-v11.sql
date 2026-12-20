-- Historical schema from cd7afb8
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
CREATE INDEX idx_courses_sem_week ON courses(semester, week);
CREATE INDEX idx_courses_date ON courses(date);
CREATE UNIQUE INDEX idx_courses_identity ON courses(owner, semester, identity_key)
        WHERE origin = 'api' AND identity_key != '';
CREATE TABLE week_dates(
        owner TEXT, semester TEXT NOT NULL, week INTEGER NOT NULL, day INTEGER NOT NULL, date TEXT NOT NULL,
        PRIMARY KEY(owner, semester, week, day));
CREATE TABLE semesters(
        owner TEXT, code TEXT NOT NULL, label TEXT NOT NULL DEFAULT '', has_data INTEGER NOT NULL DEFAULT 0,
        course_count INTEGER NOT NULL DEFAULT 0, last_sync_at INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY(owner, code));
CREATE TABLE account(
                id INTEGER PRIMARY KEY CHECK(id = 1),
                username TEXT NOT NULL DEFAULT '',
                display_name TEXT NOT NULL DEFAULT '',
                password_cipher BLOB,
                password_iv BLOB,
                last_login_at INTEGER NOT NULL DEFAULT 0
            );
CREATE TABLE http_cookies(
        id INTEGER PRIMARY KEY AUTOINCREMENT, domain TEXT NOT NULL, name TEXT NOT NULL, value TEXT NOT NULL,
        path TEXT NOT NULL DEFAULT '/', expires_at INTEGER NOT NULL DEFAULT 0, secure INTEGER NOT NULL DEFAULT 0,
        owner TEXT, UNIQUE(owner, domain, name, path));
CREATE TABLE app_prefs(key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE exams(
            id TEXT NOT NULL, semester TEXT NOT NULL, name TEXT NOT NULL,
            kind TEXT NOT NULL DEFAULT '', date TEXT NOT NULL,
            start_time TEXT NOT NULL, end_time TEXT NOT NULL,
            location TEXT NOT NULL DEFAULT '', seat TEXT NOT NULL DEFAULT '',
            raw TEXT NOT NULL DEFAULT '', owner TEXT, PRIMARY KEY(owner, id)
        );
CREATE INDEX idx_exams_date ON exams(date);
CREATE TABLE agenda_tasks(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            title TEXT NOT NULL, date TEXT NOT NULL,
            start_time TEXT NOT NULL, end_time TEXT NOT NULL,
            location TEXT NOT NULL DEFAULT '', notes TEXT NOT NULL DEFAULT '', tags_csv TEXT NOT NULL DEFAULT ''
        );
CREATE INDEX idx_agenda_tasks_date ON agenda_tasks(date);
CREATE TABLE academic_read_cache(
            owner TEXT NOT NULL, kind TEXT NOT NULL, body TEXT NOT NULL, updated_at INTEGER NOT NULL,
            PRIMARY KEY(owner, kind));