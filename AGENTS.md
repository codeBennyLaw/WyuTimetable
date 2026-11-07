# 项目约定

- 开始工作先阅读 [VERSION_POLICY.md](VERSION_POLICY.md)，commit、PR、Release 均按其版本分级与文案规则撰写。
- 使用中文 commit，按独立修改分步提交；完成每步时向用户说明提交内容。
- 当前补丁版本的工作以“修复／优化”表述；PR、Release 只写实际变化，不写未改变的功能、构建与测试报告。
- Release 面向应用用户独立提炼，言简意赅，不照抄 PR，不展开实现细节；通常一两句或 1～3 条短说明。
- 按 README 从仓库根目录完成构建：`gradlew.bat clean test assembleDebug assembleRelease`，使用 JDK 17 与 Android SDK。
- 不读取或输出凭据，不将 `gradle.properties`、私有数据库、Cookie、签名密码或令牌加入提交。
- 日期调换独立于教务来源数据；同步和扫描修改必须保留日期调换及本地编辑的现有语义。
