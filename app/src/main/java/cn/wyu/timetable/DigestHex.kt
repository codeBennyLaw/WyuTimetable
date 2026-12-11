package cn.wyu.timetable

/** 教务数据标识与旧库一致，统一使用无分隔符的小写十六进制。 */
@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.toDigestHex(): String = toHexString()
