package com.xicheng.bt;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.libtorrent4j.SessionManager;
import org.libtorrent4j.swig.torrent_flags_t;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SessionManager session;
    private EditText magnetInput;
    private TextView status;
    private TextView tasks;
    private int taskCount = 0;
    private boolean engineReady = false;

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView text(String value, int size, int color) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        return v;
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(13, 25, 45));
        getWindow().setNavigationBarColor(Color.rgb(13, 25, 45));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(28), dp(20), dp(20));
        page.setBackgroundColor(Color.rgb(245, 247, 251));

        TextView title = text("BT 下载助手", 27, Color.rgb(20, 35, 60));
        title.setTypeface(null, Typeface.BOLD);
        page.addView(title);

        TextView subtitle = text("Android 磁力链接下载", 14, Color.rgb(100, 115, 135));
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(6);
        page.addView(subtitle, subParams);

        TextView section = text("添加下载任务", 18, Color.rgb(25, 45, 75));
        section.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams sectionParams = new LinearLayout.LayoutParams(-1, -2);
        sectionParams.topMargin = dp(28);
        page.addView(section, sectionParams);

        magnetInput = new EditText(this);
        magnetInput.setHint("粘贴 magnet:?xt=urn:btih:...");
        magnetInput.setTextSize(14);
        magnetInput.setMinLines(3);
        magnetInput.setGravity(Gravity.TOP | Gravity.START);
        magnetInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        magnetInput.setBackgroundColor(Color.WHITE);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, -2);
        inputParams.topMargin = dp(12);
        page.addView(magnetInput, inputParams);

        Button add = new Button(this);
        add.setText("添加并开始下载");
        add.setTextColor(Color.WHITE);
        add.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(35, 105, 220)));
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(52));
        buttonParams.topMargin = dp(12);
        page.addView(add, buttonParams);

        TextView taskTitle = text("下载任务", 18, Color.rgb(25, 45, 75));
        taskTitle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams taskTitleParams = new LinearLayout.LayoutParams(-1, -2);
        taskTitleParams.topMargin = dp(26);
        page.addView(taskTitle, taskTitleParams);

        tasks = text("暂无任务", 14, Color.rgb(90, 105, 125));
        LinearLayout.LayoutParams tasksParams = new LinearLayout.LayoutParams(-1, -2);
        tasksParams.topMargin = dp(12);
        page.addView(tasks, tasksParams);

        status = text("正在启动 BT 引擎…", 13, Color.rgb(80, 100, 125));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(22);
        page.addView(status, statusParams);

        TextView note = text("提示：请仅下载你有权获取和分享的内容。首次连接可能需要等待 DHT 和节点发现。", 12, Color.rgb(125, 135, 150));
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(-1, -2);
        noteParams.topMargin = dp(18);
        page.addView(note, noteParams);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        setContentView(scroll);

        add.setOnClickListener(v -> addMagnet());
        startEngine();
    }

    private void startEngine() {
        worker.execute(() -> {
            try {
                session = new SessionManager();
                session.start();
                runOnUiThread(() -> {
                    engineReady = true;
                    status.setText("BT 引擎已启动，可以添加磁力链接。");
                });
            } catch (Throwable e) {
                runOnUiThread(() -> status.setText("引擎启动失败：" + e.getMessage()));
            }
        });
    }

    private void addMagnet() {
        String magnet = magnetInput.getText().toString().trim();
        if (!magnet.startsWith("magnet:?")) {
            Toast.makeText(this, "请粘贴有效的 magnet 磁力链接", Toast.LENGTH_LONG).show();
            return;
        }
        if (!engineReady) {
            Toast.makeText(this, "BT 引擎仍在启动，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        final int number = ++taskCount;
        magnetInput.setText("");
        tasks.setText("任务 " + number + "：正在提交到 BT 引擎…");
        worker.execute(() -> {
            try {
                File directory = new File(getExternalFilesDir(null), "BTDownloads");
                if (!directory.exists() && !directory.mkdirs()) {
                    throw new IllegalStateException("无法创建下载目录");
                }
                session.download(magnet, directory, new torrent_flags_t());
                runOnUiThread(() -> {
                    tasks.append("\n\n任务 " + number + "：已加入下载队列");
                    status.setText("保存位置：" + directory.getAbsolutePath()
                            + "\n下载速度：" + (session.downloadRate() / 1024) + " KB/s");
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    tasks.append("\n\n任务 " + number + "：添加失败");
                    status.setText("添加失败：" + e.getMessage());
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        worker.execute(() -> {
            if (session != null) session.stop();
        });
        worker.shutdown();
    }
}
