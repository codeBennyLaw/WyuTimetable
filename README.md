# 五邑课表

面向五邑大学学生的 Android 教务客户端，集中查看课表、考试、成绩、体测和创新学分。同步后的数据保存在本机，支持离线查看，并提供课程编辑、个人日程、系统提醒和桌面组件。

支持 **Android 8.0（API 26）及以上版本**。

[下载最新版本](https://github.com/codeBennyLaw/WyuTimetable/releases/latest) · [Gitee 下载](https://gitee.com/BennyLaw/WyuTimetable/releases) · [版本记录](https://github.com/codeBennyLaw/WyuTimetable/releases) · [反馈问题](https://github.com/codeBennyLaw/WyuTimetable/issues)

## 功能特性

- **课表管理**：同步学期课表、切换周次、查看课程详情，支持本地编辑、课程冲突处理和日期调换。
- **考试与成绩**：集中查看考试安排和成绩，支持学期筛选、内容检索与本地分数编辑。
- **体测与学分**：查看体测历史、毕业折算分、创新学分及累计学分。
- **个人日程**：将课程、考试和自建事项放在同一时间线中，查看状态与倒计时。
- **提醒与组件**：提供课程和考试提醒、Live Update 实时通知，以及周课表和近期日程桌面组件。
- **外观设置**：支持深浅主题、字号调整、动画速度设置和液态玻璃效果；具体渲染效果随系统能力而定。
- **应用更新**：支持检查更新、下载安装包和查看 Markdown 更新日志。

## 安装与使用

1. 前往 [GitHub Releases](https://github.com/codeBennyLaw/WyuTimetable/releases/latest) 或 [Gitee Releases](https://gitee.com/BennyLaw/WyuTimetable/releases) 下载 APK，并在 Android 设备上安装。
2. 打开应用，在「设置」中登录教务账号，同步所需学期的课表及教务记录。
3. 在「课表」中按周查看课程，在「更多」中查看日程、考试、成绩、体测和学分。
4. 如需课程和考试提醒，在设置中开启相应选项，并按系统提示授予通知及闹钟权限；桌面组件可从系统桌面添加。

首次登录与同步需要联网。已同步的数据可离线查看，教务数据的可用性取决于学校服务。应用直接连接教务系统，无需单独部署业务服务器。

## 技术栈

| 部分 | 技术 |
| --- | --- |
| 开发语言 | Kotlin，渲染模块使用 Java |
| 界面 | Android View、自定义 Canvas、AppCompat、Material Components |
| 本地存储 | SQLiteOpenHelper、SharedPreferences |
| 网络与解析 | HttpURLConnection、org.json、jsoup |
| 动画与渲染 | Android 属性动画、AndroidX DynamicAnimation、RuntimeShader / AGSL |
| Markdown | Markwon |
| 构建与测试 | Gradle Kotlin DSL、JUnit、AndroidJUnitRunner |

## 本地构建

### 环境要求

- JDK 17。
- Android SDK Platform 36 和 Build Tools 35.0.1。
- 使用仓库自带的 Gradle Wrapper。

克隆仓库后，在 Android Studio 中打开项目根目录，配置 Android SDK 路径并完成 Gradle 同步。也可通过 `ANDROID_HOME` 或本机 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。

首次构建前，将不含凭据的 Gradle 配置示例复制为本机配置：

```powershell
Copy-Item .\gradle.properties.example .\gradle.properties
```

`gradle.properties` 和 `local.properties` 仅在本机使用，不纳入版本控制。公开 Release 的访问无需配置令牌。

### 开发构建

在项目根目录运行：

```powershell
.\gradlew.bat test assembleDebug
```

Debug APK 输出到 `app/build/outputs/apk/debug/`。

### 完整构建

Release 打包前需配置四项 `WYUTIMETABLE_RELEASE_*` 签名环境变量，且签名证书须与项目配置匹配，具体见[构建与发行配置](docs/development.md#构建与发行配置)。

```powershell
.\gradlew.bat clean test assembleDebug assembleRelease
.\gradlew.bat :app:lintDebug
```

APK 输出到 `app/build/outputs/apk/`。macOS / Linux 下将 `.\gradlew.bat` 替换为 `./gradlew`。

## 项目结构

```text
WyuTimetable/
├── app/                       # Android 应用
│   └── src/
│       ├── main/java/cn/wyu/timetable/
│       │   ├── auth/          # 登录与会话管理
│       │   ├── net/           # 教务请求与解析
│       │   ├── sync/          # 同步与变更合并
│       │   ├── data/          # 本地存储与数据处理
│       │   ├── ui/            # 页面与交互
│       │   ├── reminder/      # 系统提醒与实时通知
│       │   ├── widget/        # 桌面组件
│       │   └── update/        # 应用更新
│       ├── test/              # 单元测试
│       └── androidTest/       # 设备测试
├── liquidglass/               # 液态玻璃渲染模块
├── docs/                      # 开发、数据库与接口文档
└── gradle/                    # Gradle Wrapper
```

教务数据经网络层获取、同步层合并后写入 SQLite；课表、日程、提醒和组件读取本地数据。日期调换独立保存在 SharedPreferences 中，展示时应用日期映射。

## 项目文档

- [开发指南](docs/development.md)：模块职责、功能源码索引、构建与发行配置。
- [数据库结构](docs/database.md)：当前数据库版本、9 张业务表、主键、约束与完整建表 SQL。
- [教务接口参考](docs/api/chengfang-edu-api-docs/README.md)：项目内保留的非官方接口文档。
- [答辩手册](docs/答辩.md)：项目讲解、源码速查与演示参考。

## 反馈与贡献

欢迎通过 [Issues](https://github.com/codeBennyLaw/WyuTimetable/issues) 反馈问题或提出建议。报告问题时，请说明应用版本、Android 版本、设备型号、复现步骤和预期表现；截图与日志请隐去个人信息。

提交 Pull Request 时，请围绕一个明确的问题组织修改，使用中文提交说明，并交代实际变化与验证情况。涉及同步或存储的修改，请检查离线读取、本地编辑和日期调换的行为。

## 致谢

- [AndroidLiquidGlassView](https://github.com/QmDeve/AndroidLiquidGlassView)：液态玻璃渲染，项目内保留原 MIT 许可证声明。
- [chengfang-edu-api-docs](https://github.com/xyj19/chengfang-edu-api-docs)：教务接口参考，项目内附有 [MIT 许可证](docs/api/chengfang-edu-api-docs/LICENSE)。
- [Markwon](https://github.com/noties/Markwon)：Markdown 渲染。
- [jsoup](https://github.com/jhy/jsoup)：HTML 解析。
