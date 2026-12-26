package cn.wyu.timetable.migrationprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Bundle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/** 独立于应用及测试库的正式包迁移探针。仅在专用模拟器运行。 */
public final class MigrationProbe extends Instrumentation {
    private Bundle arguments;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        this.arguments = arguments;
        start();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            String origin = arguments.getString("fixture-origin");
            require(origin != null, "必须明确指定模拟数据来源版本");
            Context context = getTargetContext();
            File marker = new File(context.getFilesDir(), "signing-upgrade-marker.txt");
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(
                    context.getDatabasePath("wyu_timetable.db").getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
                if ("seed".equals(arguments.getString("action"))) {
                    db.execSQL("INSERT OR REPLACE INTO app_prefs(key,value) VALUES('signingUpgradeMarker',?)", new Object[]{origin});
                    db.execSQL("INSERT OR REPLACE INTO week_dates(owner,semester,week,day,date) VALUES('signing-upgrade','209901',1,1,'2099-01-05')");
                    db.execSQL("INSERT INTO agenda_tasks(title,date,start_time,end_time,notes) VALUES(?,'2099-01-05','10:00','11:00','本地模拟日程')",
                        new Object[]{"签名迁移-" + origin});
                    Files.write(marker.toPath(), origin.getBytes(StandardCharsets.UTF_8));
                } else {
                    require("verify".equals(arguments.getString("action")), "未知探针操作");
                    require(origin.equals(new String(Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8)), "本地文件丢失");
                    try (Cursor c = db.rawQuery("SELECT value FROM app_prefs WHERE key='signingUpgradeMarker'", null)) {
                        require(c.moveToFirst() && origin.equals(c.getString(0)), "设置未保留");
                    }
                    try (Cursor c = db.rawQuery("SELECT date FROM week_dates WHERE owner='signing-upgrade' AND semester='209901' AND week=1 AND day=1", null)) {
                        require(c.moveToFirst() && "2099-01-05".equals(c.getString(0)), "日期调换未保留");
                    }
                    try (Cursor c = db.rawQuery("SELECT notes FROM agenda_tasks WHERE title=?", new String[]{"签名迁移-" + origin})) {
                        require(c.getCount() == 1 && c.moveToFirst() && "本地模拟日程".equals(c.getString(0)), "日程未保留");
                    }
                    PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(),
                        Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
                    require("5.3.8".equals(info.versionName), "目标版本不正确");
                    if (Build.VERSION.SDK_INT >= 28) {
                        Signature[] history = info.signingInfo.getSigningCertificateHistory();
                        String[] expected = {"cfe0220257b4e3b197dc0833e004e92460245ba9e45b8d1bc92cc54d42f5c411",
                            "e23040cadbccb360b467113f3154134d0443339a86121c57c1b5f17ab410494e"};
                        require(history != null && history.length == expected.length, "缺少签名继承历史");
                        for (int i = 0; i < history.length; i++) {
                            byte[] hash = MessageDigest.getInstance("SHA-256").digest(history[i].toByteArray());
                            StringBuilder hex = new StringBuilder();
                            for (byte b : hash) hex.append(String.format("%02x", b & 255));
                            require(expected[i].equals(hex.toString()), "签名继承顺序不符");
                        }
                    }
                }
            }
            result.putString("result", "OK");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("result", "FAILED");
            result.putString("failure", error.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
