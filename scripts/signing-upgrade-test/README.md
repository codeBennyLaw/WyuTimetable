# 正式包覆盖升级验证

本探针只使用 Android 平台 API，能够加载到已压缩的历史正式包中，不依赖应用内部类名或 Kotlin 测试运行库。

1. 在仓库根目录完成 `assembleRelease`，并配置主 README 中的新、旧签名环境变量，以及 `JAVA_HOME`、`ANDROID_HOME`。
2. 将公开 Release 的原始安装包存入同一目录，依次命名为 `5.3.5.apk`、`5.3.6.apk`、`5.3.7.apk`。
3. 在专门用于测试的模拟器上运行以下命令。每个场景开始前会卸载模拟器中的目标应用以建立独立基线；写入模拟数据后，升级步骤仅执行覆盖安装。

```powershell
python scripts/verify-signing-upgrade.py --serial emulator-5592 --baseline-dir .verification/538-upgrade
```

测试验证数据库设置、日期调换、本地日程和私有文件在升级后仍存在，并检查新旧签名继承顺序。最后确认没有轮换证明的旧签名包被系统拒绝。结果保存在 `.verification/signing-upgrade/`，不会进入 Git。

本探针面向 Android 9 及以上的标准迁移包。Android 8 的两个 APK 分别由构建任务检查 API 26、27 的签名兼容性；设备安装行为需另行验证。
