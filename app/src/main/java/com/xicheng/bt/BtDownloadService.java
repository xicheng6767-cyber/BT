package com.xicheng.bt;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import org.libtorrent4j.*;
import org.libtorrent4j.alerts.*;
import org.libtorrent4j.swig.torrent_flags_t;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

public class BtDownloadService extends Service {
    private static final String CHANNEL="bt_downloads";
    private static final int NOTIFICATION_ID=41;
    private static final String[] FALLBACK_TRACKERS={
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "https://tracker.tamersunion.org:443/announce"
    };
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayList<Task> tasks=new ArrayList<>();
    private SessionManager session;
    private File downloadDir;
    private volatile boolean ready=false;
    private volatile String diagnostic="等待 BT 网络状态…";
    private final IBinder binder=new LocalBinder();

    public class LocalBinder extends Binder { BtDownloadService getService(){return BtDownloadService.this;} }
    static class Task {
        String magnet,hash,name;
        TorrentHandle handle;
        boolean removed,paused;
        Task(String m,String h){magnet=m;hash=h;name=h;}
    }
    @Override public void onCreate(){
        super.onCreate(); createChannel();
        startForeground(NOTIFICATION_ID,notification("正在启动 BT 下载引擎"));
        downloadDir=new File(getExternalFilesDir(null),"BTDownloads");
        if(!downloadDir.exists())downloadDir.mkdirs();
        worker.execute(()->{
            try{
                session=new SessionManager(); session.start(); session.startDht();
                session.addListener(new AlertListener() {
                    @Override public int[] types() {
                        return new int[] {
                            AlertType.ADD_TORRENT.swig(), AlertType.TRACKER_ERROR.swig(),
                            AlertType.TRACKER_WARNING.swig(), AlertType.DHT_ERROR.swig(),
                            AlertType.DHT_BOOTSTRAP.swig(), AlertType.LISTEN_FAILED.swig(),
                            AlertType.UDP_ERROR.swig(), AlertType.PEER_ERROR.swig(),
                            AlertType.PEER_CONNECT.swig(), AlertType.METADATA_FAILED.swig(),
                            AlertType.METADATA_RECEIVED.swig()
                        };
                    }
                    @Override public void alert(Alert<?> alert) {
                        String msg=alert.message();
                        if(msg!=null && !msg.trim().isEmpty()) diagnostic=alert.what()+": "+msg;
                    }
                });
                ready=true;
                Set<String> saved=getSharedPreferences("bt",MODE_PRIVATE).getStringSet("magnets",new HashSet<>());
                if(saved!=null)for(String m:new ArrayList<>(saved))try{addInternal(m);}catch(Throwable ignored){}
                updateNotification();
            }catch(Throwable e){updateNotification("引擎启动失败："+e.getMessage());}
        });
        handler.post(updateLoop);
    }
    private final Runnable updateLoop=new Runnable(){public void run(){updateNotification();handler.postDelayed(this,1000);}};
    private void createChannel(){
        if(Build.VERSION.SDK_INT>=26){
            NotificationChannel c=new NotificationChannel(CHANNEL,"BT 下载",NotificationManager.IMPORTANCE_LOW);
            c.setDescription("显示 BT 下载运行状态");
            getSystemService(NotificationManager.class).createNotificationChannel(c);
        }
    }
    private Notification notification(String msg){
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("BT 下载助手").setContentText(msg).setOngoing(true).build();
    }
    private void updateNotification(){ updateNotification(null); }
    private void updateNotification(String message){
        String text=message;
        if(text==null){long rate=session==null?0:session.downloadRate();text=tasks.size()+" 个任务 · "+humanRate(rate);}
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID,notification(text));
    }
    private String humanRate(long n){return n>=1048576?String.format(Locale.US,"%.1f MB/s",n/1048576d):(n/1024)+" KB/s";}
    private String hashOf(String magnet){
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?i)urn:btih:([a-f0-9]{40})").matcher(magnet);
        if(m.find())return m.group(1).toLowerCase(Locale.US);
        m=java.util.regex.Pattern.compile("(?i)urn:btih:([a-z2-7]{32})").matcher(magnet);
        if(m.find()){
            String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567", value=m.group(1).toUpperCase(Locale.US);
            byte[] out=new byte[20]; int buffer=0,bits=0,index=0;
            for(int i=0;i<value.length();i++){
                int v=alphabet.indexOf(value.charAt(i)); if(v<0)throw new IllegalArgumentException("磁力链接哈希格式无效");
                buffer=(buffer<<5)|v; bits+=5;
                if(bits>=8){bits-=8;if(index<out.length)out[index++]=(byte)((buffer>>bits)&255);}
            }
            if(index!=20)throw new IllegalArgumentException("磁力链接哈希格式无效");
            StringBuilder hex=new StringBuilder();for(byte b:out)hex.append(String.format(Locale.US,"%02x",b&255));
            return hex.toString();
        }
        throw new IllegalArgumentException("磁力链接缺少有效的 BTIH 哈希");
    }
    private String withFallbackTrackers(String magnet){
        StringBuilder result=new StringBuilder(magnet);
        for(String tracker:FALLBACK_TRACKERS)result.append("&tr=").append(Uri.encode(tracker));
        return result.toString();
    }
    private void persist(){
        HashSet<String> set=new HashSet<>();for(Task t:tasks)if(!t.removed)set.add(t.magnet);
        getSharedPreferences("bt",MODE_PRIVATE).edit().putStringSet("magnets",set).apply();
    }
    private void addInternal(String magnet){
        String hash=hashOf(magnet);
        for(Task t:tasks)if(!t.removed&&t.hash.equals(hash))return;
        String enhanced=withFallbackTrackers(magnet);
        session.download(enhanced,downloadDir,new torrent_flags_t());
        Task t=new Task(magnet,hash);t.handle=session.find(Sha1Hash.parseHex(hash));tasks.add(t);
    }
    public void add(String magnet,Result callback){
        worker.execute(()->{try{if(!ready)throw new IllegalStateException("引擎还在启动");addInternal(magnet.trim());persist();main(callback,null);}
            catch(Throwable e){main(callback,e.getMessage());}});
    }
    interface Result{void done(String error);}
    private void main(Result r,String e){if(r!=null)handler.post(()->r.done(e));}
    public void action(String hash,String action,Result callback){
        worker.execute(()->{String error=null;try{
            Task t=findTask(hash);if(t==null)throw new IllegalArgumentException("任务不存在");
            if(t.handle==null||!t.handle.isValid())t.handle=session.find(Sha1Hash.parseHex(t.hash));
            if(t.handle==null||!t.handle.isValid())throw new IllegalStateException("任务正在初始化，请稍后重试");
            if("pause".equals(action)){t.handle.pause();t.paused=true;}
            else if("resume".equals(action)){t.handle.resume();t.paused=false;}
            else if("remove".equals(action)){session.remove(t.handle);t.removed=true;persist();}
        }catch(Throwable e){error=e.getMessage();}main(callback,error);});
    }
    private Task findTask(String hash){for(Task t:tasks)if(!t.removed&&t.hash.equals(hash))return t;return null;}
    public ArrayList<String> snapshots(){
        ArrayList<String> out=new ArrayList<>();
        synchronized(tasks){for(Task t:tasks){if(t.removed)continue;try{
            if(t.handle==null||!t.handle.isValid())t.handle=session==null?null:session.find(Sha1Hash.parseHex(t.hash));
            if(t.handle==null||!t.handle.isValid()){out.add(t.hash+"|"+t.name+"|0|0|0|正在寻找节点（DHT/Tracker） · "+diagnostic);continue;}
            TorrentStatus s=t.handle.status(true);String n=s.name();if(n!=null&&!n.isEmpty())t.name=n;
            String state;
            if(s.errorCode().isError())state="下载错误："+s.errorCode().getMessage();
            else if(s.isSeeding())state="已完成";
            else if(t.paused)state="已暂停";
            else if(s.hasMetadata())state="下载中 · 已连接"+s.numPeers()+"个节点";
            else state=s.numPeers()>0?"已连接"+s.numPeers()+"个节点，正在获取元数据":"正在寻找节点（DHT/Tracker） · "+diagnostic;
            out.add(t.hash+"|"+t.name+"|"+(int)(s.progress()*100)+"|"+s.downloadRate()+"|"+s.totalWanted()+"|"+state);
        }catch(Throwable ignored){out.add(t.hash+"|"+t.name+"|0|0|0|连接中");}}}
        return out;
    }
    public String getDownloadPath(){return downloadDir.getAbsolutePath();}
    public boolean isReady(){return ready;}
    public String getNetworkStatus(){return (session!=null && session.isDhtRunning()?"DHT 已运行":"DHT 未运行")+" · "+diagnostic;}
    @Override public void onDestroy(){
        handler.removeCallbacks(updateLoop);
        worker.execute(()->{if(session!=null)session.stop();});
        worker.shutdown();super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return binder;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){return START_STICKY;}
}
