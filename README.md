# 五邑课表（WyuTimetable）

Kotlin 原生 Android 课表应用：设置页内输入学号密码登录五邑大学教务系统（CAS 主、乘方 `/new/login` 备），同步本学期课表，液态玻璃双页界面，SQLite 本地存储，桌面组件与上课提醒。

## 功能

- 底部玻璃长条切换「课表 / 设置」两页，默认课表页。液滴可横向跟手拖动，按压膨胀、速度驱动形变与弹簧吸附；本周和设置按钮支持方向拉扯与触点微光，普通滑动不阻碍设置页滚动。
- 课表页：学期切换、周次记忆（上次退出时的周）、当前周标题与日期区间、非本周时右下圆形按钮回本周、本周时当天列头高亮；点空白格新增课程、点课程卡编辑/删除（手动课程与用户修改在同步时保留）。
- 周切换动画：左右滑动时相邻两周同时可见，一周滑出一周滑入，松手后按速度/位移吸附并继续播完动画，动画结束才换数据（所以看不到跳变）。
- 设置页：登录卡（验证码人工输入）、学期卡列表（单独刷新/切换、全部刷新串行队列与结果汇总）、提醒卡（10–60 分钟提前量）、胶囊提示卡（“开启上课提示”“开启下课提示”两个独立开关）、外观卡（浅色/深色/跟随系统）、数据卡。课程门数从本地未删除课程名称归一化去重，包含手动及已编辑课程，不使用接口计数或教学班数量。
- 过渡：冲突卡片切换采用 300ms 局部交叉淡化；回本周采用 330ms 目标周滑入，多周跨度只播放一次过渡。
- 登录：`authserver.wyu.edu.cn` CAS（AES-128-CBC，salt 取自登录页）→ 302 → `jxgl.wyu.edu.cn/new/ssoLogin?ticket=`；失败回退乘方 `/new/login`（AES-ECB，key=验证码×4）。密码以 Android Keystore(AES/GCM) 加密落库，会话过期静默重登。
- 同步：`week.page` 建会话 → `getCalendarWeekDatas` 带 `zc=''`（教务自己「全部」周次）**一次取整学期**，每行自带 `zc` 周次表 / `ps,pe` 起止节 / `xq` 星期，本地展开成每周一行落盘；周日期由第 1 周推算。同步时优先当前学期并复用日期基准计算课程日期，避免逐条查询数据库；启动时先显示本地课表，再启动组件与提醒计算，冲突检测只比较同周课程。WAF 冷却 300s；override 规则保留 edited/deleted/manual。
- 课表网格十节逐行编号 1–10（左列不合并，每行带起始时间）；课程按接口真实节次跨度占行，两节之间以成对分隔线辅助阅读，整周不用滚动；课程卡片支持“重修”标记。
- 课程编辑：课程弹窗优先从同学期培养方案读取课程大类和考核方式，按教务课程代码匹配；已登记的成绩行按课程任务号补充元数据和明确的重修标记。未登记成绩的课程无法仅凭培养方案判断是否重修，选课期外已选课程接口可能返回 500，此时不会猜测或把缺失当作「确定非重修」；编辑时保留原教学周和日期，不显示周次及日期输入。
- 冲突课程：整学期检测重叠安排，同步后提示；卡片右下角 `↻` 切换，按学期保存偏好，跨周、重启仍生效。当前周没有偏好的课程时自动显示可用课程，不删除原始记录；提醒和组件使用同一选择。
- 提醒：上课提示在课前 10–60 分钟出现，通知标题显示课程名称、内容优先显示地点及时间；展开后显示课程、完整地点、倒计时和单条进度条；下课提示在课程进行中显示当前课程、地点、距离下课倒计时和实时进度条。开机/时区/时间变化以及自链式闹钟会自动刷新，无需打开 App；未获精确闹钟权限时采用系统允许的降级调度。
- 灵动岛/胶囊兼容性：课程倒计时使用持续通知；Android 15 及以下的展开视图仅显示一个图标（系统通知图标）与一条进度条；荣耀 MagicOS、OPPO ColorOS、小米 HyperOS 的厂商胶囊接口尚未接入；在荣耀设备上目前只能确认通知栏的标准通知，不能承诺上岛。Android 16 仅通过公开的 Promoted Ongoing API 请求状态栏显示（不再附加无官方依据的 ROM extra），使用系统标准布局，仍须在目标设备上验收。应用不依赖私有 SDK 或签名权限，未被提升时保留标准持续通知。
- 教务接口验证（2026-09-29，已脱敏）：CAS 登录和 `/new/welcome.page?ui=new` 正常；课表学期行含 `kcdm` / `kcrwdm`；培养方案课程含 `kcdm` / `xnxqdm1` / `kcdlmc` / `khfsmc`，可按学期及课程代码补全。成绩接口只登记当时有成绩的课程，不能覆盖所有在上课程；`/new/student/xsxk/xklx/02/yxkc` 在本次测试返回 HTTP 500。登录与刷新都走同一套同步代码。抓包接口来自社区整理的 `xyj19/chengfang-edu-api-docs`，非学校公开承诺的稳定 API，教务改版需重新核实。测试账号和凭据不得写入仓库。
- 厂商上岛验收：荣耀 MagicOS、OPPO ColorOS、小米 HyperOS 的胶囊/流体云/超级岛均需以各自官方开发者平台的能力开放与真机准入为准。本仓库尚无厂商 SDK、授权或通过验收的包名/签名；标准通知只证明通知栏可见，不能据此关闭厂商胶囊问题。
  - 荣耀：官方 [YOYO 全局触达配置指南](https://developer.honor.com/cn/doc/guides/101455) 要求创建场景、上传胶囊/展开态高保真稿、测试录屏并申请接入审核；其 [业务介绍](https://developer.honor.com/cn/doc/guides/101452) 列举生活服务及出行场景，课程提醒是否被接受须由平台审核。
  - 小米：官方 [小米超级岛接入流程](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2132) 要求在架应用、应用证书指纹、场景预审/正式审核、设备白名单调试及上线验证；本地客户端实现也要开通超级岛服务。
  - OPPO：官方 [开发文档中心](https://open.oppomobile.com/documentation/page/search?keyword=%E6%B5%81%E4%BD%93%E4%BA%91) 列有 Seedling SupportSDK 2.0 的流体云能力与 ColorOS 14+ 版本要求。当前项目尚未引入 Seedling SDK / 建立流体云场景，也没有可验证的接入审批，不能把普通通知冒充流体云。
- 桌面组件：本周课表（按星期分组列表）、今明两日未上课程；同步/增删改/午夜刷新。`RemoteViews` 不支持直接承载 `LiquidGlassView`，因此组件使用同一套液态玻璃颜色、圆角、描边和半透明材质回退，API 33+ 主界面仍使用库的真实折射效果。
- 液态玻璃：vendored `:liquidglass` 模块（MIT，源自 AndroidLiquidGlassView），API 33+ 渲染，26–32 回退圆角半透明面。

## 构建产物

运行 `./gradlew.bat clean test assembleDebug assembleRelease`，原始产物位于 `app/build/outputs/apk/{debug,release}/`。

release 由 `app/build.gradle.kts` 的 `signingConfigs.shared` 用 debug keystore 签名（本机只手动安装，同证书才能覆盖升级），因此 `assembleRelease` 直接产出**已签名**的 `app-release.apk`，不会再有 `app-release-unsigned.apk` 被误装（那会报 `INSTALL_PARSE_FAILED_NO_CERTIFICATES`）。

## 结构

- `app/src/main/java/cn/wyu/timetable/`
  - `net/` HttpEngine（白名单/节流/WAF）、CookieJar、TimetableParser、WeekMath、SemesterDiscovery、CasAuthClient、ChengfangAuthClient
  - `data/` TimetableDb(SQLite)、TimetableRepository、AccountRepository、PrefsRepository、LegacyMigrator
  - `auth/` CasCrypto、PasswordVault、SessionManager
  - `sync/` CourseKeys、SyncMerger、SyncEngine
  - `ui/` Glass、BottomPillBar、TimetablePage、SettingsPage、CourseEditDialog
  - `reminder/` LiveNotificationManager、LiveTickReceiver
  - `widget/` WidgetData、Provider/Service、WidgetUpdater
- `liquidglass/` vendored 玻璃库模块。
- 图标源文件：`app/icons/wyu_favicon.ico`（`tools/make_icons.py` 重新生成 mipmap）。

## 构建

```powershell
./gradlew.bat clean test assembleDebug assembleRelease
```

Release APK：`app/build/outputs/apk/release/app-release.apk`（已签名）。
Debug APK：`app/build/outputs/apk/debug/app-debug.apk`。

## 说明

- 接口为非官方私有协议，可能随教务系统升级变化；401/-401 触发重新登录，403/429 不重试并冷却。
- 不上传任何课表/凭据到第三方；Cookie 与密码密文仅存本机 SQLite/Keystore。

> 开发构建目录和设备验证截图、日志已从 Git 索引移除，文件仍留在本机；见 `.gitignore`。
