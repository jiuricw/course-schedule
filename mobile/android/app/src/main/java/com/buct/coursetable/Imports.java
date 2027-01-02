package com.buct.coursetable;

import android.content.Intent;
import android.net.Uri;
import android.widget.LinearLayout;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class Imports {
    static final int PHOTO = 101, JSON = 102, SCHOOL = 103;
    private final Ui ui;
    private final Runnable done;
    Imports(Ui ui, Runnable done) { this.ui = ui; this.done = done; }

    void show(String term) {
        Sheet sheet = new Sheet(ui, "导入课表", "取消", null);
        ui.foot(sheet.body, "保存到「" + term + "」");
        LinearLayout group = ui.group(sheet.body, "");
        ui.row(group, R.drawable.ic_school, "学校教务系统", "登录学校官网，打开个人课表后识别", v -> {
            sheet.dismiss();
            ui.a.startActivityForResult(new Intent(ui.a, LoginActivity.class), SCHOOL);
        });
        ui.row(group, R.drawable.ic_photo, "课表图片", "在手机上框选并识别", v -> {
            sheet.dismiss();
            pick(PHOTO, "image/*");
        });
        ui.row(group, R.drawable.ic_doc, "选择 JSON 文件", "", v -> {
            sheet.dismiss();
            pick(JSON, "*/*");
        });
        ui.row(ui.group(sheet.body, ""), R.drawable.ic_book, "试用模拟课表", "3 项示例，可先预览", v -> {
            sheet.dismiss();
            json(null);
        });
        ui.foot(sheet.body, "登录由学校处理。预览确认后，课程只保存在手机上。");
        sheet.show();
    }
    private void pick(int request, String type) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type).putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        try { ui.a.startActivityForResult(intent,request); }
        catch (android.content.ActivityNotFoundException missing) { ui.toast("手机没有可用的文件选择器"); }
    }
    void chosen(int request, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) { ui.toast("请选择手机上的文件"); return; }
        if (request == PHOTO) new LocalOcr(ui,done).image(uri);
        if (request == JSON) json(uri);
    }
    private void json(Uri uri) {
        ui.task(() -> {
            try (InputStream in = uri == null ? ui.a.getAssets().open("example.json")
                    : ui.a.getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (bytes.size() + n > 512*1024) return null;
                    bytes.write(buffer,0,n);
                }
                return ImportPreview.parse(new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)));
            } catch (Exception invalid) { return null; }
        }, list -> {
            if (list == null) { ui.toast("文件格式不正确、过大或没有课程，原课表未变"); return; }
            new ImportPreview(ui,list,uri == null ? "模拟课表" : "本地 JSON", "",done).show();
        });
    }
}
