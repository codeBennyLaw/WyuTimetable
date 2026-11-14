# 五邑课表

五邑大学教务课表的 Android 客户端。登录后可同步学期课表，也能自己加课、改课；平时打开应用先看本地数据，没网时照样能查。“更多”统一查看日程、考试（含成绩）和体测，另有课程提醒、桌面组件和手动检查更新。

## 功能在哪

下面的路径都可以直接点开。Android 主代码在 [`app/src/main/java/cn/wyu/timetable/`](app/src/main/java/cn/wyu/timetable/)；想顺着一个功能往下找，可以从对应的界面文件开始。

| 想找的功能 | 代码入口 | 具体做什么 |
| --- | --- | --- |
| 桌面图标快捷入口 | [`LauncherShortcutActivity.kt`](app/src/main/java/cn/wyu/timetable/LauncherShortcutActivity.kt)、[`shortcuts.xml`](app/src/main/res/xml/shortcuts.xml) | 长按应用图标，选择“课表”或“日程”进入对应标签页；已打开的主界面复用原任务。 |
| 启动与主页面切换 | [`TimetableApplication.kt`](app/src/main/java/cn/wyu/timetable/TimetableApplication.kt)、[`MainActivity.kt`](app/src/main/java/cn/wyu/timetable/MainActivity.kt)、[`AppCore.kt`](app/src/main/java/cn/wyu/timetable/AppCore.kt) | 初始化本地服务、预读课表；`MainActivity` 负责页面切换，以及课程变化后的组件和提醒刷新。 |
| 课表页、周次和课程卡片 | [`ui/TimetablePage.kt`](app/src/main/java/cn/wyu/timetable/ui/TimetablePage.kt)、[`ui/WeekPager.kt`](app/src/main/java/cn/wyu/timetable/ui/WeekPager.kt)、[`TimetableGridView.kt`](app/src/main/java/cn/wyu/timetable/TimetableGridView.kt) | 学期/周次展示、左右滑周、回到本周、课表网格和点按课程；表头圆点沿用考试或自建日程首个标签的颜色，同日不同颜色并排显示、相同颜色合并，无标签日程不显示圆点。 |
| 日程、考试和自建日程 | [`ui/AgendaPage.kt`](app/src/main/java/cn/wyu/timetable/ui/AgendaPage.kt)、[`data/AgendaEvent.kt`](app/src/main/java/cn/wyu/timetable/data/AgendaEvent.kt)、[`data/ManualAgendaRepository.kt`](app/src/main/java/cn/wyu/timetable/data/ManualAgendaRepository.kt)、[`data/ExamRepository.kt`](app/src/main/java/cn/wyu/timetable/data/ExamRepository.kt) | 按日期汇总课程、考试和手动日程；支持左右滑动、日期选择、考试状态标签、日程新增/编辑/删除。时间使用 24 小时制分钟滚轮，切换小时、分钟刻度时提供轻微震动反馈，也能点数字输入；点击标签胶囊进入较紧凑的固定高度选择弹窗，无标签时显示彩色“＋”。勾选与锁定状态平滑过渡，自建标签长按删除。“日程”与其他默认标签互斥，课程属性与考试状态交叉互斥，“线上”可与考试及其状态搭配；“考试”可搭配一种缓考/已缓考/补考状态，选择状态时自动勾选“考试”；取消状态保留“考试”，取消“考试”时一并移除其状态。调课、重修、免听、实验会勾选“课程”，取消“课程”会清除其属性；“线上”独立选择，不绑定父标签。旧冲突组合需修正才能确认或保存，自建标签不受互斥限制；已被日程使用的标签保留删除保护。 |
| 更多与子标签 | [`ui/MorePage.kt`](app/src/main/java/cn/wyu/timetable/ui/MorePage.kt)、[`ui/MoreTabDock.kt`](app/src/main/java/cn/wyu/timetable/ui/MoreTabDock.kt) | 底部“更多”聚合日程、考试、体测和学分，顶部紧凑 dock 直接复用底部导航的玻璃底座、液滴、反光与按压回弹，支持点击和拖动选择；子窗口保留完整底色，从对应顶部入口实际缩放展开和收回；缓存各子页面、筛选与阅读位置，隐藏日程暂停计时，快捷方式和组件可直达日程；更多页与设置页一样铺到透明状态栏下，固定 dock 避让安全区域，列表顶部空位参与滚动。 |
| 考试与学期筛选 | [`ui/AcademicRecordPage.kt`](app/src/main/java/cn/wyu/timetable/ui/AcademicRecordPage.kt)、[`data/ExamPresentation.kt`](app/src/main/java/cn/wyu/timetable/data/ExamPresentation.kt) | 考试页汇总本地各学期教务考试与带“考试”标签的自建日程，默认跟随课表正在展示的学期，也可选全部或指定学期。按正在考试、待考、时间待定和已结束分区，待考显示上海日期下的剩余天数，卡片分列日期、时间、考场与座位；通过卡片右下角“日程”玻璃按钮进入对应日期。日程中的考试增删改会及时同步到考试页，读取期间的变更会补读。顶部左侧展示统计、右侧选择学期，卡片状态及缓考、已缓考、补考和重修使用日程同款胶囊标签。 |
| 成绩与体测 | [`net/AcademicReadClient.kt`](app/src/main/java/cn/wyu/timetable/net/AcademicReadClient.kt)、[`net/AcademicContent.kt`](app/src/main/java/cn/wyu/timetable/net/AcademicContent.kt)、[`data/AcademicReadRepository.kt`](app/src/main/java/cn/wyu/timetable/data/AcademicReadRepository.kt)、[`ui/FitnessCardView.kt`](app/src/main/java/cn/wyu/timetable/ui/FitnessCardView.kt) | 成绩默认跟随课表学期，支持全部或指定学期筛选，已结束记录按考试时间、成绩或中文名称正逆序排列，缺少考试日期的成绩按学期排列；顶部左侧展示统计、右侧用普通文字选择学期，学期文字靠右，排序图标按钮放在右下角刷新按钮上方；切换排序仅对已结束分区播放过渡，前面的分区与阅读位置保持稳定；排序弹窗提供六项选择，可点外部或返回关闭。考试与成绩在同一页展示，在同学期内优先按教学任务和课程编号逐条唯一配对，标识缺失时使用统一全半角和空白后的课程名称；允许同名不同教学班各自匹配成绩，不重复挂载同一份成绩，不合并仍有歧义或标识冲突的记录；同课期中与期末并存时总评只关联期末，卡片标明期中或期末，分册编号参与跨学期考试状态匹配，避免高等数学A(1)与A(2)相互影响；卡片分层展示考试安排、原始成绩、学分、绩点和课程类别，展示缓考、已缓考、补考与重修标签，不把多场考试或同名教学班强行合并；已结束考试的卡片保留状态标签，缺少成绩时显示“暂无成绩”，成绩待公布或未评教时展示对应状态；体测左上角按（大一＋大二＋大三）÷3×50%＋大四×50%展示毕业体测分；未满四年时显示已获折算分并注明缺少年级，以最早的体测学年为大一，后续按年份差依次对应年级，同年成绩不重复计入，冲突时提示确认。下方数据卡片按学校室内与室外项目分类排列，项目名称、原始结果、评分与等级分层显示，普通宽度双列，窄屏或大字号改为单列，总评级在总成绩下方，同一项目的原始成绩、评分和等级合并展示，不推测单位。两者使用按账号隔离的 SQLite 缓存，完整读取分页后才更新，失败保留上次结果。考试和体测使用“今天”同款右下角刷新图标按钮；两页初始保留顶部留空，上滑内容可进入顶部 dock 下方。体测读取个人信息中的性别后显示对应的 1000／800 米跑和引体向上／仰卧起坐，未知性别时保留原始项目名。支持带嵌套格式函数的门户表头、长跑原始成绩及标准总分等级；结果优先使用门户明确标注的成绩列与对应性别的专用项目，评分不代替原始时间，重复别名不拼接成多个成绩；长跑原始秒数换算为 `03'42″` 这样的分秒格式，并兼容已有的分秒文本，修正部分系统字体下秒符号间距过大的问题。 |
| 创新学分 | [`net/CreditRecord.kt`](app/src/main/java/cn/wyu/timetable/net/CreditRecord.kt)、[`net/AcademicReadClient.kt`](app/src/main/java/cn/wyu/timetable/net/AcademicReadClient.kt)、[`ui/AcademicRecordPage.kt`](app/src/main/java/cn/wyu/timetable/ui/AcademicRecordPage.kt) | “更多”顶部在体测右侧提供学分子标签，直接显示全部记录，不按学期分组且不设筛选。左上角汇总全部已审核通过记录的学分，卡片上方突出学分数值，名称、状态、分类与日期分层，长标题、窄屏或大字号时上下排布；结果与状态分别配色，待审核用暖色、未通过用红色，已通过学分用绿色，展示项目分类、奖励与日期；不显示申报学分和通过标签，名称为空时使用项目分类。复用玻璃刷新按钮、全局进度提示、账号隔离缓存及页面收放转场；登录预取和每日变化比对覆盖学分的增删改与审核结果。 |
| 加课、改课与冲突课程 | [`ui/CourseEditDialog.kt`](app/src/main/java/cn/wyu/timetable/ui/CourseEditDialog.kt)、[`data/TimetableRepository.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableRepository.kt)、[`conflict/SemesterConflictProjection.kt`](app/src/main/java/cn/wyu/timetable/conflict/SemesterConflictProjection.kt)、[`CourseColorSlots.kt`](app/src/main/java/cn/wyu/timetable/CourseColorSlots.kt) | 编辑弹窗、本地保存、冲突课选择与课程颜色分配。 |
| 刷新与学期入口 | [`ui/TimetablePage.kt`](app/src/main/java/cn/wyu/timetable/ui/TimetablePage.kt)、[`ui/RefreshFeedback.kt`](app/src/main/java/cn/wyu/timetable/ui/RefreshFeedback.kt)、[`ui/FeedbackOverlayLayout.kt`](app/src/main/java/cn/wyu/timetable/ui/FeedbackOverlayLayout.kt)、[`ui/SettingsPage.kt`](app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt) | 课表刷新图标平时与底栏同一行，浏览其他周时采用日程“+”同款动效向上让位给“本周”入口，返回本周后平滑落回右下角。课表、考试和体测手动刷新的进度与结果由主窗口统一显示，切换主标签页或子标签页后继续保留，结果收起计时不因切页重置，各项任务分别完成或收起，列表不插入刷新状态行；内容未变时直接反馈已是最新。下载浮窗采用居中的紧凑宽度，默认位于底栏上方，实际碰到操作按钮时优先缩窄避让，容纳不下内容时才上移；刷新提示单独显示时居中贴近底栏，仅在实际遮挡按钮时小幅横移或收窄；下载同时显示时按实际高度排在它上方，各自完成、取消或自动收起互不清理。多个刷新提示、键盘和主题变化也参与避让。设置中的学期课表默认展开，可整体折叠，每个学期标题右侧是“课表”入口，刷新操作移到课表页。 |
| 登录和教务请求 | [`auth/SessionManager.kt`](app/src/main/java/cn/wyu/timetable/auth/SessionManager.kt)、[`auth/CasAuthClient.kt`](app/src/main/java/cn/wyu/timetable/auth/CasAuthClient.kt)、[`auth/ChengfangAuthClient.kt`](app/src/main/java/cn/wyu/timetable/auth/ChengfangAuthClient.kt)、[`net/AcademicApiClient.kt`](app/src/main/java/cn/wyu/timetable/net/AcademicApiClient.kt) | CAS/教务登录、会话续期；登录后先显示当前课表，再串行预取各学期考试、成绩、体测和学分，完整分页按账号缓存；拉取整学期课表、上课任务等数据。解析逻辑在 [`net/TimetableParser.kt`](app/src/main/java/cn/wyu/timetable/net/TimetableParser.kt)。 |
| 同步和冷启动检查 | [`sync/SyncEngine.kt`](app/src/main/java/cn/wyu/timetable/sync/SyncEngine.kt)、[`sync/SyncMerger.kt`](app/src/main/java/cn/wyu/timetable/sync/SyncMerger.kt)、[`sync/ColdStartScheduleCheck.kt`](app/src/main/java/cn/wyu/timetable/sync/ColdStartScheduleCheck.kt) | 写入教务课表、保留本地改课记录；冷启动在后台比对当前学期，有变化才提示，不自动覆盖。 |
| 本地数据和账号 | [`data/TimetableDb.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableDb.kt)、[`data/TimetableRepository.kt`](app/src/main/java/cn/wyu/timetable/data/TimetableRepository.kt)、[`data/ManualAgendaRepository.kt`](app/src/main/java/cn/wyu/timetable/data/ManualAgendaRepository.kt)、[`data/AccountRepository.kt`](app/src/main/java/cn/wyu/timetable/data/AccountRepository.kt)、[`auth/PasswordVault.kt`](app/src/main/java/cn/wyu/timetable/auth/PasswordVault.kt) | SQLite 课程、考试、自建日程和账号读写；设置使用轻量缓存减少重复查询；密码经 Android Keystore 加密后保存，用于会话失效后的静默登录。 |
| 上下课提醒和实时通知 | [`ReminderScheduler.kt`](app/src/main/java/cn/wyu/timetable/ReminderScheduler.kt)、[`CourseReminderReceiver.kt`](app/src/main/java/cn/wyu/timetable/CourseReminderReceiver.kt)、[`reminder/LiveNotificationManager.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationManager.kt)、[`reminder/LiveNotificationWindow.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveNotificationWindow.kt)、[`reminder/LiveTickReceiver.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveTickReceiver.kt)、[`reminder/LiveDismissReceiver.kt`](app/src/main/java/cn/wyu/timetable/reminder/LiveDismissReceiver.kt) | 提醒闹钟、课前/课中通知、倒计时窗口、边界刷新和划掉后的处理；提醒开关在 [`ui/SettingsPage.kt`](app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt)。通知会请求系统 Live Updates，是否显示为胶囊由系统决定。 |
| 桌面组件 | [`widget/WeekWidgetProvider.kt`](app/src/main/java/cn/wyu/timetable/widget/WeekWidgetProvider.kt)、[`widget/UpcomingWidgetProvider.kt`](app/src/main/java/cn/wyu/timetable/widget/UpcomingWidgetProvider.kt)、[`widget/WidgetData.kt`](app/src/main/java/cn/wyu/timetable/widget/WidgetData.kt)、[`widget/WidgetUpdater.kt`](app/src/main/java/cn/wyu/timetable/widget/WidgetUpdater.kt) | 本周课表和近期日程组件；背景、日期胶囊、分组和课程文字跟随应用内浅色/深色设置，“跟随系统”时使用桌面的日夜资源。切换主题后同步刷新已有组件；数据改变后的统一更新从 `MainActivity.scheduleWidgetRefresh()` 触发。 |
| 液态玻璃与界面动效 | [`liquidglass/`](liquidglass/)、[`ui/GlassMaterial.kt`](app/src/main/java/cn/wyu/timetable/ui/GlassMaterial.kt)、[`ui/SettingsCards.kt`](app/src/main/java/cn/wyu/timetable/ui/SettingsCards.kt)、[`ui/BottomPillBar.kt`](app/src/main/java/cn/wyu/timetable/ui/BottomPillBar.kt)、[`ui/GlassDropletMotion.kt`](app/src/main/java/cn/wyu/timetable/ui/GlassDropletMotion.kt) | 玻璃材质、底栏液滴和“本周”按钮的按压/回弹；设置分区由 `SettingsCards` 统一构建卡片与折叠动效；[`ui/GlassActionFrame.kt`](app/src/main/java/cn/wyu/timetable/ui/GlassActionFrame.kt) 让设置操作和弹窗操作按钮共用子标签页的玻璃材质，保留原按钮事件和操作颜色；弹窗内按钮通过 [`ui/DialogButtonScene.kt`](app/src/main/java/cn/wyu/timetable/ui/DialogButtonScene.kt) 采样本层面板、底色、正文与模糊过渡，只绘制按钮之前的内容，排除自身及上层视图；学期入口及设置底部版本区使用普通文字；页面、弹窗和选择菜单共用 [`ui/DialogOriginMotion.kt`](app/src/main/java/cn/wyu/timetable/ui/DialogOriginMotion.kt) 的实时视图转场，页面、弹窗、菜单和更多子页面正常开合默认300毫秒，可在“设置 → 个性化”在100～500毫秒内以50毫秒为一档调节，并遵循系统动画倍率；反向、返回取消及目标尺寸变化承接当前姿态和速度；底栏页面的衔接在 [`ui/PageTransitions.kt`](app/src/main/java/cn/wyu/timetable/ui/PageTransitions.kt)。弹窗正文统一在面板范围内绘制后渐进模糊，边界拉伸时也实时透出内容；标题栏和按钮栏遮罩等高。 |
| 检查更新 | [`ui/SettingsPage.kt`](app/src/main/java/cn/wyu/timetable/ui/SettingsPage.kt)、[`ui/UpdatePrompt.kt`](app/src/main/java/cn/wyu/timetable/ui/UpdatePrompt.kt)、[`ui/ReleaseNotesDialog.kt`](app/src/main/java/cn/wyu/timetable/ui/ReleaseNotesDialog.kt)、[`ui/ReleaseMarkdown.kt`](app/src/main/java/cn/wyu/timetable/ui/ReleaseMarkdown.kt)、[`ui/UpdateProgressOverlay.kt`](app/src/main/java/cn/wyu/timetable/ui/UpdateProgressOverlay.kt)、[`update/UpdateDownloadService.kt`](app/src/main/java/cn/wyu/timetable/update/UpdateDownloadService.kt)、[`update/ReleaseUpdates.kt`](app/src/main/java/cn/wyu/timetable/update/ReleaseUpdates.kt) | 设置页手动检查，“检查更新”和“更新日志”在请求中保持原文字并禁止重复点击；“发现新版本”和单版本日志支持原生 Markdown，保留完整正文；历史日志点击后立即打开弹窗，先显示至少750毫秒的加载动画，再淡出加载并渐显版本目录；请求未完成时持续加载，失败在窗口内重试，目录自动加载全部版本，点选查看详情，返回保留目录滚动位置，发布时间显示到秒；点击下载后关闭弹窗，后台下载并在底栏上方以低模糊的实时液态玻璃浮窗显示精简进度，校验完成后进入系统安装。切页和暂时离开应用不打断下载，安装权限允许后继续安装。 |

## 开发时遇到的几个问题

- **首次读取本地数据后，空白页突然跳出内容。** 课表、日程和设置共用一次性的首批内容渐显，SQLite 读取完成并完成布局后平滑显示真实视图；缓存页面返回和后续数据刷新不重播。系统关闭动画时直接呈现，页面隐藏或移除时结束尚未完成的过渡，不额外创建截图层或逐行动画。
- **应用一直留在后台，第二天打开漏查教务变化。** 每天进入前台或前台跨日时补查当前学期，同一窗口当天不重复启动；已完成或忽略的结果继续按持久化检查日期跳过。两类扫描核对新增、取消及修改，课程摘要包含教师；比对跨过午夜时丢弃旧日期提示，完成旧轮后再检查当天。扫描只读，确认更新后才写入课表和考试。
- **一打开要等课表。** 以前首屏容易等网络请求。现在 `TimetableApplication` 启动时调用 `TimetablePage.prewarm()`，并行预读 SQLite；先画本地课表，再把教务比对放到后台。`ColdStartScheduleCheck` 只读远端安排，与本地教务课程对照，有变化才弹提示，不会偷偷改课或改动“最近刷新”。
- **教务信息变化接连弹出多个窗口。** [`StartupChangeBatch`](app/src/main/java/cn/wyu/timetable/sync/StartupChanges.kt) 汇总课表、已知各学期考试、成绩、体测和学分的每日比对，全部结束后交付一次；失败、无变化或当天已检查的来源不阻塞其他结果。各类新增、移除与修改在 [`StartupChangesDialog`](app/src/main/java/cn/wyu/timetable/ui/StartupChangesDialog.kt) 内分区阅读，统一更新或忽略，每区最多预览 12 项。同学期课表更新重新获取考试，避免写入较早的考试快照；成绩、体测和学分提交前核对账号与缓存版本，已被其他刷新更新时拒绝旧快照，失败保留本地数据。
- **整学期同步慢，课程详情又不全。** `AcademicApiClient.fetchSemesterBulk()` 批量取课表；`SyncEngine` 先落库展示基本安排，再从上课任务补重修状态，并结合培养方案、成绩信息尽量补齐课程大类和考核方式。接口没给出的字段不会凭空补。`SyncMerger` 留住手动加课、编辑和删除记录，同步时不把这些操作冲掉；课表内容无变化时也避免多余的列表刷新。
- **教务课表的周日被显示到晚一周。** 教务系统的周日期可能从上一个周日开始，应用仍按周一到周日展示。`PortalCourseExpansion` 依据接口日期表换算实际日期和展示周次，同步与启动对照共用这套规则；原始周次继续作为同步标识。刷新可原位修正旧的自动导入记录，保留手动编辑、删除和自建课程。学期首个周日只保留为该日的一次课程，不当作每周重复课程。
- **切换冲突课，别的课也换颜色。** 冲突选择交给 `SemesterConflictProjection` 和 `TimetableRepository` 管，`CourseColorSlots.assign()` 保留已分配的颜色，新出现的课程再找空槽。这样换掉冲突位置的一门课，不会让周围卡片一起重新上色。
- **临时加的课或已经在上的课，提醒没跟上。** `TimetableRepository.completeManualSchedule()` 为手动课补齐日期和时间；`MainActivity.scheduleLiveRefresh()` 把实时通知刷新放到独立队列，`LiveTickReceiver` 在课程时间边界重新检查。课中通知被划掉后，`LiveDismissReceiver` 会短暂静默并尝试恢复；再次划掉则尊重本节课的选择，不强行反复弹出。
- **上课、下课和考试倒计时互相覆盖。** 所有处于显示窗口的倒计时分别发布，同一课程在开课时切换为下课倒计时，期间可与其他课程、考试和更新下载通知并存。每条通知使用独立的数字 ID 与会话标识，下课或到期时只按对应系统通知键撤销，不再在常规刷新中发送共享 ID 的兜底清理；重建窗口也不复用旧超时对应的编号。每条通知独立保存显示窗口和隐藏状态，同一时刻开始的不同事项也互不影响；统一按全部倒计时的最早时间边界调度。设置页显示当前课程与考试胶囊的数量，状态栏或厂商岛能展示多少条仍由系统决定。
- **胶囊卡片只有进度条，没有数字倒计时。** 课程与考试通知正文优先显示“距离上课/下课/考试 HH:mm:ss”；系统 Chronometer 的绝对目标和倒计时开关继续保留，不用静态短摘要覆盖系统自动计时。系统样式没有画出计时器时，正文仍可看到剩余时间，地点和课程时间跟在后面。
- **数字倒计时每隔约五六秒才刷新。** `LiveCountdownTicker` 用独立线程对齐整秒，避免系统闹钟的最小提前量；同一显示秒的重复通知投递会合并。`LiveCountdownService` 在实际显示期间复用一条现有倒计时通知维持后台执行，不添加额外通知，最后一条隐藏或到期后停止。各倒计时仍有独立的数字通知 ID 与会话标识；闹钟仅处理时间边界和低频恢复，30 秒的恢复检查不使用空闲唤醒配额。Android 16 按绝对窗口主动清理，避免系统共享 TTL 队列中旧到期广播误撤销其他通知。系统强制停止或深度休眠仍可能限制应用执行，原生 Chronometer 继续按绝对目标计时。
- **上课倒计时缺失或提前消失。** 每次显示窗口使用独立的系统通知键与删除回调，进度刷新保持原键和绝对截止时间；切换课程、上下课阶段或修改显示时长后，旧超时不能撤销新窗口，旧删除回调也不会把当前课程误记为已划掉。刷新、撤销与回调串行处理，过期回调不记录静默；升级时清理无法归属具体事项的旧版时间戳隐藏记录，新版按事项保存的手动隐藏仍会保留。进入前台和前台每分钟均补查当前倒计时，设置页在发布后刷新实际通知状态。
- **Android 16 有实时通知能力，却只收到普通通知。** `LiveUpdatePlatform` 按实际接口和系统资格检查适配初版及后续提升规则，不再仅用 16.1 的请求方法判断支持情况。普通倒计时使用系统文字和进度条布局；设置页会区分通知总开关与渠道关闭。Debug 版的“系统通知”和“胶囊提示”均提供“测试”按钮，正式版不创建这两个入口，也不发送测试通知。厂商原子岛、超级岛仍取决于系统支持及厂商准入。
- **改完课程，桌面组件还是旧内容。** 数据变化经 `MainActivity.scheduleDataRefresh()` 分发给课表、提醒和组件；组件由 `WidgetUpdater.updateAll()` 统一刷新，避免只更新应用内卡片。
- **桌面组件切回用过的深浅模式后停在旧样式。** 两个组件每轮刷新共用一份主题和数据快照。Android 12 起将外框与列表一次提交，避免桌面的旧服务连接、行缓存分别恢复旧主题；Android 8–11 每次刷新创建独立的列表连接，并携带不可变的数据与主题。指定深浅色既有完整布局默认值，也会明确重设背景和文字，桌面在原有视图上重放更新时同样能切换。“跟随系统”保留日夜资源，应用进程收到系统主题变化后补刷已有组件。
- **后台跨天回来，课表仍标注昨天，组件也没变。** 返回前台时核对上海日期，前台监听日期和时间变化，重新计算课表当天高亮、教学周与“本周”按钮状态，保留正在浏览的周次；隔日的首屏预读快照不再复用。组件添加和更新时安排次日刷新，跨日广播在后台完成写入并续约下一次刷新，系统定期更新作为兜底；回到应用时也补刷组件。
- **状态栏设置了透明，设置页顶部仍是一块实色。** 移除应用自行绘制的顶部不透明层，设置页滚动视口延伸到系统栏后方，把首屏安全距离放进正文；固定的课表、日程标题仍避开状态栏和挖孔，输入框获得焦点时也避让系统栏。应用窗口与弹窗统一使用透明系统栏，状态栏图标跟随应用深浅模式。
- **打开页面和切换日期时不够顺滑。** 启动先预读首屏课表，课表首屏完成后再准备日程；标签页保留已挂载的页面及玻璃渲染器，隐藏页暂停计时和采样。玻璃参数集中到每帧绘制前更新，复用圆角路径及课程文字排版，去除效果节点外重复的纹理缓存层，保留完整实时折射、色散、模糊和液滴动效。日程切换复用相邻页面，数据变化在滑动结束后统一重绘；设置和学期统计也合并了重复的本地读取。全部刷新时，培养方案响应在同一轮同步中复用，但每个学期仍单独解析。
- **日程切换状态时突然跳到另一个区域。** 未开始、进行中、已结束之间的变化共用列表过渡，日程保持原尺寸平移，分区背景同步伸展或收拢，时间文字颜色平滑切换。课程、考试和自建日程使用相同动效；切换日期、隐藏页面或关闭系统动画时直接完成状态更新。
- **弹窗留白不均，填写后才突然出现滚动。** 短正文的前后间距保持一致，固定高度弹窗中的短结果垂直居中；日历、时间等固定内容统一与标题和按钮的间距，月历按实际周数均分固定网格，不保留空白周行。课程、日程和标签表单在打开时就保留实际滚动距离，错误提示或展开内容只改变正文，不再挤高弹窗。滚动正文两端使用相同安全留白，最后一项可完整滑入清晰区。
- **固定内容也被挤成可滚动。** 弹窗正文使用扣除标题和按钮后的全部可用高度，不再额外套用屏幕比例限制；“课程”详情将教师与地点、课序号与课程大类并排显示，按信息的自然高度展开，普通字号和大字号均优先完整展示。短正文关闭边缘拉伸，极长字段或小屏确实放不下时才滚动，避免截断内容。
- **弹窗容易因误触丢失输入。** 所有带“取消”的项目玻璃弹窗均禁止点击外部或按返回键关闭，需点击弹窗内的明确操作按钮。
- **弹窗上下遮罩偏高、初始内容离遮罩太远。** 两端向正文内延伸的模糊过渡为 16dp，上下镜像等高，铺满面板并贴合外侧圆角，正文中段不增加左右遮罩。正文两端留白为 18dp，仅比过渡多留 2dp。固定内容与标题、按钮的间距为 16dp。正文容器允许按钮按压、跟手时进入横向留白，避免两端被裁切；更新日志目录采用至少 48dp 的紧凑版本行，各版本详情使用统一宽高，长日志仅在固定区域内滚动。
- **更新日志越来越长。** 历史版本不再把所有正文堆在同一个弹窗：先展示版本与精确到秒的发布时间，打开后自动读取全部历史版本，无需逐次点击加载；每次请求最多一百条，自动续取后续页，失败可重试且保留已加载内容，关闭窗口后停止续取。单版本详情和新版本提示共用 Markdown，支持标题、强调、列表、引用、代码、链接、图片、表格及任务清单，保留完整正文，不按版本号裁剪开头，也不限制为 600 字；调试版“模拟有更新”同样展示 Markdown。分页缓存过期后使用 ETag 校验，新版本出现时使旧分页缓存失效。
- **离开应用后想看下载进度。** 更新下载通知自动请求系统 Live Update，显示版本、进度条与百分比，状态栏摘要使用下载百分比，不增加应用内开关。下载与课程提醒开关独立；不支持实时通知或系统未允许提升时，继续显示普通进度通知。下载完成或失败后恢复普通结果通知，取消下载时移除通知，应用内进度浮窗继续保留。
- **荣耀 Android 17 的下载实时通知按钮点不动。** 针对 MagicOS 11 同一应用的第二个实时通知渠道未正确绑定授权按钮的问题，下载期间复用课程胶囊渠道；完成和失败结果使用应用更新渠道。
- **更新正在下载，检查更新仍显示“下载更新”。** 检查入口和新版本提示统一读取当前下载状态，已有任务时使用自动消失的短提示显示“正在下载更新”及当前版本、进度，不打开弹窗；底部浮窗继续显示实时进度。检查结果返回和确认下载时再次核对，避免重复提供下载入口；原任务继续，取消或失败后可重新检查并下载。
- **仅告知状态的提醒也需要点确认。** “当前已是最新版本”、检查更新失败、更新日志获取失败或为空、没有已同步学期，以及无法调换课表的原因，统一使用自动消失的短提示。课程冲突、课表和考试安排变化继续使用弹窗；课表和考试安排变化仍可确认后一键刷新。
- **底栏液滴拉到左右两端的通透程度不同。** 玻璃采样使用页面与液滴的完整坐标变换，跟随按压放大、拖动位移、父层缩放和滚动，避免边缘采到错误位置；跨窗口弹窗也沿用同一套变换。静止时沿用原有基础透明度和折射强度。
- **按钮按压时只有小光点，同时整块变亮。** 共用触摸高光采用触点中心最亮、向外连续衰减的宽柔光圈，半径为 96–144dp，让手指遮住中心后周围仍有可见光感；随手指移动并在松开或取消后淡出。按钮底色保持稳定，接入光圈的列表行不再叠加按压水波纹，主题切换也沿用相同反馈。输入框共用光圈，长按后轻微鼓起并跟手回弹；不接管原生手势，保留光标、选字、复制粘贴和滚动。
- **浅色玻璃边框发黑，液态反馈像整块缩放。** “本周”“今天”“＋”使用柔白细边与轻光晕；设置滑条、开关的小液滴以连续银灰外缘、柔和边影和内侧白色高光分层，增强浅色轨道上的完整轮廓，中间保持通透。共用形变采用近似保面积的定向拉伸与横向收缩，拖动时快速跟手，松开后保留动量并耗散回弹；边缘反光跟随受力偏移，折射和色散随速度平滑增强、衰减，减少突然跳变。关闭系统动画时，共用形变和光学惯性直接恢复静态。

- **点击课表卡片查看课程。** “课程”详情从被点击卡片的可见位置展开，关闭时缩回该卡片；坐标跟随课表滚动和分页变换。窗口连同自己的底色、正文和控件整体等比缩放，用裁切连续衔接入口边界，入口卡片保持原位。开合使用保留各方向速度的阻尼弹簧，提前关闭、取消返回后再次拖动都承接当前姿态。Android 14 起系统返回手势可预览收回，取消后回到详情。来源已移出屏幕或数据刷新后消失时使用普通退场，系统关闭动画时直接完成。
- **其他弹窗也跟随触发入口。** 日期、分钟、标签选择及新增、编辑、删除确认从各自按钮或标签展开，关闭后缩回对应入口；周次、学期、调课、更新提示、更新日志也沿用同一套弹簧过渡，课表空白格和星期标题按实际绘制区域定位。异步查询后保留本次操作的来源，嵌套弹窗分别记录各层入口；单行按钮内部文字滚动不影响外框定位，来源已消失时平滑退场。
- **页面与菜单也沿入口收放。** 底栏各页面从对应标签的位置展开，切换时各自缩回入口；系统返回可预览回到课表，取消后继续当前页面，连续切换保留当下位置与速度，缓存页面和表单不重建。页面圆角在铺满屏幕时连续收敛；底栏页面沿对应液滴静止位置的完整轮廓收放，“＋”和圆形入口在首尾短区间从圆形连续过渡为窗口圆角，正文和底色仍是窗口自身。选择菜单先收回，再从仍存在的原入口衔接下一步；裁切区域外不接受隐藏按钮的点击。转场接管入口按压反馈，不再叠加按压高亮或系统窗口动画；遵循系统动画开关和时长倍率，停止后不持续调度动画帧。
- **弹窗打开或正文变化时跳动。** 面板在正常测量阶段确定尺寸，不再挂载后反复改写正文高度；可用窗口变化时重新约束面板，入场目标跟随最终布局。普通开合动画显式更新每帧属性，避免父层输入框保持焦点时子层停在半展开状态。玻璃初始化任务合并，尺寸变化复用着色器和渲染节点，着色器源码只读取一次；布局完成后再采样，首帧先设置来源变换再绘制玻璃。
- **弹窗展开时边缘露空，收回按钮时变成透明块。** 底色、上下遮罩与真实正文共用整块窗口的等比变换和圆角裁切，不再分别拉伸外壳、提前淡出正文；接近入口时才整体淡出完成交接。滚动偏移在正文的局部变换后应用，保证收放时绘制与交互坐标一致。子层玻璃采样实际父窗口，收回时不会穿透到原始页面。
- **多层弹窗开合时遮罩消失，关闭后还留着子窗口。** 弹窗统一记录父子层级，各窗口持续保留相同暗度和模糊，避免跨窗口撤销、交接遮罩，也避免最上层窗口以零模糊覆盖父层效果。顶层负责触摸和辅助功能，下层暂停背景采样。关闭父层时先收回子层，直接关闭或 Activity 销毁时清理全部后代；关闭回调与内部清理分开，页面监听不会覆盖清理。后台课表、考试和冲突提示等当前表单关闭后再按顺序展示。
- **玻璃静止时也持续重绘。** 同一窗口共用绘制前回调，跨窗口分别监听来源变化与面板变化，只在需要时更新采样；移除弹窗每 32 毫秒唤醒页面和面板的定时循环。移动、滚动和材质变化仍按显示帧更新，暗度与模糊跟随面板进度，窗口参数变化按可见精度合并。
- **拖动控件有追赶感。** 按钮、滑块和液滴的受力位移在输入事件中直接更新，松手后按释放速度回弹；停住后再松手不沿用过期惯性，细小到不可见的回弹和光学变化及时收敛。

- **日志阅读窗口。** 更新日志目录和详情不设关闭按钮，使用系统返回或点击窗口外关闭。考试列表已迁入“更多 → 考试”子页面，点击卡片内“日程”按钮进入对应日期。

- **切换标签页时短暂停顿。** 缓存页面隐藏后保留测量与布局，再次显示无需重新布局整棵页面树；隐藏页停止绘制与玻璃采样，日程恢复可见后再恢复计时。返回课表仍在后台核对数据，相同快照不重复设置三页课表、表头和文字布局。收放首帧推进一个显示周期，后续按真实经过时间在个性化设定的时长内完成（默认300毫秒）；目标尺寸变化使用剩余时间，卡帧不延长转场，结束后停止调度；被入口裁切、滚动视口遮住或整层透明的玻璃停止采样，重新露出时使用当前背景。

- **刷新后仍显示旧教师或多个教室。** 整学期接口会把不同周的教师和教室合并成名单；同步与启动比对对这类记录补查相应周的实际排课，按教学班和源周替换合并记录，同一周只请求一次，普通记录继续使用批量接口。分周核对失败时保留本地课表。合并时显式比较教师、地点、节次和起止时间，避免缓存摘要相同而漏写。源日期与本地日期调换仍分开保存，刷新不会改写调换记录。

- **部分手机的右侧按钮比底栏高一行。** 统一按当前窗口宽高、系统栏与挖孔后的安全区域计算底栏和操作列位置；空间较窄时适量横移底栏，避免用固定宽度阈值把按钮整列抬高。底栏、液滴、标签文字和课表／日程按钮共用布局结果，导航方式、窗口大小或布局方向变化后同步调整，左右镜像时一并交换操作列的安全边距。日程按钮增减时按实际操作列高度预留正文底部空间；只有原尺寸控件确实无法同排的极窄分屏才分行避让。

## 构建

需要 JDK 17 和 Android SDK。在 Windows 下从项目根目录运行：

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
```

私有 Release 的下载凭据可通过环境变量 `GITHUB_RELEASE_TOKEN` 或本机 `local.properties` 中的 `githubReleaseToken` 提供；`local.properties` 不纳入版本控制。

Release APK 文件名随版本号变化，规则在 [`app/build.gradle.kts`](app/build.gradle.kts)。当前构建配置使用本机的 debug keystore 签名；覆盖安装时，新旧 APK 的签名必须一致。

## 参考项目

- 液态玻璃效果使用并调整了 [QmDeve/AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView) 的代码，项目内见 [`liquidglass/`](liquidglass/)（MIT）。
- 教务接口的梳理参考 [xyj19/chengfang-edu-api-docs](https://github.com/xyj19/chengfang-edu-api-docs)，这是社区整理的非官方文档。
- Markdown 原生富文本使用 [Markwon](https://github.com/noties/Markwon)。
