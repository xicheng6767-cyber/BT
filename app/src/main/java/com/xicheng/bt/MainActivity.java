package com.xicheng.bt;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    private BtDownloadService service;
    private boolean bound=false;
    private EditText input;
    private LinearLayout taskList;
    private TextView engineStatus, pathView, totalView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName n, android.os.IBinder b) {
            service=((BtDownloadService.LocalBinder)b).getService(); bound=true; refresh();
        }
        public void onServiceDisconnected(ComponentName n) { bound=false; service=null; }
    };
    private int dp(float n) { return (int)(n*getResources().getDisplayMetrics().density+0.5f); }
    private TextView label(String s,int size,int color) { TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t; }
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(12,25,45));
        LinearLayout root=new LinearLayout(this); root.setOrientation(1); root.setPadding(dp(18),dp(24),dp(18),dp(18)); root.setBackgroundColor(Color.rgb(245,247,251));
        TextView title=label("BT 下载助手",26,Color.rgb(20,35,60)); title.setTypeface(null,Typeface.BOLD); root.addView(title);
        root.addView(label("磁力链接下载 · 任务管理 · 后台运行",13,Color.GRAY));
        input=new EditText(this); input.setHint("粘贴 magnet:?xt=urn:btih:..."); input.setMinLines(2); input.setGravity(Gravity.TOP); input.setTextSize(14); input.setPadding(dp(12),dp(10),dp(12),dp(10));
        LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,-2); ip.topMargin=dp(20); root.addView(input,ip);
        Button add=new Button(this); add.setText("添加并开始下载"); root.addView(add,new LinearLayout.LayoutParams(-1,dp(50)));
        engineStatus=label("正在连接下载引擎…",13,Color.DKGRAY); LinearLayout.LayoutParams ep=new LinearLayout.LayoutParams(-1,-2); ep.topMargin=dp(12); root.addView(engineStatus,ep);
        totalView=label("",13,Color.DKGRAY); root.addView(totalView);
        TextView heading=label("下载任务",19,Color.rgb(25,45,75)); heading.setTypeface(null,Typeface.BOLD); LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,-2); hp.topMargin=dp(20); root.addView(heading,hp);
        ScrollView sc=new ScrollView(this); taskList=new LinearLayout(this); taskList.setOrientation(1); sc.addView(taskList); root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        pathView=label("下载目录：应用专属目录",11,Color.GRAY); root.addView(pathView);
        setContentView(root);
        add.setOnClickListener(v -> {
            String m=input.getText().toString().trim();
            if(!m.startsWith("magnet:?")) { toast("请粘贴有效的 magnet 磁力链接"); return; }
            if(!bound) { toast("下载服务正在启动"); return; }
            add.setEnabled(false);
            service.add(m,err->{ add.setEnabled(true); if(err!=null) toast("添加失败："+err); else { input.setText(""); toast("已加入下载任务"); refresh(); }});
        });
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},7);
        Intent i=new Intent(this,BtDownloadService.class);
        if(Build.VERSION.SDK_INT>=26) startForegroundService(i); else startService(i);
        bindService(i,connection,Context.BIND_AUTO_CREATE);
        handler.post(refreshLoop);
    }
    private final Runnable refreshLoop= new Runnable(){ public void run(){ refresh(); handler.postDelayed(this,1200); }};
    private void refresh() {
        if(!bound || service==null) { engineStatus.setText("下载服务启动中…"); return; }
        engineStatus.setText(service.isReady()?"BT 引擎已启动 · "+service.getNetworkStatus():"正在启动 BT 引擎…");
        pathView.setText("下载目录："+service.getDownloadPath());
        ArrayList<String> rows=service.snapshots();
        taskList.removeAllViews();
        long totalRate=0;
        for(String row:rows) {
            String[] p=row.split("\\|",6); if(p.length<6) continue;
            String hash=p[0], name=p[1]; int percent=parse(p[2]); long rate=parseLong(p[3]); totalRate+=rate; String state=p[5];
            LinearLayout card=new LinearLayout(this); card.setOrientation(1); card.setPadding(dp(12),dp(10),dp(12),dp(10)); card.setBackgroundColor(Color.WHITE);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2); cp.topMargin=dp(8); taskList.addView(card,cp);
            TextView nm=label(name,15,Color.rgb(25,40,65)); nm.setTypeface(null,Typeface.BOLD); card.addView(nm);
            card.addView(label(state+" · "+percent+"% · "+humanRate(rate),12,Color.DKGRAY));
            ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); bar.setMax(100); bar.setProgress(percent); card.addView(bar,new LinearLayout.LayoutParams(-1,dp(7)));
            LinearLayout buttons=new LinearLayout(this); buttons.setOrientation(0);
            Button toggle=new Button(this); toggle.setText("已暂停".equals(state)?"继续":"暂停"); buttons.addView(toggle,new LinearLayout.LayoutParams(0,dp(44),1));
            Button remove=new Button(this); remove.setText("删除任务"); buttons.addView(remove,new LinearLayout.LayoutParams(0,dp(44),1));
            card.addView(buttons);
            toggle.setOnClickListener(v -> service.action(hash,"已暂停".equals(state)?"resume":"pause",e->{if(e!=null)toast(e);refresh();}));
            remove.setOnClickListener(v -> new android.app.AlertDialog.Builder(this).setMessage("删除这个下载任务？已下载文件会保留。").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->service.action(hash,"remove",e->{if(e!=null)toast(e);refresh();})).show());
        }
        totalView.setText("任务："+rows.size()+" · 总下载速度："+humanRate(totalRate));
        if(rows.isEmpty()) { TextView empty=label("暂无任务，粘贴磁力链接开始下载。",13,Color.GRAY); empty.setPadding(0,dp(18),0,dp(18)); taskList.addView(empty); }
    }
    private int parse(String s){try{return Integer.parseInt(s);}catch(Exception e){return 0;}}
    private long parseLong(String s){try{return Long.parseLong(s);}catch(Exception e){return 0;}}
    private String humanRate(long n){return n>=1048576?String.format(Locale.US,"%.2f MB/s",n/1048576d):(n/1024)+" KB/s";}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    protected void onDestroy(){handler.removeCallbacks(refreshLoop); if(bound)unbindService(connection); super.onDestroy();}
}