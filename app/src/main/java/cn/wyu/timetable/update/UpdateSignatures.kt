package cn.wyu.timetable.update

/** history 必须来自 PackageManager 已验证的 APK，不能用发行接口声明的证书代替。 */
internal object UpdateSignatures {
    fun <T> accepts(installed: Set<T>, candidate: Set<T>, history: List<T>?): Boolean {
        if (installed.isEmpty() || candidate.isEmpty()) return false
        if (installed == candidate) return true
        return installed.size == 1 && candidate.size == 1 && history != null &&
            history.lastOrNull() == candidate.single() && installed.single() in history
    }
}
